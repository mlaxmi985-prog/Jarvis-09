package com.jarvis.mobile.core

import com.jarvis.mobile.model.VaultNoteEntry
import java.util.Locale

data class ParsedUpiTx(
    val kind: String, // credit or debit
    val amount: Double,
    val merchant: String,
    val category: String
)

/**
 * Offline Second Brain FTS search ranking + Voice Idea auto-categorizer + Auto UPI SMS parser.
 */
object SecondBrainFts {

    fun categorizeIdea(text: String): String {
        val lower = text.lowercase(Locale.ROOT)
        return when {
            listOf("code", "python", "kotlin", "c++", "bug", "api", "server", "git", "sql", "कोड").any { lower.contains(it) } -> "coding"
            listOf("video", "3d", "reel", "short", "script", "sheru", "aarav", "youtube", "scene", "वीडियो").any { lower.contains(it) } -> "video"
            listOf("todo", "task", "buy", "call", "meeting", "deadline", "remind", "कल", "मीटिंग", "काम").any { lower.contains(it) } -> "tasks"
            else -> "general"
        }
    }

    fun rankFtsMatches(notes: List<VaultNoteEntry>, query: String, limit: Int = 10): List<VaultNoteEntry> {
        val qTokens = query.trim().lowercase(Locale.ROOT)
            .split(Regex("""\W+"""))
            .filter { it.length >= 2 }
        if (qTokens.isEmpty()) return notes.take(limit)

        return notes.mapNotNull { note ->
            val titleL = note.title.lowercase(Locale.ROOT)
            val bodyL = note.content.lowercase(Locale.ROOT)
            val tagsL = note.tags.lowercase(Locale.ROOT)
            var score = 0
            for (tok in qTokens) {
                if (titleL.contains(tok)) score += 5
                if (tagsL.contains(tok)) score += 4
                if (bodyL.contains(tok)) score += 2
            }
            if (score > 0) note to score else null
        }.sortedByDescending { it.second }
            .take(limit)
            .map { it.first }
    }

    fun parseUpiTransaction(sender: String, body: String): ParsedUpiTx? {
        val lower = body.lowercase(Locale.ROOT)
        val hasMoneyWord = lower.contains("rs") || lower.contains("inr") || lower.contains("₹") || lower.contains("upi")
        val isCredit = lower.contains("credited") || lower.contains("received") || lower.contains("deposited")
        val isDebit = lower.contains("debited") || lower.contains("paid") || lower.contains("spent") || lower.contains("sent")
        if (!hasMoneyWord || (!isCredit && !isDebit)) return null

        val amtMatch = Regex("""(?i)(?:rs\.?|inr|₹)\s*([0-9,]+(?:\.[0-9]{1,2})?)""").find(body) ?: return null
        val amount = amtMatch.groupValues[1].replace(",", "").toDoubleOrNull() ?: return null
        if (amount <= 0.0) return null

        val merchant = Regex("""(?i)(?:to|at|from|by)\s+([A-Za-z0-9@._ -]{3,28})""")
            .find(body)?.groupValues?.get(1)?.trim() ?: sender.ifBlank { "UPI Transfer" }

        val mLower = merchant.lowercase(Locale.ROOT)
        val category = when {
            isCredit && !isDebit -> "Income"
            listOf("zomato", "swiggy", "cafe", "tea", "chai", "restaurant").any { mLower.contains(it) || lower.contains(it) } -> "Food"
            listOf("petrol", "fuel", "shell", "hpcl", "bpcl", "uber", "ola").any { mLower.contains(it) || lower.contains(it) } -> "Travel & Fuel"
            listOf("amazon", "flipkart", "myntra", "mart").any { mLower.contains(it) || lower.contains(it) } -> "Shopping"
            listOf("jio", "airtel", "vi", "recharge", "bill").any { mLower.contains(it) || lower.contains(it) } -> "Bills"
            else -> "General UPI"
        }

        return ParsedUpiTx(
            kind = if (isCredit && !isDebit) "credit" else "debit",
            amount = amount,
            merchant = merchant.take(36),
            category = category
        )
    }
}
