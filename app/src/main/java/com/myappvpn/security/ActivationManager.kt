package com.myappvpn.security

import android.content.Context
import android.provider.Settings
import android.util.Base64
import com.myappvpn.config.AppConfig
import dagger.hilt.android.qualifiers.ApplicationContext
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.security.KeyFactory
import java.security.KeyStore
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton

/** Offline verifier and encrypted local record for device-bound activation keys.
 *
 * Format: base64url(UTF-8 JSON).base64url(ECDSA-SHA256 signature over the decoded JSON bytes).
 * JSON fields: keyId, androidId, expiresAtMillis, activateUntilMillis, createdAtMillis.
 */
@Singleton
class ActivationManager @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    enum class Access { ACTIVE, NOT_ACTIVATED, EXPIRED, CLOCK_NOT_AUTOMATIC, CLOCK_MOVED_BACK }

    sealed interface ActivationResult {
        data class Activated(val daysRemaining: Long) : ActivationResult
        data class AlreadyActive(val daysRemaining: Long) : ActivationResult
        data object InvalidFormat : ActivationResult
        data object InvalidSignature : ActivationResult
        data object WrongDevice : ActivationResult
        data object ActivationWindowExpired : ActivationResult
        data object KeyExpired : ActivationResult
        data object ClockNotAutomatic : ActivationResult
        data object ClockMovedBack : ActivationResult
        data object StorageError : ActivationResult
    }

    data class ActivationInfo(
        val startedAtMillis: Long,
        val expiresAtMillis: Long,
        val remainingMillis: Long,
        val progress: Float,
    )

    private data class Record(
        val keyId: String,
        val expiresAtMillis: Long,
        val maxSeenMillis: Long,
        val startedAtMillis: Long,
    )

    fun activationInfo(): ActivationInfo? = synchronized(lock) {
        val record = readRecord() ?: return@synchronized null
        val now = System.currentTimeMillis()
        val total = (record.expiresAtMillis - record.startedAtMillis).coerceAtLeast(1L)
        val remaining = (record.expiresAtMillis - now).coerceAtLeast(0L)
        ActivationInfo(
            startedAtMillis = record.startedAtMillis,
            expiresAtMillis = record.expiresAtMillis,
            remainingMillis = remaining,
            progress = (remaining.toDouble() / total).toFloat().coerceIn(0f, 1f),
        )
    }
    private val lock = Any()
    private val prefs by lazy { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }

    fun deviceId(): String = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID).orEmpty()

    fun access(): Access = synchronized(lock) {
        if (!automaticTimeEnabled()) return@synchronized Access.CLOCK_NOT_AUTOMATIC
        val record = readRecord() ?: return@synchronized Access.NOT_ACTIVATED
        val now = System.currentTimeMillis()
        if (now < record.maxSeenMillis) return@synchronized Access.CLOCK_MOVED_BACK
        if (now >= record.expiresAtMillis) return@synchronized Access.EXPIRED
        if (now > record.maxSeenMillis && !writeRecord(record.copy(maxSeenMillis = now))) {
            return@synchronized Access.NOT_ACTIVATED
        }
        Access.ACTIVE
    }

    fun remainingDays(): Long? = synchronized(lock) {
        val record = readRecord() ?: return@synchronized null
        daysLeft(record.expiresAtMillis, System.currentTimeMillis())
    }

    fun activate(token: String): ActivationResult = synchronized(lock) {
        if (!automaticTimeEnabled()) return@synchronized ActivationResult.ClockNotAutomatic
        val pieces = token.trim().split('.')
        if (pieces.size != 2 || pieces.any { it.isBlank() }) return@synchronized ActivationResult.InvalidFormat
        val payloadBytes = try {
            Base64.decode(pieces[0], Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        } catch (_: IllegalArgumentException) {
            return@synchronized ActivationResult.InvalidFormat
        }
        val signatureBytes = try {
            Base64.decode(pieces[1], Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        } catch (_: IllegalArgumentException) {
            return@synchronized ActivationResult.InvalidFormat
        }
        val verified = try {
            val publicBytes = Base64.decode(AppConfig.ACTIVATION_PUBLIC_KEY_BASE64, Base64.DEFAULT)
            val publicKey = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(publicBytes))
            Signature.getInstance("SHA256withECDSA").run {
                initVerify(publicKey)
                update(payloadBytes)
                verify(signatureBytes)
            }
        } catch (_: Exception) {
            false
        }
        if (!verified) return@synchronized ActivationResult.InvalidSignature

        val payload = try { JSONObject(String(payloadBytes, StandardCharsets.UTF_8)) }
        catch (_: Exception) { return@synchronized ActivationResult.InvalidFormat }
        val keyId = payload.optString("keyId").trim()
        val boundId = payload.optString("androidId")
        val expiresAt = payload.optLong("expiresAtMillis", -1L)
        val durationMillis = payload.optLong("durationMillis", 0L) // absent in legacy tokens
        val activateUntil = payload.optLong("activateUntilMillis", -1L)
        val createdAt = payload.optLong("createdAtMillis", -1L)
        if (keyId.isEmpty() || expiresAt <= 0L || activateUntil <= 0L || createdAt <= 0L ||
            expiresAt <= createdAt || activateUntil < createdAt || durationMillis < 0L ||
            durationMillis > MAX_KEY_DURATION_MS
        ) return@synchronized ActivationResult.InvalidFormat
        if (boundId != deviceId()) return@synchronized ActivationResult.WrongDevice

        val now = System.currentTimeMillis()
        val previous = readRecord()
        if (now < (previous?.maxSeenMillis ?: 0L)) return@synchronized ActivationResult.ClockMovedBack
        if (previous?.keyId == keyId) {
            val effectiveExpiry = if (durationMillis > 0L) previous.expiresAtMillis else expiresAt
            if (previous.expiresAtMillis != effectiveExpiry) return@synchronized ActivationResult.InvalidSignature
            if (now >= effectiveExpiry) return@synchronized ActivationResult.KeyExpired
            if (!writeRecord(previous.copy(maxSeenMillis = maxOf(previous.maxSeenMillis, now)))) {
                return@synchronized ActivationResult.StorageError
            }
            return@synchronized ActivationResult.AlreadyActive(daysLeft(effectiveExpiry, now))
        }
        if (now > activateUntil) return@synchronized ActivationResult.ActivationWindowExpired

        val effectiveExpiry = if (durationMillis > 0L) {
            try { Math.addExact(now, durationMillis) }
            catch (_: ArithmeticException) { return@synchronized ActivationResult.InvalidFormat }
        } else expiresAt
        if (effectiveExpiry <= now) return@synchronized ActivationResult.KeyExpired
        val record = Record(keyId, effectiveExpiry, now, now)
        if (!writeRecord(record)) return@synchronized ActivationResult.StorageError
        ActivationResult.Activated(daysLeft(effectiveExpiry, now))
    }

    private fun automaticTimeEnabled(): Boolean = try {
        Settings.Global.getInt(context.contentResolver, Settings.Global.AUTO_TIME, 0) == 1 &&
            Settings.Global.getInt(context.contentResolver, Settings.Global.AUTO_TIME_ZONE, 0) == 1
    } catch (_: Exception) {
        false
    }

    private fun readRecord(): Record? {
        return try {
            val encoded = prefs.getString(RECORD_KEY, null) ?: return null
            val sealed = Base64.decode(encoded, Base64.NO_WRAP)
            if (sealed.size <= GCM_IV_BYTES) return null
            val iv = sealed.copyOfRange(0, GCM_IV_BYTES)
            val ciphertext = sealed.copyOfRange(GCM_IV_BYTES, sealed.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, encryptionKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            val json = JSONObject(String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8))
            val keyId = json.optString("keyId").takeIf { it.isNotBlank() } ?: return null
            val expiry = json.optLong("expiresAtMillis", 0L).takeIf { it > 0L } ?: return null
            val maxSeen = json.optLong("maxSeenMillis", 0L)
            Record(keyId, expiry, maxSeen, json.optLong("startedAtMillis", maxSeen))
        } catch (_: Exception) {
            null
        }
    }

    private fun writeRecord(record: Record): Boolean = try {
        val data = JSONObject()
            .put("keyId", record.keyId)
            .put("expiresAtMillis", record.expiresAtMillis)
            .put("maxSeenMillis", record.maxSeenMillis)
            .put("startedAtMillis", record.startedAtMillis)
            .toString()
            .toByteArray(StandardCharsets.UTF_8)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, encryptionKey())
        val sealed = cipher.iv + cipher.doFinal(data)
        prefs.edit().putString(RECORD_KEY, Base64.encodeToString(sealed, Base64.NO_WRAP)).commit()
    } catch (_: Exception) {
        false
    }

    private fun encryptionKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance("AES", "AndroidKeyStore")
        generator.init(
            android.security.keystore.KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                android.security.keystore.KeyProperties.PURPOSE_ENCRYPT or
                    android.security.keystore.KeyProperties.PURPOSE_DECRYPT,
            )
                .setKeySize(256)
                .setBlockModes(android.security.keystore.KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build(),
        )
        return generator.generateKey()
    }

    private fun daysLeft(expiry: Long, now: Long): Long =
        ((expiry - now).coerceAtLeast(0L) + DAY_MS - 1) / DAY_MS

    companion object {
        private const val PREFS_NAME = "myvpn_activation"
        private const val RECORD_KEY = "encrypted_record"
        private const val KEY_ALIAS = "myvpn_activation_aes"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_IV_BYTES = 12
        private const val GCM_TAG_BITS = 128
        private const val DAY_MS = 86_400_000L
        private const val MAX_KEY_DURATION_MS = 366L * DAY_MS
    }
}
