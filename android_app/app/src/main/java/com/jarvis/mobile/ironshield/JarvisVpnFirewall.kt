package com.jarvis.mobile.ironshield

import android.app.PendingIntent
import android.content.Intent
import android.net.VpnService
import android.os.ParcelFileDescriptor
import androidx.core.app.NotificationCompat
import com.jarvis.mobile.JarvisApplication
import com.jarvis.mobile.MainActivity
import com.jarvis.mobile.core.JarvisRuntime
import com.jarvis.mobile.nativecore.JarvisNativeEngine
import org.json.JSONObject
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

/**
 * Iron-Shield Local Zero-Leak DNS Firewall (VpnService + C++17 NDK packet inspection):
 * Intercepts ONLY DNS requests (10.10.0.1:53), parses queries in C++, blocks malicious/phishing/spyware
 * domains with instant NXDOMAIN responses, and forwards clean queries upstream via protected sockets.
 */
class JarvisVpnFirewall : VpnService() {

    private var tunInterface: ParcelFileDescriptor? = null
    private var workerThread: Thread? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopFirewall()
            stopSelf()
            return START_NOT_STICKY
        }
        startForegroundNotification()
        startTunLoop()
        return START_STICKY
    }

    private fun startForegroundNotification() {
        val openIntent = Intent(this, MainActivity::class.java)
        val pi = PendingIntent.getActivity(
            this,
            903,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val n = NotificationCompat.Builder(this, JarvisApplication.CHANNEL_ORB)
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentTitle("JARVIS Iron-Shield Firewall")
            .setContentText("Zero-Leak Local DNS Protection Active")
            .setOngoing(true)
            .setContentIntent(pi)
            .build()
        startForeground(903, n)
    }

    private fun startTunLoop() {
        if (tunInterface != null) return
        val builder = Builder()
            .setSession("JARVIS Iron-Shield DNS")
            .setMtu(1500)
            .addAddress("10.10.0.2", 32)
            .addDnsServer("10.10.0.1")
            .addRoute("10.10.0.1", 32)

        runCatching { builder.addDisallowedApplication(packageName) }

        val pfd = runCatching { builder.establish() }.getOrNull()
        if (pfd == null) {
            isRunning = false
            stopSelf()
            return
        }
        tunInterface = pfd
        isRunning = true

        val runtime = JarvisRuntime.getInstance(applicationContext)
        val prevCfg = runtime.db.getConfig()
        if (!prevCfg.dnsFirewallEnabled) runtime.db.saveConfig(prevCfg.copy(dnsFirewallEnabled = true))
        runtime.emitUi("state_refresh", "{}")

        workerThread = Thread({
            val input = FileInputStream(pfd.fileDescriptor)
            val output = FileOutputStream(pfd.fileDescriptor)
            val buf = ByteArray(4096)
            val upstreamPrimary = runCatching { InetAddress.getByName("1.1.1.1") }.getOrNull()

            while (isRunning && !Thread.currentThread().isInterrupted) {
                val len = runCatching { input.read(buf) }.getOrDefault(-1)
                if (len < 0) break
                if (len < 28) continue

                val domain = JarvisNativeEngine.extractDnsQueryDomain(buf, len)
                if (domain.isBlank()) continue

                val customSet = runtime.db.listBlockedDomainSet()
                val blockedCat = ThreatIntelRepository.matchBlockedCategory(domain, customSet)

                if (blockedCat != null) {
                    val nxResp = JarvisNativeEngine.buildDnsNxdomainResponse(buf, len)
                    if (nxResp != null) {
                        runCatching { synchronized(output) { output.write(nxResp) } }
                    }
                    blockedCount++
                    runtime.db.recordBlockedDomainHit(domain, blockedCat)
                    runtime.db.addSecurityEvent("DNS_BLOCKED", "Blocked [$blockedCat] domain: $domain", "critical")
                    runtime.emitUi("threat_alert", JSONObject().put("active", true).put("domain", domain).toString())
                    runtime.emitUi("state_refresh", "{}")
                    runtime.speakHuman("सावधान बॉस! संदिग्ध डोमेन $domain को आयरन-शील्ड फ़ायरवॉल ने ब्लॉक कर दिया है।", allowContinuousResume = false)
                } else if (upstreamPrimary != null) {
                    val ihl = (buf[0].toInt() and 0x0F) * 4
                    if (len > ihl + 8) {
                        val dnsReqBytes = buf.copyOfRange(ihl + 8, len)
                        val dnsAnsBytes = forwardDnsQuery(dnsReqBytes, upstreamPrimary)
                        if (dnsAnsBytes != null) {
                            val replyPkt = wrapUdpResponsePacket(buf, len, ihl, dnsAnsBytes)
                            if (replyPkt != null) {
                                runCatching { synchronized(output) { output.write(replyPkt) } }
                            }
                        }
                    }
                }
            }
        }, "JarvisDnsFirewall").apply {
            isDaemon = true
            start()
        }
    }

    private fun forwardDnsQuery(dnsPayload: ByteArray, upstream: InetAddress): ByteArray? {
        return runCatching {
            DatagramSocket().use { udp ->
                protect(udp)
                udp.soTimeout = 2500
                udp.send(DatagramPacket(dnsPayload, dnsPayload.size, upstream, 53))
                val rx = ByteArray(1500)
                val rxPkt = DatagramPacket(rx, rx.size)
                udp.receive(rxPkt)
                rx.copyOf(rxPkt.length)
            }
        }.getOrNull()
    }

    private fun wrapUdpResponsePacket(reqPkt: ByteArray, reqLen: Int, ihl: Int, dnsAns: ByteArray): ByteArray? {
        if (reqLen < ihl + 8 || ihl < 20) return null
        val totalLen = 20 + 8 + dnsAns.size
        val out = ByteArray(totalLen)
        // IPv4 header
        out[0] = 0x45.toByte()
        out[1] = 0
        out[2] = ((totalLen ushr 8) and 0xFF).toByte()
        out[3] = (totalLen and 0xFF).toByte()
        out[4] = reqPkt[4]; out[5] = reqPkt[5]
        out[6] = 0x40; out[7] = 0
        out[8] = 64
        out[9] = 17 // UDP
        // Src IP = old Dst IP, Dst IP = old Src IP
        System.arraycopy(reqPkt, 16, out, 12, 4)
        System.arraycopy(reqPkt, 12, out, 16, 4)
        var sum = 0
        var i = 0
        while (i < 20) {
            sum += ((out[i].toInt() and 0xFF) shl 8) or (out[i + 1].toInt() and 0xFF)
            i += 2
        }
        while ((sum ushr 16) != 0) sum = (sum and 0xFFFF) + (sum ushr 16)
        val csum = sum.inv() and 0xFFFF
        out[10] = ((csum ushr 8) and 0xFF).toByte()
        out[11] = (csum and 0xFF).toByte()

        // UDP header (src port = 53, dst port = old src port)
        val udpLen = 8 + dnsAns.size
        out[20] = reqPkt[ihl + 2]; out[21] = reqPkt[ihl + 3]
        out[22] = reqPkt[ihl]; out[23] = reqPkt[ihl + 1]
        out[24] = ((udpLen ushr 8) and 0xFF).toByte()
        out[25] = (udpLen and 0xFF).toByte()
        out[26] = 0; out[27] = 0
        System.arraycopy(dnsAns, 0, out, 28, dnsAns.size)
        return out
    }

    private fun stopFirewall() {
        isRunning = false
        workerThread?.interrupt()
        workerThread = null
        runCatching { tunInterface?.close() }
        tunInterface = null
        val runtime = JarvisRuntime.getInstance(applicationContext)
        val cfg = runtime.db.getConfig()
        if (cfg.dnsFirewallEnabled) runtime.db.saveConfig(cfg.copy(dnsFirewallEnabled = false))
        runtime.emitUi("state_refresh", "{}")
    }

    override fun onDestroy() {
        stopFirewall()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.jarvis.mobile.ironshield.START_VPN"
        const val ACTION_STOP = "com.jarvis.mobile.ironshield.STOP_VPN"

        @Volatile
        var isRunning: Boolean = false
            private set

        @Volatile
        var blockedCount: Long = 0L
            private set
    }
}
