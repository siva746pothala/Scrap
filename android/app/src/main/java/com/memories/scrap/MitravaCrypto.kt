package com.memories.scrap

import android.util.Base64
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Native AES-GCM + PBKDF2WithHmacSHA256 helper for room/vault encryption.
 */
object MitravaCrypto {
    private const val ITERATIONS = 10_000
    private const val KEY_LENGTH_BITS = 256
    private const val GCM_IV_LENGTH = 12
    private const val GCM_TAG_BITS = 128

    fun deriveKey(passphrase: String, salt: ByteArray): SecretKeySpec {
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, ITERATIONS, KEY_LENGTH_BITS)
        val secret = factory.generateSecret(spec)
        return SecretKeySpec(secret.encoded, "AES")
    }

    fun encrypt(plainText: String, key: SecretKeySpec): String {
        val combined = encryptBytes(plainText.toByteArray(Charsets.UTF_8), key)
        return Base64.encodeToString(combined, Base64.NO_WRAP)
    }

    fun encryptBytes(plainBytes: ByteArray, key: SecretKeySpec): ByteArray {
        val iv = ByteArray(GCM_IV_LENGTH).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        val encrypted = cipher.doFinal(plainBytes)
        return iv + encrypted
    }

    fun decrypt(cipherTextB64: String, key: SecretKeySpec): String {
        val combined = Base64.decode(cipherTextB64, Base64.NO_WRAP)
        return String(decryptBytes(combined, key), Charsets.UTF_8)
    }

    fun decryptBytes(combined: ByteArray, key: SecretKeySpec): ByteArray {
        val iv = combined.copyOfRange(0, GCM_IV_LENGTH)
        val encrypted = combined.copyOfRange(GCM_IV_LENGTH, combined.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        return cipher.doFinal(encrypted)
    }

    fun keyFingerprint(passphrase: String): String {
        val salt = "mitrava-salt-v1".toByteArray(Charsets.UTF_8)
        val key = deriveKey(passphrase.ifBlank { "guest" }, salt)
        return key.encoded.take(6).joinToString(":") { "%02X".format(it) }
    }
}
