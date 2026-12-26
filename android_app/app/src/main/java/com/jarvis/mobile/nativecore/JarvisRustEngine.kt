package com.jarvis.mobile.nativecore

import com.jarvis.mobile.cyberlab.DefensiveCryptoAudit
import java.security.MessageDigest

/**
 * Memory-safe Rust NDK JNI bridge (`libjarvis_rust.so`) for AES-256-GCM encryption,
 * SHA-256 malware hashing, and Shannon password entropy with automatic Kotlin fallback.
 */
object JarvisRustEngine {

    @Volatile
    var isRustLibLoaded: Boolean = false
        private set

    init {
        isRustLibLoaded = try {
            System.loadLibrary("jarvis_rust")
            true
        } catch (_: UnsatisfiedLinkError) {
            false
        }
    }

    private external fun nativeSha256Bytes(data: ByteArray): String
    private external fun nativeAesEncryptText(plainText: String, passphrase: String): String
    private external fun nativeAesDecryptText(cipherB64: String, passphrase: String): String
    private external fun nativePasswordEntropyBits(password: String): Double

    fun sha256Bytes(data: ByteArray): String {
        if (isRustLibLoaded) {
            val out = runCatching { nativeSha256Bytes(data) }.getOrNull()
            if (!out.isNullOrBlank() && out.length == 64) return out
        }
        val bytes = MessageDigest.getInstance("SHA-256").digest(data)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    fun aesEncryptText(plainText: String, passphrase: String): String {
        if (isRustLibLoaded) {
            val out = runCatching { nativeAesEncryptText(plainText, passphrase) }.getOrNull()
            if (!out.isNullOrBlank() && !out.startsWith("ERR:")) return out
        }
        return DefensiveCryptoAudit.aesEncryptText(plainText, passphrase)
    }

    fun aesDecryptText(cipherB64: String, passphrase: String): String {
        if (isRustLibLoaded) {
            val out = runCatching { nativeAesDecryptText(cipherB64, passphrase) }.getOrNull()
            if (!out.isNullOrBlank() && !out.startsWith("ERR:")) return out
        }
        return DefensiveCryptoAudit.aesDecryptText(cipherB64, passphrase)
    }

    fun passwordEntropyBits(password: String): Double {
        if (isRustLibLoaded) {
            val out = runCatching { nativePasswordEntropyBits(password) }.getOrNull()
            if (out != null && out >= 0.0) return out
        }
        return DefensiveCryptoAudit.analyzePasswordEntropy(password).optDouble("entropyBits", 0.0)
    }
}
