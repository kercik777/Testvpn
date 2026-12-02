package tkm.vitamin.keygen

import android.content.Context
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** Password-encrypted P-256 key vault. Private key bytes are never written unencrypted to disk. */
class KeyVault(context: Context) {
    private val prefs = context.getSharedPreferences("keygen_vault", Context.MODE_PRIVATE)

    data class HistoryEntry(
        val id: String,
        val label: String,
        val note: String,
        val androidId: String,
        val expiresOn: String,
        val token: String,
        val issuedAt: Long,
    )

    data class KeyMaterial(
        val publicKeyBase64: String,
        val privateKeyBase64: String,
        val history: List<HistoryEntry> = emptyList(),
    )

    fun hasKey(): Boolean = prefs.contains(KEY_CONTAINER)
    fun publicKeyBase64(): String? = prefs.getString(KEY_PUBLIC, null)

    fun create(password: CharArray): String {
        require(password.size >= MIN_PASSWORD_CHARS) { "Задайте пароль не короче $MIN_PASSWORD_CHARS символов" }
        check(!hasKey()) { "Пара ключей уже создана; импортируйте резервную копию для восстановления" }
        val generator = KeyPairGenerator.getInstance("EC")
        generator.initialize(ECGenParameterSpec("secp256r1"))
        val pair = generator.generateKeyPair()
        val publicEncoded = Base64.encodeToString(pair.public.encoded, Base64.NO_WRAP)
        val privateEncoded = Base64.encodeToString(pair.private.encoded, Base64.NO_WRAP)
        val container = encryptContainer(publicEncoded, privateEncoded, emptyList(), password)
        check(prefs.edit().putString(KEY_CONTAINER, Base64.encodeToString(container, Base64.NO_WRAP))
            .putString(KEY_PUBLIC, publicEncoded).commit()) { "Не удалось сохранить ключ" }
        return publicEncoded
    }

    fun unlock(password: CharArray): KeyMaterial {
        val encoded = prefs.getString(KEY_CONTAINER, null) ?: error("Ключи ещё не созданы")
        return decryptContainer(Base64.decode(encoded, Base64.NO_WRAP), password)
    }

    fun importBackup(bytes: ByteArray, password: CharArray): KeyMaterial {
        val material = decryptContainer(bytes, password)
        validatePair(material)
        check(prefs.edit().putString(KEY_CONTAINER, Base64.encodeToString(bytes, Base64.NO_WRAP))
            .putString(KEY_PUBLIC, material.publicKeyBase64).commit()) { "Не удалось сохранить импортированный ключ" }
        return material
    }

    /** Builds a fresh password-encrypted backup containing both key pair and issuance history. */
    fun backupBytes(password: CharArray, history: List<HistoryEntry>): ByteArray {
        val material = unlock(password)
        return encryptContainer(material.publicKeyBase64, material.privateKeyBase64, history, password)
    }

