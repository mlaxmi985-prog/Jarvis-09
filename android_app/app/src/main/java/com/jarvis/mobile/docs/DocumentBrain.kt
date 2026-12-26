package com.jarvis.mobile.docs

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.jarvis.mobile.data.JarvisDatabase
import com.jarvis.mobile.model.DocumentRecord
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import kotlin.coroutines.resume

/**
 * Local Document & PDF Brain: extracts text from PDFs (PdfBox), plain text/CSV/code files,
 * and images/bills (ML Kit on-device OCR) and indexes chunks into SQLite for offline Q&A.
 */
class DocumentBrain(
    private val context: Context,
    private val db: JarvisDatabase
) {

    suspend fun ingestDocumentUri(uri: Uri): Result<DocumentRecord> = withContext(Dispatchers.IO) {
        runCatching {
            val resolver = context.contentResolver
            val mime = resolver.getType(uri) ?: "application/octet-stream"
            val name = resolveDisplayName(uri) ?: "uploaded_document"

            val extracted = when {
                mime.contains("pdf", true) || name.endsWith(".pdf", true) -> extractPdfText(uri)
                mime.startsWith("image/") || name.endsWith(".png", true) || name.endsWith(".jpg", true) || name.endsWith(".jpeg", true) ->
                    extractImageOcrText(uri)
                else -> extractPlainText(uri)
            }.trim()

            if (extracted.isBlank()) {
                throw IllegalStateException("No readable text extracted from $name (MIME: $mime)")
            }

            val capped = extracted.take(120_000)
            val chunks = chunkText(capped, chunkSize = 600)
            val previewSummary = capped.lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .take(5)
                .joinToString(" | ")
                .take(360)

            val id = db.addDocument(
                title = name,
                mimeType = mime,
                summary = previewSummary,
                fullText = capped,
                chunkCount = chunks.size
            )
            DocumentRecord(
                id = id,
                title = name,
                mimeType = mime,
                summary = previewSummary,
                fullText = capped,
                chunkCount = chunks.size,
                timestampMs = System.currentTimeMillis()
            )
        }
    }

    fun retrieveRelevantExcerpts(query: String, maxChars: Int = 1800): String {
        val docs = db.listDocuments(limit = 10)
        if (docs.isEmpty()) return ""
        val terms = query.lowercase()
            .split(Regex("[^a-z0-9\\u0900-\\u097f]+"))
            .filter { it.length >= 3 }
            .distinct()

        val scored = mutableListOf<Pair<Int, String>>()
        for (doc in docs) {
            val chunks = chunkText(doc.fullText, chunkSize = 520)
            for (chunk in chunks) {
                val lower = chunk.lowercase()
                val score = if (terms.isEmpty()) 1 else terms.count { lower.contains(it) }
                if (score > 0 || scored.isEmpty()) {
                    scored.add(score to "[Doc: ${doc.title}] $chunk")
                }
            }
        }
        return scored.sortedByDescending { it.first }
            .take(4)
            .joinToString("\n---\n") { it.second }
            .take(maxChars)
    }

    private fun extractPdfText(uri: Uri): String {
        context.contentResolver.openInputStream(uri)?.use { stream ->
            PDDocument.load(stream).use { pdDoc ->
                val stripper = PDFTextStripper()
                stripper.sortByPosition = true
                return stripper.getText(pdDoc).orEmpty()
            }
        } ?: throw IllegalStateException("Unable to open PDF stream")
    }

    private fun extractPlainText(uri: Uri): String {
        context.contentResolver.openInputStream(uri)?.use { stream ->
            BufferedReader(InputStreamReader(stream)).use { reader ->
                return reader.readText()
            }
        } ?: throw IllegalStateException("Unable to open text file")
    }

    private suspend fun extractImageOcrText(uri: Uri): String = suspendCancellableCoroutine { cont ->
        try {
            val image = InputImage.fromFilePath(context, uri)
            val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            recognizer.process(image)
                .addOnSuccessListener { result ->
                    if (cont.isActive) cont.resume(result.text.orEmpty())
                }
                .addOnFailureListener { e ->
                    if (cont.isActive) cont.resume("OCR error: ${e.message}")
                }
        } catch (t: Throwable) {
            if (cont.isActive) cont.resume("Image read error: ${t.message}")
        }
    }

    private fun resolveDisplayName(uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && cursor.moveToFirst()) cursor.getString(idx) else null
            }
        }.getOrNull() ?: uri.lastPathSegment
    }

    companion object {
        fun chunkText(text: String, chunkSize: Int = 550): List<String> {
            val clean = text.replace(Regex("\\s+"), " ").trim()
            if (clean.isEmpty()) return emptyList()
            val out = mutableListOf<String>()
            var i = 0
            while (i < clean.length) {
                val end = (i + chunkSize).coerceAtMost(clean.length)
                out.add(clean.substring(i, end))
                i = if (end == clean.length) end else (end - 60).coerceAtLeast(i + 1)
            }
            return out
        }
    }
}
