package com.jarvis.mobile.storage

import android.content.Context
import android.os.Environment
import android.os.StatFs
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.io.OutputStream

data class StorageDashboardMetrics(
    val totalGb: Double,
    val freeGb: Double,
    val usedGb: Double,
    val studioMb: Long,
    val modelsMb: Long,
    val tempCacheMb: Long
)

/**
 * Unlimited Storage (80GB+ Ready) & Memory-Safe Chunked I/O Engine:
 * Zero artificial caps on video length, scenes, Knowledge Vault records, or multi-GB GGUF models.
 */
object UnlimitedStorageManager {

    private const val CHUNK_BYTES = 64 * 1024 // 64 KB constant RAM footprint

    fun copyStreamChunked(input: InputStream, output: OutputStream, bufferSize: Int = CHUNK_BYTES): Long {
        val buf = ByteArray(bufferSize.coerceAtLeast(4096))
        var total = 0L
        while (true) {
            val read = input.read(buf)
            if (read <= 0) break
            output.write(buf, 0, read)
            total += read
        }
        output.flush()
        return total
    }

    fun dirSizeBytes(root: File?): Long {
        if (root == null || !root.exists()) return 0L
        if (root.isFile) return root.length()
        var total = 0L
        val stack = ArrayDeque<File>()
        stack.addLast(root)
        while (stack.isNotEmpty()) {
            val cur = stack.removeLast()
            val children = cur.listFiles() ?: continue
            for (c in children) {
                if (c.isFile) total += c.length() else if (c.isDirectory) stack.addLast(c)
            }
        }
        return total
    }

    fun readDashboardMetrics(context: Context): StorageDashboardMetrics {
        val stat = runCatching { StatFs(Environment.getDataDirectory().path) }.getOrNull()
        val totalBytes = stat?.totalBytes ?: 0L
        val availBytes = stat?.availableBytes ?: 0L
        val usedBytes = (totalBytes - availBytes).coerceAtLeast(0L)

        val studioPublic = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES)
            ?.let { File(it, "JARVIS_Studio") }
        val studioExt = context.getExternalFilesDir(Environment.DIRECTORY_MOVIES)?.let { File(it, "JARVIS_Studio") }
        val modelsDir = File(context.filesDir, "models")

        var tempCacheBytes = 0L
        context.cacheDir.listFiles()?.forEach { f ->
            if (f.name.startsWith("jarvis_studio_") || f.name.startsWith("tmp_")) {
                tempCacheBytes += dirSizeBytes(f)
            }
        }

        val studioBytes = dirSizeBytes(studioPublic) + dirSizeBytes(studioExt)
        val modelsBytes = dirSizeBytes(modelsDir)

        return StorageDashboardMetrics(
            totalGb = formatGb(totalBytes),
            freeGb = formatGb(availBytes),
            usedGb = formatGb(usedBytes),
            studioMb = studioBytes / (1024L * 1024L),
            modelsMb = modelsBytes / (1024L * 1024L),
            tempCacheMb = tempCacheBytes / (1024L * 1024L)
        )
    }

    fun readDashboardJson(context: Context): JSONObject {
        val m = readDashboardMetrics(context)
        return JSONObject().apply {
            put("totalGb", m.totalGb)
            put("freeGb", m.freeGb)
            put("usedGb", m.usedGb)
            put("studioMb", m.studioMb)
            put("modelsMb", m.modelsMb)
            put("tempCacheMb", m.tempCacheMb)
            put("unlimitedMode", true)
        }
    }

    fun clearTempRenderCache(context: Context): Pair<Int, Long> {
        var deletedCount = 0
        var reclaimedBytes = 0L
        context.cacheDir.listFiles()?.forEach { f ->
            if (f.name.startsWith("jarvis_studio_") || f.name.startsWith("tmp_")) {
                val sz = dirSizeBytes(f)
                if (f.deleteRecursively()) {
                    deletedCount++
                    reclaimedBytes += sz
                }
            }
        }
        return deletedCount to (reclaimedBytes / (1024L * 1024L))
    }

    fun formatGb(bytes: Long): Double {
        val gb = bytes.toDouble() / (1024.0 * 1024.0 * 1024.0)
        return (gb * 10.0).toLong() / 10.0
    }
}