    fun issue(
        password: CharArray,
        androidId: String,
        expiresAtMillis: Long,
        activateUntilMillis: Long,
        createdAtMillis: Long = System.currentTimeMillis(),
    ): String {
        require(androidId.isNotBlank()) { "Введите Android ID клиента" }
        require(expiresAtMillis > createdAtMillis) { "Дата окончания должна быть позже сегодняшней даты" }
        require(activateUntilMillis >= createdAtMillis) { "Дата активации должна быть не раньше сегодняшней даты" }
        val material = unlock(password)
        val payload = JSONObject()
            .put("keyId", UUID.randomUUID().toString())
            .put("androidId", androidId.trim())
            .put("expiresAtMillis", expiresAtMillis)
            .put("activateUntilMillis", activateUntilMillis)
            .put("createdAtMillis", createdAtMillis)
            .toString()
            .toByteArray(StandardCharsets.UTF_8)
        val privateKey = KeyFactory.getInstance("EC").generatePrivate(
            PKCS8EncodedKeySpec(Base64.decode(material.privateKeyBase64, Base64.NO_WRAP)),
        )
        val signature = Signature.getInstance("SHA256withECDSA").run {
            initSign(privateKey)
            update(payload)
            sign()
        }
        return Base64.encodeToString(payload, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING) + "." +
            Base64.encodeToString(signature, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    private fun encryptContainer(
        publicKey: String,
        privateKey: String,
        history: List<HistoryEntry>,
        password: CharArray,
    ): ByteArray {
        val salt = ByteArray(SALT_BYTES).also { java.security.SecureRandom().nextBytes(it) }
        val iv = ByteArray(IV_BYTES).also { java.security.SecureRandom().nextBytes(it) }
        val header = MAGIC + ByteBuffer.allocate(4).putInt(PBKDF2_ITERATIONS).array() + salt
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, derive(password, salt), GCMParameterSpec(TAG_BITS, iv))
        cipher.updateAAD(header)
        val historyArray = JSONArray()
        history.forEach { item ->
            historyArray.put(JSONObject()
                .put("id", item.id)
                .put("label", item.label)
                .put("note", item.note)
                .put("androidId", item.androidId)
                .put("expiresOn", item.expiresOn)
                .put("token", item.token)
                .put("issuedAt", item.issuedAt))
        }
        val json = JSONObject()
            .put("publicKey", publicKey)
            .put("privateKey", privateKey)
            .put("history", historyArray)
            .toString().toByteArray(StandardCharsets.UTF_8)
        return header + iv + cipher.doFinal(json)
    }

    private fun decryptContainer(container: ByteArray, password: CharArray): KeyMaterial {
        require(container.size > HEADER_BYTES + TAG_BYTES) { "Файл резервной копии повреждён" }
        require(MAGIC.contentEquals(container.copyOfRange(0, MAGIC.size))) { "Неизвестный формат файла ключей" }
        val iterations = ByteBuffer.wrap(container, MAGIC.size, 4).int
        require(iterations in MIN_ITERATIONS..MAX_ITERATIONS) { "Недопустимый параметр защиты файла" }
        val saltOffset = MAGIC.size + 4
        val headerSize = saltOffset + SALT_BYTES
        val header = container.copyOfRange(0, headerSize)
        val salt = container.copyOfRange(saltOffset, headerSize)
        val iv = container.copyOfRange(headerSize, headerSize + IV_BYTES)
        val ciphertext = container.copyOfRange(headerSize + IV_BYTES, container.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, derive(password, salt, iterations), GCMParameterSpec(TAG_BITS, iv))
        cipher.updateAAD(header)
        val json = JSONObject(String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8))
        val historyJson = json.optJSONArray("history") ?: JSONArray()
        val history = (0 until historyJson.length()).map { index ->
            val item = historyJson.getJSONObject(index)
            HistoryEntry(
                id = item.getString("id"),
                label = item.optString("label"),
                note = item.optString("note"),
                androidId = item.getString("androidId"),
                expiresOn = item.getString("expiresOn"),
                token = item.getString("token"),
                issuedAt = item.optLong("issuedAt"),
            )
        }
        val result = KeyMaterial(json.getString("publicKey"), json.getString("privateKey"), history)
        validatePair(result)
        return result
    }

    private fun validatePair(material: KeyMaterial) {
        val factory = KeyFactory.getInstance("EC")
        val publicKey = factory.generatePublic(X509EncodedKeySpec(Base64.decode(material.publicKeyBase64, Base64.NO_WRAP)))
        val privateKey = factory.generatePrivate(PKCS8EncodedKeySpec(Base64.decode(material.privateKeyBase64, Base64.NO_WRAP)))
        val challenge = "MyVpn-KeyGen-check".toByteArray(StandardCharsets.UTF_8)
        val signed = Signature.getInstance("SHA256withECDSA").run {
            initSign(privateKey); update(challenge); sign()
        }
        check(Signature.getInstance("SHA256withECDSA").run {
            initVerify(publicKey); update(challenge); verify(signed)
        }) { "Публичный и приватный ключи не соответствуют друг другу" }
    }

    private fun derive(password: CharArray, salt: ByteArray, iterations: Int = PBKDF2_ITERATIONS): SecretKeySpec {
        require(password.size >= MIN_PASSWORD_CHARS) { "Неверный пароль или пароль слишком короткий" }
        val spec = PBEKeySpec(password, salt, iterations, KEY_BITS)
        return try {
            SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded, "AES")
        } finally {
            spec.clearPassword()
        }
    }

    companion object {
        private const val KEY_CONTAINER = "encrypted_key_container"
        private const val KEY_PUBLIC = "public_key"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val PBKDF2_ITERATIONS = 310_000
        private const val MIN_ITERATIONS = 100_000
        private const val MAX_ITERATIONS = 2_000_000
        private const val KEY_BITS = 256
        private const val TAG_BITS = 128
        private const val SALT_BYTES = 16
        private const val IV_BYTES = 12
        private const val TAG_BYTES = 16
        private const val MIN_PASSWORD_CHARS = 10
        private val MAGIC = byteArrayOf('M'.code.toByte(), 'V'.code.toByte(), 'K'.code.toByte(), '1'.code.toByte())
        private const val HEADER_BYTES = 4 + 4 + SALT_BYTES + IV_BYTES
    }
}
