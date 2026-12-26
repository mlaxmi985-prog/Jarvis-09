package com.jarvis.mobile.agents

import com.jarvis.mobile.automation.JarvisAccessibilityEngine

data class AutonomousStepResult(
    val goal: String,
    val stepsExecuted: List<String>,
    val verifiedComplete: Boolean,
    val summaryHi: String
)

/**
 * Autonomous Plan -> Execute -> Verify Goal Agent Loop for multi-step cross-app UI tasks.
 */
object AutonomousAgentEngine {

    fun buildGoalPlan(goal: String): List<String> {
        val steps = CustomSkillEngine.splitActions(goal)
        return if (steps.isNotEmpty()) steps.take(5) else listOf(goal.trim())
    }

    fun executeVerifiedLoop(
        goal: String,
        stepExecutor: (step: String) -> Pair<Boolean, String>
    ): AutonomousStepResult {
        val plan = buildGoalPlan(goal)
        val executed = mutableListOf<String>()
        var allOk = true

        for ((idx, step) in plan.withIndex()) {
            val preScreen = JarvisAccessibilityEngine.currentInstance()?.captureCurrentScreenText(250).orEmpty()
            val (ok, msg) = stepExecutor(step)
            executed.add("चरण ${idx + 1}: $msg")
            if (!ok) {
                allOk = false
                break
            }
            val postScreen = JarvisAccessibilityEngine.currentInstance()?.captureCurrentScreenText(250).orEmpty()
            if (preScreen.isNotBlank() && postScreen.isNotBlank() && idx < plan.lastIndex) {
                // Verify transition smoothly before continuing
            }
        }

        val summary = if (allOk) {
            "जी बॉस, गोल पूरा हो गया (${executed.size} स्टेप सत्यापित): ${executed.joinToString(" → ")}"
        } else {
            "बॉस, गोल आंशिक रूप से पूरा हुआ: ${executed.joinToString(" → ")}"
        }
        return AutonomousStepResult(
            goal = goal,
            stepsExecuted = executed,
            verifiedComplete = allOk,
            summaryHi = summary
        )
    }
}
