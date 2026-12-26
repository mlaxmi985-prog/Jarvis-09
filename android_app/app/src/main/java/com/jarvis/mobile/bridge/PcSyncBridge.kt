package com.jarvis.mobile.bridge

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Local Wi-Fi / PC Sync Bridge using OkHttp WebSocket.
 * Syncs clipboard text, remote commands, and notes with the PC JARVIS bridge service.
 */
class PcSyncBridge(
    private val context: Context,
    private val onEvent: (type: String, payload: String) -> Unit
) {

    private val client = OkHttpClient.Builder()
        .pingInterval(20, TimeUnit.SECONDS)
        .connectTimeout(8, TimeUnit.SECONDS)
        .build()

    private var socket: WebSocket? = null

    @Volatile
    var isConnected: Boolean = false
        private set

    fun connect(wsUrl: String) {
        disconnect()
        val req = Request.Builder().url(wsUrl.trim()).build()
        socket = client.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                isConnected = true
                onEvent("connected", "Connected to PC Bridge ($wsUrl)")
                sendPacket("hello", "Android JARVIS OS connected")
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                runCatching {
                    val json = JSONObject(text)
                    val kind = json.optString("type", "message")
                    val data = json.optString("payload", text)
                    if (kind == "clipboard_set" && data.isNotBlank()) {
                        setClipboard(data)
                    }
                    onEvent(kind, data)
                }.onFailure {
                    onEvent("message", text)
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                isConnected = false
                onEvent("disconnected", "Bridge closed: $reason")
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                isConnected = false
                onEvent("error", t.message ?: "PC bridge connection failed")
            }
        })
    }

    fun sendClipboard(): Result<String> {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clipText = cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
        if (clipText.isBlank()) return Result.failure(IllegalStateException("Clipboard is empty"))
        val ok = sendPacket("clipboard_sync", clipText)
        return if (ok) Result.success("Clipboard sent to PC (${clipText.length} chars)")
        else Result.failure(IllegalStateException("PC bridge not connected"))
    }

    fun sendCommand(commandText: String): Boolean = sendPacket("command", commandText)

    private fun sendPacket(type: String, payload: String): Boolean {
        val ws = socket ?: return false
        val msg = JSONObject().apply {
            put("type", type)
            put("payload", payload)
            put("timestampMs", System.currentTimeMillis())
        }.toString()
        return ws.send(msg)
    }

    private fun setClipboard(text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("JARVIS PC Sync", text))
    }

    fun disconnect() {
        isConnected = false
        runCatching { socket?.close(1000, "User disconnect") }
        socket = null
    }
}
