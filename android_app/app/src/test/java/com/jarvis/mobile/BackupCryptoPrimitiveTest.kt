package com.jarvis.mobile

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Verifies the exact AES-256-GCM + PBKDF2WithHmacSHA256 primitives used by BackupManager.kt.
 * (Robolectric/Android Base64 is exercised cleanly on Android runtime; here we test core JCE cipher behavior.)
 */
class BackupCryptoPrimitiveTest {

    @Test
    fun aesGcmRoundTripAndWrongPasswordRejection() {
        val payload = """{"userName":"Boss","memories":[{"factKey":"pin","factValue":"1234"}]}"""
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }

        val keyOk = deriveKey("supersecret123", salt)
        val encCipher = Cipher.getInstance("AES/GCM/NoPadding")
        encCipher.init(Cipher.ENCRYPT_MODE, keyOk, GCMParameterSpec(128, iv))
        val encrypted = encCipher.doFinal(payload.toByteArray(StandardCharsets.UTF_8))

        val decCipher = Cipher.getInstance("AES/GCM/NoPadding")
        decCipher.init(Cipher.DECRYPT_MODE, keyOk, GCMParameterSpec(128, iv))
        val decrypted = decCipher.doFinal(encrypted)
        assertArrayEquals(payload.toByteArray(StandardCharsets.UTF_8), decrypted)

        val wrongKey = deriveKey("wrongpass999", salt)
        val badCipher = Cipher.getInstance("AES/GCM/NoPadding")
        badCipher.init(Cipher.DECRYPT_MODE, wrongKey, GCMParameterSpec(128, iv))
        var rejected = false
        try {
            badCipher.doFinal(encrypted)
        } catch (_: Throwable) {
            rejected = true
        }
        assertTrue(rejected)
    }

    private fun deriveKey(passphrase: String, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, 65536, 256)
        val raw = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        return SecretKeySpec(raw, "AES")
    }
}
