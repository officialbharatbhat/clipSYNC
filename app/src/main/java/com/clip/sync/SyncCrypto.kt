package com.clip.sync

import android.util.Base64
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

object SyncCrypto {
    private const val IV_LEN = 12
    private const val TAG_BITS = 128
    private var cachedTag: String? = null
    private var cachedKey: SecretKeySpec? = null

    @Synchronized
    private fun deriveKey(secret: String, roomId: String): SecretKeySpec {
        val tag = "$roomId|$secret"
        val existing = cachedKey
        if (existing != null && cachedTag == tag) return existing

        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val spec = PBEKeySpec(
            secret.toCharArray(),
            "clipSYNC:$roomId".toByteArray(Charsets.UTF_8),
            10_000,
            256
        )
        val keyBytes = factory.generateSecret(spec).encoded
        val keySpec = SecretKeySpec(keyBytes, "AES")
        cachedTag = tag
        cachedKey = keySpec
        return keySpec
    }

    fun encrypt(plainText: String, secret: String, roomId: String): String {
        val key = deriveKey(secret, roomId)
        val iv = ByteArray(IV_LEN).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        val encrypted = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
        val combined = ByteArray(iv.size + encrypted.size)
        System.arraycopy(iv, 0, combined, 0, iv.size)
        System.arraycopy(encrypted, 0, combined, iv.size, encrypted.size)
        return Base64.encodeToString(combined, Base64.NO_WRAP)
    }

    fun decrypt(encoded: String, secret: String, roomId: String): String? {
        return try {
            val combined = Base64.decode(encoded, Base64.NO_WRAP)
            if (combined.size <= IV_LEN) return null
            val iv = combined.copyOfRange(0, IV_LEN)
            val cipherBytes = combined.copyOfRange(IV_LEN, combined.size)
            val key = deriveKey(secret, roomId)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
            String(cipher.doFinal(cipherBytes), Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }

    fun sha256(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}
