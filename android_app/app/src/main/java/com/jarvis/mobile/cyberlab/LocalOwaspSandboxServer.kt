package com.jarvis.mobile.cyberlab

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Localhost-ONLY Educational OWASP Security Sandbox & Sci-Fi Local Web Interface (`127.0.0.1:8088`).
 * Strictly bound to loopback 127.0.0.1 — serves interactive HTML/CSS/JS views for:
 * - Phone<->PC Sync Dashboard (`/dashboard`)
 * - Iron-Shield Security Log (`/api/status`)
 * - Interactive OWASP Sandbox Labs (`/sqli`, `/xss`, `/idor`, `/jwt`) with Parameterized Fixes
 * - Local CTF Flag Evaluation (`JARVIS{...}`)
 */
class LocalOwaspSandboxServer(
    private val port: Int = 8088,
    private val statusProvider: () -> JSONObject = { JSONObject() }
) {

    @Volatile
    var isRunning: Boolean = false
        private set

    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private var pool: ExecutorService? = null

    fun start(): String {
        if (isRunning) return "OWASP Local Lab & Dashboard पहले से http://127.0.0.1:$port पर चल रहा है।"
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
            "Local Web Dashboard व OWASP Lab शुरू: http://127.0.0.1:$port/dashboard (127.0.0.1 Only)"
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

            val (status, contentType, body) = when (path) {
                "/api/status" -> Triple(
                    "200 OK",
                    "application/json",
                    statusProvider().apply {
                        put("server", "127.0.0.1:$port")
                        put("loopbackOnly", true)
                    }.toString()
                )
                "/dashboard" -> Triple("200 OK", "text/html", renderSciFiDashboardHtml(statusProvider()))
                else -> routeRequest(path, params)
            }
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

        fun renderSciFiDashboardHtml(snapshot: JSONObject): String {
            val safety = snapshot.optInt("safetyScore", 88)
            val dnsBlocked = snapshot.optLong("dnsBlockedCount", 0L)
            val pcState = escapeHtml(snapshot.optString("pcBridgeStatus", "Standby (LAN Ready)"))
            val logs = snapshot.optJSONArray("securityLogs") ?: JSONArray()
            val logRows = buildString {
                for (i in 0 until minOf(12, logs.length())) {
                    val o = logs.optJSONObject(i) ?: continue
                    append("<div class='log-row'><span class='tag'>${escapeHtml(o.optString("type"))}</span> ${escapeHtml(o.optString("detail"))}</div>")
                }
            }.ifBlank { "<div class='log-row'>No threat alerts logged cleanly.</div>" }

            return """
                <!DOCTYPE html>
                <html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
                <title>JARVIS // 127.0.0.1 Command Console</title>
                <style>
                  body{margin:0;padding:16px;background:#040812;color:#E2F1FF;font-family:system-ui,monospace;}
                  .grid{display:grid;grid-template-columns:repeat(auto-fit,minmax(260px,1fr));gap:12px;}
                  .card{background:#091324;border:1px solid #163252;border-radius:12px;padding:14px;}
                  h1,h2{margin:0 0 8px;color:#00E5FF;font-size:1rem;}
                  .score{font-size:2rem;font-weight:800;color:${if (safety < 65) "#FF3D57" else "#22C55E"};}
                  .btn{background:#FF6B00;color:#fff;border:none;border-radius:8px;padding:7px 12px;font-weight:700;cursor:pointer;}
                  .btn.sec{background:#12253F;border:1px solid #1E4470;}
                  input,select{background:#050B16;border:1px solid #1A3A5C;color:#fff;border-radius:6px;padding:6px 8px;width:100%;box-sizing:border-box;margin:4px 0;}
                  .log-row{padding:6px 0;border-bottom:1px solid #12243B;font-size:.82rem;}
                  .tag{color:#FFB300;font-weight:700;}
                  pre{background:#030710;border:1px solid #142C47;border-radius:8px;padding:10px;white-space:pre-wrap;color:#86EFAC;}
                </style></head>
                <body>
                  <h1>JARVIS OMEGA-PRIME // LOCALHOST CONSOLE (127.0.0.1 ONLY)</h1>
                  <div class="grid">
                    <div class="card">
                      <h2>IRON-SHIELD &amp; PC SYNC</h2>
                      <div class="score">$safety% SAFETY</div>
                      <p>Blocked DNS Queries: <strong>$dnsBlocked</strong><br>PC Sync Bridge: <strong>$pcState</strong></p>
                      <button class="btn sec" onclick="refreshJson()">Refresh Live /api/status</button>
                      <pre id="liveJson"></pre>
                    </div>
                    <div class="card">
                      <h2>OWASP PRACTICE LAB</h2>
                      <select id="labPath">
                        <option value="/sqli">SQL Injection (Parameterized Toggle)</option>
                        <option value="/xss">Reflected XSS (HTML Escape / CSP)</option>
                        <option value="/idor">IDOR Authorization Check</option>
                        <option value="/jwt">JWT Algorithm-None Audit</option>
                      </select>
                      <input id="labIn" value="' OR '1'='1" placeholder="Test payload input..." />
                      <label><input type="checkbox" id="secChk" checked style="width:auto;" /> Enable Secure Defense Fix</label><br/>
                      <button class="btn" onclick="runLab()">Run Sandbox Probe</button>
                      <pre id="labOut">Select a lab and press Run Sandbox Probe.</pre>
                    </div>
                  </div>
                  <div class="card" style="margin-top:12px;">
                    <h2>RECENT IRON-SHIELD SECURITY LOGS</h2>
                    $logRows
                  </div>
                  <script>
                    async function refreshJson(){
                      const r = await fetch('/api/status');
                      document.getElementById('liveJson').textContent = JSON.stringify(await r.json(), null, 2);
                    }
                    async function runLab(){
                      const p = document.getElementById('labPath').value;
                      const v = encodeURIComponent(document.getElementById('labIn').value);
                      const sec = document.getElementById('secChk').checked ? '1' : '0';
                      let url = p + '?q=' + v + '&secure=' + sec;
                      if (p === '/xss') url = '/xss?msg=' + v + '&escape=' + sec;
                      if (p === '/idor') url = '/idor?uid=101&role=' + (sec==='1'?'owner':'guest');
                      if (p === '/jwt') url = '/jwt?alg=' + (sec==='1'?'RS256':'none');
                      const r = await fetch(url);
                      document.getElementById('labOut').textContent = await r.text();
                    }
                  </script>
                </body></html>
            """.trimIndent()
        }

        fun routeRequest(path: String, params: Map<String, String>): Triple<String, String, String> {
            return when (path) {
                "/" -> Triple("200 OK", "text/html", renderSciFiDashboardHtml(JSONObject()))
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
                "/jwt" -> {
                    val alg = (params["alg"] ?: "RS256").trim()
                    val res = if (alg.equals("none", ignoreCase = true)) {
                        "VULNERABLE JWT CONFIG: alg=none bypasses signature verification!"
                    } else {
                        "SECURE JWT CONFIG: Strict '$alg' signature validation enforced! Flag: JARVIS{JWT_ALG_NONE_BLOCKED}"
                    }
                    Triple("200 OK", "text/plain", res)
                }
                else -> Triple("404 Not Found", "text/plain", "Unknown local cyberlab route: $path")
            }
        }
    }
}
