package com.nuvio.tv.livetv.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypts persisted DRM secrets (`DrmInfo.license`, `DrmInfo.licenseHeaders` values) with
 * `AndroidKeyStore` (`AES/GCM/NoPadding`) and redacts sensitive DRM/auth material from logs.
 */
internal object DrmSecretBox {
    private const val PREFIX = "enc:v1:"
    private const val KEY_ALIAS = "nuvio_livetv_drm_secret_v1"
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128
    private const val IV_BYTES = 12

    private val inlineHexKeyPairRegex = Regex("""(?i)\b[0-9a-f]{32}:[0-9a-f]{32}\b""")
    private val headerSecretRegex = Regex("""(?im)^(\s*(?:Authorization|Cookie|Set-Cookie|X-Auth-Token|X-Api-Key)\s*[:=]\s*)(.+)$""")
    private val querySecretRegex = Regex("""(?i)([?&](?:token|key|kid|auth|sig|license_key|password|username)=)([^&\s]+)""")

    fun encrypt(plain: String): String {
        if (plain.isEmpty() || plain.startsWith(PREFIX)) return plain
        val key = getOrCreateKey() ?: return plain
        return runCatching {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val iv = cipher.iv
            val ciphertext = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
            val combined = ByteArray(iv.size + ciphertext.size)
            System.arraycopy(iv, 0, combined, 0, iv.size)
            System.arraycopy(ciphertext, 0, combined, iv.size, ciphertext.size)
            PREFIX + Base64.encodeToString(combined, Base64.NO_WRAP)
        }.getOrDefault(plain)
    }

    /**
     * Decrypts an `enc:v1:` payload, passes through legacy plaintext values without the prefix,
     * and returns `null` if an encrypted payload fails to decrypt.
     */
    fun decrypt(stored: String): String? {
        if (!stored.startsWith(PREFIX)) return stored
        val key = getOrCreateKey() ?: return null
        return runCatching {
            val combined = Base64.decode(stored.removePrefix(PREFIX), Base64.NO_WRAP)
            if (combined.size <= IV_BYTES) return null
            val iv = combined.copyOfRange(0, IV_BYTES)
            val ciphertext = combined.copyOfRange(IV_BYTES, combined.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        }.getOrNull()
    }

    fun redactSensitive(text: String): String = text
        .replace(inlineHexKeyPairRegex, "***:***")
        .replace(headerSecretRegex, "$1***")
        .replace(querySecretRegex, "$1***")

    private fun getOrCreateKey(): SecretKey? = runCatching {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (ks.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return@runCatching it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        generator.generateKey()
    }.getOrNull()
}
