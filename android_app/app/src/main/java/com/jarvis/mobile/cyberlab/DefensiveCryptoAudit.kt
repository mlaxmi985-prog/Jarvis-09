package com.jarvis.mobile.cyberlab

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.math.log2

/**
 * Pure Offline Defensive Cybersecurity & Privacy Toolkit:
 * - AES-256-GCM Encrypt/Decrypt
 * - SHA-256 / MD5 Digests
 * - Base64 / Hex / URL Encode/Decode
 * - Defensive JWT Inspector (header + claims decoder)
 * - Shannon Password Entropy & Crack-Time Estimator
 * - Defensive App Permission & Manifest Hardening Auditor (PackageManager)
 */
object DefensiveCryptoAudit {

    fun sha256Hex(input: String): String = digestHex("SHA-256", input)
    fun md5Hex(input: String): String = digestHex("MD5", input)

    private fun digestHex(algo: String, input: String): String {
        val bytes = MessageDigest.getInstance(algo).digest(input.toByteArray(StandardCharsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    fun base64Encode(input: String): String =
        java.util.Base64.getEncoder().encodeToString(input.toByteArray(StandardCharsets.UTF_8))

    fun base64Decode(input: String): String =
        String(java.util.Base64.getDecoder().decode(input.trim()), StandardCharsets.UTF_8)

    fun toHex(input: String): String =
        input.toByteArray(StandardCharsets.UTF_8).joinToString("") { "%02x".format(it) }

    fun fromHex(hex: String): String {
        val clean = hex.trim().replace(" ", "")
        require(clean.length % 2 == 0) { "Invalid hex length" }
        val out = ByteArray(clean.length / 2)
        for (i in clean.indices step 2) {
            out[i / 2] = clean.substring(i, i + 2).toInt(16).toByte()
        }
        return String(out, StandardCharsets.UTF_8)
    }

    fun urlEncode(input: String): String = URLEncoder.encode(input, "UTF-8")
    fun urlDecode(input: String): String = URLDecoder.decode(input, "UTF-8")

    fun aesEncryptText(plainText: String, passphrase: String): String {
        require(passphrase.length >= 6) { "Use at least 6 character passphrase" }
        val keyBytes = MessageDigest.getInstance("SHA-256").digest(passphrase.toByteArray(StandardCharsets.UTF_8))
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(128, iv))
        val enc = cipher.doFinal(plainText.toByteArray(StandardCharsets.UTF_8))
        val combined = iv + enc
        return java.util.Base64.getEncoder().encodeToString(combined)
    }

    fun aesDecryptText(cipherB64: String, passphrase: String): String {
        val keyBytes = MessageDigest.getInstance("SHA-256").digest(passphrase.toByteArray(StandardCharsets.UTF_8))
        val raw = java.util.Base64.getDecoder().decode(cipherB64.trim())
        require(raw.size > 13) { "Ciphertext too short" }
        val iv = raw.copyOfRange(0, 12)
        val body = raw.copyOfRange(12, raw.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(128, iv))
        return String(cipher.doFinal(body), StandardCharsets.UTF_8)
    }

    fun decodeJwt(token: String): JSONObject {
        val parts = token.trim().split(".")
        require(parts.size >= 2) { "JWT must contain header.payload(.signature)" }
        fun decodePart(p: String): String {
            val padded = p.replace('-', '+').replace('_', '/') + "=".repeat((4 - p.length % 4) % 4)
            return String(java.util.Base64.getDecoder().decode(padded), StandardCharsets.UTF_8)
        }
        val header = decodePart(parts[0])
        val payload = decodePart(parts[1])
        val alg = runCatching { JSONObject(header).optString("alg", "unknown") }.getOrDefault("unknown")
        val warnings = mutableListOf<String>()
        if (alg.equals("none", ignoreCase = true)) warnings.add("CRITICAL: alg=none unsigned JWT!")
        if (alg.equals("HS256", ignoreCase = true)) warnings.add("Verify strong HMAC secret rotation server-side.")
        return JSONObject().apply {
            put("header", header)
            put("payload", payload)
            put("alg", alg)
            put("warnings", JSONArray(warnings))
        }
    }

    fun analyzePasswordEntropy(password: String): JSONObject {
        if (password.isEmpty()) return JSONObject().put("entropyBits", 0.0).put("rating", "EMPTY")
        var pool = 0
        if (password.any { it in 'a'..'z' }) pool += 26
        if (password.any { it in 'A'..'Z' }) pool += 26
        if (password.any { it in '0'..'9' }) pool += 10
        if (password.any { !it.isLetterOrDigit() }) pool += 32
        val bits = password.length * log2(pool.coerceAtLeast(1).toDouble())
        val rating = when {
            bits >= 80 -> "VERY STRONG"
            bits >= 60 -> "STRONG"
            bits >= 40 -> "MODERATE"
            else -> "WEAK"
        }
        return JSONObject().apply {
            put("length", password.length)
            put("poolSize", pool)
            put("entropyBits", (bits * 10.0).toInt() / 10.0)
            put("rating", rating)
        }
    }

    fun auditInstalledApps(context: Context, limit: Int = 25): JSONArray {
        val pm = context.packageManager
        val flags = PackageManager.GET_PERMISSIONS
        val packages: List<PackageInfo> = pm.getInstalledPackages(flags)
        val sensitive = setOf(
            "android.permission.RECORD_AUDIO",
            "android.permission.CAMERA",
            "android.permission.READ_SMS",
            "android.permission.ACCESS_FINE_LOCATION",
            "android.permission.READ_CONTACTS"
        )
        val results = mutableListOf<Pair<Int, JSONObject>>()
        for (pi in packages) {
            val ai = pi.applicationInfo ?: continue
            val isSystem = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            if (isSystem) continue

            val appName = runCatching { ai.loadLabel(pm).toString() }.getOrDefault(pi.packageName)
            val debuggable = (ai.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
            val allowBackup = (ai.flags and ApplicationInfo.FLAG_ALLOW_BACKUP) != 0
            val reqPerms = pi.requestedPermissions?.filter { it in sensitive }.orEmpty()

            var riskScore = reqPerms.size * 12
            if (debuggable) riskScore += 35
            if (allowBackup) riskScore += 10

            val obj = JSONObject().apply {
                put("appName", appName)
                put("packageName", pi.packageName)
                put("debuggable", debuggable)
                put("allowBackup", allowBackup)
                put("sensitivePerms", JSONArray(reqPerms.map { it.substringAfterLast('.') }))
                put("riskScore", riskScore.coerceAtMost(100))
            }
            results.add(riskScore to obj)
        }
        val out = JSONArray()
        results.sortedByDescending { it.first }.take(limit).forEach { out.put(it.second) }
        return out
    }
}
