package com.jarvis.mobile.automation

import android.accessibilityservice.AccessibilityService
import android.os.Build
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.lang.ref.WeakReference

/**
 * System-Wide Accessibility Engine for JARVIS Android OS:
 * Supports Home, Back, Recents, Notifications, Lock Screen (Android 9+),
 * auto-clicking UI elements in other apps by text/contentDescription,
 * and live Screen Reader extraction.
 */
class JarvisAccessibilityEngine : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instanceRef = WeakReference(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Lightweight passive hook; active screen traversal executes on demand
    }

    override fun onInterrupt() {
        // No-op
    }

    override fun onDestroy() {
        super.onDestroy()
        if (instanceRef?.get() === this) instanceRef = null
    }

    fun goHome(): Boolean = performGlobalAction(GLOBAL_ACTION_HOME)
    fun goBack(): Boolean = performGlobalAction(GLOBAL_ACTION_BACK)
    fun openRecents(): Boolean = performGlobalAction(GLOBAL_ACTION_RECENTS)
    fun openNotificationsShade(): Boolean = performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)

    fun lockScreen(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
        } else {
            false
        }
    }

    fun clickElementByText(targetText: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val needle = targetText.trim().lowercase()
        if (needle.isEmpty()) return false
        val match = findMatchingNode(root, needle, depth = 0) ?: return false

        var clickable: AccessibilityNodeInfo? = match
        var steps = 0
        while (clickable != null && !clickable.isClickable && steps < 5) {
            clickable = clickable.parent
            steps++
        }
        return if (clickable != null && clickable.isClickable) {
            clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        } else {
            match.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        }
    }

    private fun findMatchingNode(
        node: AccessibilityNodeInfo?,
        needle: String,
        depth: Int
    ): AccessibilityNodeInfo? {
        if (node == null || depth > 25) return null
        val txt = node.text?.toString()?.trim()?.lowercase().orEmpty()
        val desc = node.contentDescription?.toString()?.trim()?.lowercase().orEmpty()
        if ((txt.isNotEmpty() && txt.contains(needle)) || (desc.isNotEmpty() && desc.contains(needle))) {
            return node
        }
        for (i in 0 until node.childCount) {
            val found = findMatchingNode(node.getChild(i), needle, depth + 1)
            if (found != null) return found
        }
        return null
    }

    fun captureCurrentScreenText(maxChars: Int = 3500): String {
        val root = rootInActiveWindow ?: return ""
        val lines = LinkedHashSet<String>()
        collectTextNodes(root, lines, depth = 0)
        return lines.joinToString("\n").take(maxChars)
    }

    private fun collectTextNodes(node: AccessibilityNodeInfo?, out: LinkedHashSet<String>, depth: Int) {
        if (node == null || depth > 25) return
        val txt = node.text?.toString()?.trim()
        if (!txt.isNullOrEmpty()) out.add(txt)
        val desc = node.contentDescription?.toString()?.trim()
        if (!desc.isNullOrEmpty() && desc != txt) out.add(desc)
        for (i in 0 until node.childCount) {
            collectTextNodes(node.getChild(i), out, depth + 1)
        }
    }

    companion object {
        @Volatile
        private var instanceRef: WeakReference<JarvisAccessibilityEngine>? = null

        fun currentInstance(): JarvisAccessibilityEngine? = instanceRef?.get()
    }
}
