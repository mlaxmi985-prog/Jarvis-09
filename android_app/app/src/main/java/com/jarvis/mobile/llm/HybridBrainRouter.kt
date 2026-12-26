package com.jarvis.mobile.llm

import com.jarvis.mobile.data.JarvisDatabase
import com.jarvis.mobile.docs.DocumentBrain
import com.jarvis.mobile.model.BrainMode
import com.jarvis.mobile.model.ExpertMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class BrainResponse(
    val text: String,
    val engineUsed: String,
    val webUsed: Boolean,
    val docUsed: Boolean
)

/**
 * Orchestrates Hybrid AI reasoning across Online Cloud Super-Brain, Offline Qwen GGUF Brain,
 * Persistent Vault Facts, Uploaded Document Brain, Live Web Search, and Multi-Agent pipelines.
 */
class HybridBrainRouter(
    private val db: JarvisDatabase,
    private val localLlm: LocalLlmEngine,
    private val cloudAi: CloudAiEngine,
    private val docBrain: DocumentBrain
) {

    suspend fun ask(
        userPrompt: String,
        overrideMode: BrainMode? = null,
        multiAgent: Boolean = false,
        moodHint: String = "",
        onProgress: (String) -> Unit = {},
        onToken: (String) -> Unit = {}
    ): BrainResponse = withContext(Dispatchers.IO) {
        val cfg = db.getConfig()
        val expert = ExpertMode.fromId(cfg.expertMode)
        val brainMode = overrideMode ?: BrainMode.fromId(cfg.brainMode)

        val memList = db.listMemories(query = "", limit = 15)
        val memoryContext = memList.joinToString("\n") { "- [${it.category}] ${it.factKey}: ${it.factValue}" }
        val docContext = docBrain.retrieveRelevantExcerpts(userPrompt)

        val shouldWebSearch = cfg.webSearchEnabled &&
            brainMode != BrainMode.OFFLINE &&
            cloudAi.isOnline() &&
            looksTimeSensitiveOrResearch(userPrompt)

        val webContext = if (shouldWebSearch) {
            onProgress("Searching live web...")
            cloudAi.liveWebSearch(userPrompt)
        } else ""

        val systemPrompt = HumanPersonaPrompt.buildSystemPrompt(
            userName = cfg.userName,
            expertMode = expert,
            memoryContext = memoryContext,
            documentContext = docContext,
            webContext = webContext,
            routineSummary = cfg.dailyRoutineSummary,
            voiceAccent = cfg.voiceAccent,
            moodHint = moodHint
        )

        val useCloudFirst = when (brainMode) {
            BrainMode.ONLINE -> cloudAi.isOnline() && cloudAi.hasConfiguredKey(cfg)
            BrainMode.AUTO -> cloudAi.isOnline() && cloudAi.hasConfiguredKey(cfg)
            BrainMode.OFFLINE -> false
        }

        if (multiAgent) {
            return@withContext runMultiAgentTeam(
                userPrompt = userPrompt,
                baseSystem = systemPrompt,
                useCloud = useCloudFirst,
                docUsed = docContext.isNotBlank(),
                webUsed = webContext.isNotBlank(),
                onProgress = onProgress,
                onToken = onToken
            )
        }

        val answer: Pair<String, String> = if (useCloudFirst) {
            onProgress("Thinking via Cloud Super-Brain (${cfg.onlineProvider})...")
            val cloudRes = cloudAi.queryCloud(cfg, systemPrompt, userPrompt)
            if (cloudRes.isSuccess) {
                val txt = cloudRes.getOrThrow()
                onToken(txt)
                txt to "Cloud:${cfg.onlineProvider}"
            } else {
                onProgress("Cloud unavailable (${cloudRes.exceptionOrNull()?.message}) — switching to Offline GGUF...")
                runLocalWithFallback(systemPrompt, userPrompt, expert, docContext, webContext, onProgress, onToken)
            }
        } else {
            runLocalWithFallback(systemPrompt, userPrompt, expert, docContext, webContext, onProgress, onToken)
        }

        db.addChatMessage("user", userPrompt, brainMode.id, expert.id)
        db.addChatMessage("assistant", answer.first, answer.second, expert.id)

        BrainResponse(
            text = answer.first,
            engineUsed = answer.second,
            webUsed = webContext.isNotBlank(),
            docUsed = docContext.isNotBlank()
        )
    }

    private suspend fun runLocalWithFallback(
        systemPrompt: String,
        userPrompt: String,
        expert: ExpertMode,
        docContext: String,
        webContext: String,
        onProgress: (String) -> Unit,
        onToken: (String) -> Unit
    ): Pair<String, String> {
        onProgress("Running Offline Brain (${localLlm.loadedModelName})...")
        val localRes = localLlm.generateChatReply(systemPrompt, userPrompt, onToken)
        if (localRes.isSuccess) {
            return localRes.getOrThrow() to "OfflineGGUF:${localLlm.loadedModelName}"
        }
        val err = localRes.exceptionOrNull()?.message ?: "GGUF model not initialized"
        val fallback = buildString {
            appendLine("Achha ek second — offline GGUF brain load nahi ho paya ($err), par local vault se yeh details nikali hain:")
            if (docContext.isNotBlank()) {
                appendLine("\nDocument match:\n${docContext.take(700)}")
            }
            if (webContext.isNotBlank()) {
                appendLine("\nWeb context:\n${webContext.take(500)}")
            }
            appendLine("\n[${expert.title}] Tip: Settings -> Brain tab me 'Warmup Offline GGUF' dabayein ya Gemini/OpenAI API key save karein.")
        }.trim()
        onToken(fallback)
        return fallback to "LocalFallback"
    }

    private suspend fun runMultiAgentTeam(
        userPrompt: String,
        baseSystem: String,
        useCloud: Boolean,
        docUsed: Boolean,
        webUsed: Boolean,
        onProgress: (String) -> Unit,
        onToken: (String) -> Unit
    ): BrainResponse {
        val cfg = db.getConfig()

        suspend fun runStep(roleTitle: String, stepPrompt: String): Pair<String, String> {
            onProgress("Multi-Agent: $roleTitle working...")
            return if (useCloud) {
                val res = cloudAi.queryCloud(cfg, "$baseSystem\nRole now: $roleTitle", stepPrompt)
                if (res.isSuccess) res.getOrThrow() to "Cloud-Team"
                else runLocalWithFallback(baseSystem, stepPrompt, ExpertMode.fromId(cfg.expertMode), "", "", onProgress) {}
            } else {
                runLocalWithFallback(baseSystem, stepPrompt, ExpertMode.fromId(cfg.expertMode), "", "", onProgress) {}
            }
        }

        val researcherOut = runStep(
            "Researcher",
            "Break down key facts, edge cases, and technical requirements (concise bullets) for: $userPrompt"
        ).first

        val builderOut = runStep(
            "Coder & Scriptwriter",
            "Using these research notes:\n$researcherOut\nProduce the complete working solution, code, or 9:16 vertical script for: $userPrompt"
        ).first

        val reviewerOut = runStep(
            "Reviewer & Polish",
            "Review and polish this draft for accuracy, security, clarity, and natural Indian Hinglish delivery:\n$builderOut"
        ).first

        val combined = buildString {
            appendLine("[TEAM // 01 RESEARCHER]")
            appendLine(researcherOut.trim())
            appendLine()
            appendLine("[TEAM // 02 CODER & SCRIPTWRITER]")
            appendLine(builderOut.trim())
            appendLine()
            appendLine("[TEAM // 03 REVIEWER FINAL]")
            appendLine(reviewerOut.trim())
        }.trim()

        onToken(combined)
        db.addChatMessage("user", userPrompt, "multi_agent", cfg.expertMode)
        db.addChatMessage("assistant", combined, if (useCloud) "Cloud-Team" else "Offline-Team", cfg.expertMode)

        return BrainResponse(
            text = combined,
            engineUsed = if (useCloud) "MultiAgent(Cloud)" else "MultiAgent(OfflineGGUF)",
            webUsed = webUsed,
            docUsed = docUsed
        )
    }

    private fun looksTimeSensitiveOrResearch(prompt: String): Boolean {
        val p = prompt.lowercase()
        val keywords = listOf("news", "today", "latest", "weather", "price", "stock", "who is", "what is", "search", "find", "research", "kya hai", "aaj", "taza")
        return keywords.any { p.contains(it) }
    }
}
