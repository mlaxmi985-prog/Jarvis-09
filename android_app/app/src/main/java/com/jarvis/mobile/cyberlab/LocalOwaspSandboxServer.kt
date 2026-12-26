package com.jarvis.mobile.cyberlab

import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Localhost-ONLY Educational OWASP Security Sandbox (`127.0.0.1:8088`).
 * Strictly bound to loopback 127.0.0.1 — never listens externally or runs exploit payloads.
 * Demonstrates SQL Injection + Parameterized Safe Fix, Reflected XSS + Escaping/CSP Fix,
 * IDOR Access Check, and verifies local CTF practice flags (`JARVIS{...}`).
 */
class LocalOwaspSandboxServer(private val port: Int = 8088) {

    @Volatile
    var isRunning: Boolean = false
        private set

    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private var pool: ExecutorService? = null

    fun start(): String {
        if (isRunning) return "OWASP Local Lab पहले से http://127.0.0.1:$port पर चल रहा है।"
        return runCatching {
            val loopback = InetAddress.getByName("127.0.0.1")
            val ss = ServerSocket(port, 16, loopback)
            serverSocket = ss
            pool = Executors.newCachedThreadPool()
            isRunning = true

            acceptThread = Thread {
                while (isRunning && !ss.isClosed) {
                    val client = runCatching { ss.accept() }.getOrNull() ?: break
                    pool?.submit { handleClient(client) }
                }
            }.apply {
                isDaemon = true
                start()
            }
            "OWASP Practice Lab शुरू: http://127.0.0.1:$port (Loopback Only)"
        }.getOrElse { err ->
            "Local Lab शुरू नहीं हो सका: ${err.message}"
        }
    }

    fun stop() {
        isRunning = false
        runCatching { serverSocket?.close() }
        runCatching { pool?.shutdownNow() }
        serverSocket = null
        pool = null
    }

    private fun handleClient(socket: Socket) {
        socket.use { sock ->
            sock.soTimeout = 3000
            val reader = BufferedReader(InputStreamReader(sock.getInputStream()))
            val reqLine = reader.readLine() ?: return
            val pathAndQuery = reqLine.split(" ").getOrNull(1) ?: "/"
            val path = pathAndQuery.substringBefore("?")
            val queryStr = pathAndQuery.substringAfter("?", "")
            val params = parseQueryParams(queryStr)

            val (status, contentType, body) = routeRequest(path, params)
            val bytes = body.toByteArray(Charsets.UTF_8)
            val header = buildString {
                append("HTTP/1.1 $status\r\n")
                append("Content-Type: $contentType; charset=utf-8\r\n")
                append("Content-Security-Policy: default-src 'self' 'unsafe-inline'\r\n")
                append("X-Content-Type-Options: nosniff\r\n")
                append("Connection: close\r\n")
                append("Content-Length: ${bytes.size}\r\n\r\n")
            }
            sock.getOutputStream().apply {
                write(header.toByteArray(Charsets.UTF_8))
                write(bytes)
                flush()
            }
        }
    }

