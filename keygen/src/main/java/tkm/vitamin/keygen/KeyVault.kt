package tkm.vitamin.keygen

import android.content.Context
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** P-256 key vault: Android Keystore protects local storage; backups are password-encrypted. */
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

    fun create(): String {
        check(!hasKey()) { "Пара ключей уже создана; импортируйте резервную копию для восстановления" }
        val generator = KeyPairGenerator.getInstance("EC")
        generator.initialize(ECGenParameterSpec("secp256r1"))
        val pair = generator.generateKeyPair()
        val publicEncoded = Base64.encodeToString(pair.public.encoded, Base64.NO_WRAP)
        val privateEncoded = Base64.encodeToString(pair.private.encoded, Base64.NO_WRAP)
        val container = encryptLocal(publicEncoded, privateEncoded)
        check(prefs.edit().putString(KEY_CONTAINER, Base64.encodeToString(container, Base64.NO_WRAP))
            .putString(KEY_PUBLIC, publicEncoded).commit()) { "Не удалось сохранить ключ" }
        return publicEncoded
    }

    private fun ByteArray.startsWith(prefix: ByteArray): Boolean =
        size >= prefix.size && prefix.indices.all { this[it] == prefix[it] }

    fun needsLegacyPassword(): Boolean {
        val encoded = prefs.getString(KEY_CONTAINER, null) ?: return false
        return !Base64.decode(encoded, Base64.NO_WRAP).startsWith(LOCAL_MAGIC)
    }

    /** Unlocks device-local storage; legacy password-encrypted vaults migrate once to Android Keystore. */
    fun unlock(password: CharArray): KeyMaterial {
        val encoded = prefs.getString(KEY_CONTAINER, null) ?: error("Ключи ещё не созданы")
        val bytes = Base64.decode(encoded, Base64.NO_WRAP)
        if (bytes.startsWith(LOCAL_MAGIC)) return decryptLocal(bytes)
        val material = decryptContainer(bytes, password)
        saveLocal(material)
        return material
    }

    fun importBackup(bytes: ByteArray, password: CharArray): KeyMaterial {
        val material = decryptContainer(bytes, password)
        validatePair(material)
        saveLocal(material)
        return material
    }

    /** Builds a password-encrypted backup containing the key pair and issuance history. */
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
            .put("durationMillis", expiresAtMillis - createdAtMillis)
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

    private fun saveLocal(material: KeyMaterial) {
        val container = encryptLocal(material.publicKeyBase64, material.privateKeyBase64)
        check(prefs.edit().putString(KEY_CONTAINER, Base64.encodeToString(container, Base64.NO_WRAP))
            .putString(KEY_PUBLIC, material.publicKeyBase64).commit()) { "Не удалось сохранить ключ" }
    }

    private fun encryptLocal(publicKey: String, privateKey: String): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        // Android Keystore requires it to generate the nonce when randomized encryption is enabled.
        cipher.init(Cipher.ENCRYPT_MODE, deviceEncryptionKey())
        val iv = cipher.iv ?: error("Android Keystore не создал nonce для локального шифрования")
        require(iv.size == IV_BYTES) { "Некорректный nonce Android Keystore" }
        cipher.updateAAD(LOCAL_MAGIC)
        val payload = JSONObject().put("publicKey", publicKey).put("privateKey", privateKey)
            .toString().toByteArray(StandardCharsets.UTF_8)
        return LOCAL_MAGIC + iv + cipher.doFinal(payload)
    }

    private fun decryptLocal(container: ByteArray): KeyMaterial {
        require(container.size > LOCAL_MAGIC.size + IV_BYTES + TAG_BYTES) { "Локальное хранилище ключа повреждено" }
        require(container.copyOfRange(0, LOCAL_MAGIC.size).contentEquals(LOCAL_MAGIC))
        val iv = container.copyOfRange(LOCAL_MAGIC.size, LOCAL_MAGIC.size + IV_BYTES)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, deviceEncryptionKey(), GCMParameterSpec(TAG_BITS, iv))
        cipher.updateAAD(LOCAL_MAGIC)
        val json = JSONObject(String(cipher.doFinal(container.copyOfRange(LOCAL_MAGIC.size + IV_BYTES, container.size)), StandardCharsets.UTF_8))
        return KeyMaterial(json.getString("publicKey"), json.getString("privateKey"))
    }

    private fun deviceEncryptionKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(LOCAL_KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance("AES", "AndroidKeyStore")
        generator.init(android.security.keystore.KeyGenParameterSpec.Builder(
            LOCAL_KEY_ALIAS,
            android.security.keystore.KeyProperties.PURPOSE_ENCRYPT or android.security.keystore.KeyProperties.PURPOSE_DECRYPT,
        )
            .setKeySize(256)
            .setBlockModes(android.security.keystore.KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .build())
        return generator.generateKey()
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
        private const val LOCAL_KEY_ALIAS = "myvpn_keygen_local_aes"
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
        private val LOCAL_MAGIC = byteArrayOf('M'.code.toByte(), 'V'.code.toByte(), 'L'.code.toByte(), '1'.code.toByte())
        private const val HEADER_BYTES = 4 + 4 + SALT_BYTES + IV_BYTES
    }
}
