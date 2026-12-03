package com.lpr.fieldconfig.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * AES/GCM credential storage backed by the Android Keystore.
 *
 * The returned string is self-describing: version byte, 12-byte IV, then ciphertext and GCM
 * tag. It contains no plaintext password. Decryption deliberately fails closed by returning
 * null; callers must treat null as "credential unavailable" rather than retrying in plaintext.
 */
class SecureCredentialStore(
    private val alias: String = DEFAULT_ALIAS,
) {
    fun encrypt(plaintext: String): String {
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
            val iv = cipher.iv
            val encrypted = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
            val output = ByteArray(1 + iv.size + encrypted.size)
            output[0] = FORMAT_VERSION
            iv.copyInto(output, 1)
            encrypted.copyInto(output, 1 + iv.size)
            Base64.encodeToString(output, Base64.NO_WRAP)
        } catch (_: Exception) {
            throw CredentialStorageException("无法安全保存凭据")
        }
    }

    fun decrypt(encoded: String?): String? {
        if (encoded.isNullOrEmpty()) return null
        return try {
            val bytes = Base64.decode(encoded, Base64.NO_WRAP)
            if (bytes.size <= 1 + IV_LENGTH + TAG_LENGTH_BITS / 8 || bytes[0] != FORMAT_VERSION) return null
            val iv = bytes.copyOfRange(1, 1 + IV_LENGTH)
            val ciphertext = bytes.copyOfRange(1 + IV_LENGTH, bytes.size)
            val key = getExistingKey() ?: return null
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_LENGTH_BITS, iv))
            String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        } catch (_: Exception) {
            // Corrupt, old-format, or Keystore-invalidated credentials all fail closed.
            null
        }
    }

    /** Removes the app's Keystore key. Existing ciphertext can no longer be decrypted. */
    fun forget(): Boolean = try {
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        if (keyStore.containsAlias(alias)) keyStore.deleteEntry(alias)
        true
    } catch (_: Exception) {
        false
    }

    private fun getExistingKey(): SecretKey? = try {
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        keyStore.getKey(alias, null) as? SecretKey
    } catch (_: Exception) {
        null
    }

    private fun getOrCreateKey(): SecretKey {
        getExistingKey()?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            alias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    companion object {
        const val DEFAULT_ALIAS = "com.lpr.fieldconfig.device_credentials.v1"
        private const val KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val FORMAT_VERSION: Byte = 1
        private const val IV_LENGTH = 12
        private const val TAG_LENGTH_BITS = 128
    }
}

class CredentialStorageException(message: String) : Exception(message)