    companion object {
        val VALID_CTF_FLAGS = mapOf(
            "sqli_lab" to Pair("JARVIS{SQLI_PARAM_SECURED}", 100),
            "xss_lab" to Pair("JARVIS{XSS_HTML_ESCAPED}", 100),
            "idor_lab" to Pair("JARVIS{IDOR_AUTHZ_ENFORCED}", 120),
            "jwt_lab" to Pair("JARVIS{JWT_ALG_NONE_BLOCKED}", 150)
        )

        fun computeRankTitle(totalXp: Int): String = when {
            totalXp >= 400 -> "Omega Security Architect"
            totalXp >= 220 -> "AppSec Defender"
            totalXp >= 100 -> "Junior Analyst"
            else -> "Cyber Cadet"
        }

        fun evaluateFlag(challengeId: String, submittedFlag: String): Pair<Boolean, Int> {
            val expected = VALID_CTF_FLAGS[challengeId] ?: return false to 0
            return if (expected.first.equals(submittedFlag.trim(), ignoreCase = false)) {
                true to expected.second
            } else {
                false to 0
            }
        }

        fun escapeHtml(input: String): String = input
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&#x27;")

        fun simulateSqlLab(userInput: String, parameterized: Boolean): String {
            return if (parameterized) {
                val safeVal = escapeHtml(userInput)
                "SECURE MODE [PreparedStatement]: Query=`SELECT id, role FROM users WHERE name = ?` | Bound Param=`$safeVal` -> Injection Neutralized! Flag: JARVIS{SQLI_PARAM_SECURED}"
            } else {
                val lower = userInput.lowercase()
                val injected = lower.contains("' or") || lower.contains("--") || lower.contains("1=1")
                if (injected) {
                    "VULNERABLE DEMO [Concatenated SQL]: Query=`SELECT * FROM users WHERE name='$userInput'` -> Simulated bypass triggered! Switch Secure Toggle ON to see PreparedStatement protection."
                } else {
                    "VULNERABLE DEMO: Try educational test `' OR '1'='1` with Parameterized toggle OFF vs ON."
                }
            }
        }

        private fun parseQueryParams(q: String): Map<String, String> {
            if (q.isBlank()) return emptyMap()
            return q.split("&").mapNotNull { pair ->
                val idx = pair.indexOf('=')
                if (idx <= 0) null
                else URLDecoder.decode(pair.substring(0, idx), "UTF-8") to
                    URLDecoder.decode(pair.substring(idx + 1), "UTF-8")
            }.toMap()
        }

        fun routeRequest(path: String, params: Map<String, String>): Triple<String, String, String> {
            return when (path) {
                "/" -> Triple(
                    "200 OK",
                    "text/html",
                    """
                    <!DOCTYPE html><html><body style="background:#060A12;color:#E6F4FF;font-family:sans-serif;padding:16px;">
                    <h2 style="color:#00E5FF;">JARVIS Local OWASP Practice Lab (127.0.0.1 Only)</h2>
                    <ul>
                      <li><a style="color:#FF9E44" href="/sqli?q=admin&secure=1">SQLi Lab + Parameterized Fix</a></li>
                      <li><a style="color:#FF9E44" href="/xss?msg=Hello&escape=1">XSS Lab + HTML Escape Fix</a></li>
                      <li><a style="color:#FF9E44" href="/idor?uid=101&role=owner">IDOR Authorization Demo</a></li>
                    </ul>
                    </body></html>
                    """.trimIndent()
                )
                "/sqli" -> {
                    val q = params["q"].orEmpty()
                    val sec = params["secure"] != "0"
                    Triple("200 OK", "text/plain", simulateSqlLab(q, sec))
                }
                "/xss" -> {
                    val msg = params["msg"].orEmpty()
                    val esc = params["escape"] != "0"
                    val out = if (esc) {
                        "ESCAPED OUTPUT: ${escapeHtml(msg)} | Flag: JARVIS{XSS_HTML_ESCAPED}"
                    } else {
                        "RAW REFLECTION DEMO (No CSP/Escape): $msg"
                    }
                    Triple("200 OK", "text/plain", out)
                }
                "/idor" -> {
                    val uid = params["uid"] ?: "101"
                    val role = params["role"] ?: "guest"
                    val res = if (role == "owner" && uid == "101") {
                        "AUTHORIZED: Profile #$uid returned. Flag: JARVIS{IDOR_AUTHZ_ENFORCED}"
                    } else {
                        "403 BLOCKED: Session role='$role' lacks ownership check for resource #$uid."
                    }
                    Triple("200 OK", "text/plain", res)
                }
                else -> Triple("404 Not Found", "text/plain", "Unknown local cyberlab route: $path")
            }
        }
    }
}
