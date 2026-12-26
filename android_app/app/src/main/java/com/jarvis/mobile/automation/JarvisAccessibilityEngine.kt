package com.jarvis.mobile.automation

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.lang.ref.WeakReference

/**
 * System-Wide Accessibility Engine for JARVIS Omega-Prime:
 * Supports Home, Back, Recents, Notifications, Quick Settings, Lock Screen, Screenshot (API 28+),
 * smooth scroll/swipe gestures inside any open app, UI node auto-clicking ("Skip ad"),
 * and WhatsApp message auto-fill & Send.
 */
class JarvisAccessibilityEngine : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instanceRef = WeakReference(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Passive hook; screen traversal executes on demand
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        super.onDestroy()
        if (instanceRef?.get() === this) instanceRef = null
    }

    fun goHome(): Boolean = performGlobalAction(GLOBAL_ACTION_HOME)
    fun goBack(): Boolean = performGlobalAction(GLOBAL_ACTION_BACK)
    fun openRecents(): Boolean = performGlobalAction(GLOBAL_ACTION_RECENTS)
    fun openNotificationsShade(): Boolean = performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
    fun openQuickSettings(): Boolean = performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)

    fun lockScreen(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
        } else {
            false
        }
    }

    fun takeScreenshot(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT)
        } else {
            false
        }
    }

    fun scrollDown(smoothReel: Boolean = false): Boolean {
        val dm = resources.displayMetrics
        val cx = dm.widthPixels * 0.5f
        val startY = dm.heightPixels * if (smoothReel) 0.80f else 0.72f
        val endY = dm.heightPixels * if (smoothReel) 0.22f else 0.30f
        return performSwipe(cx, startY, cx, endY, durationMs = if (smoothReel) 260L else 340L)
    }

    fun scrollUp(): Boolean {
        val dm = resources.displayMetrics
        val cx = dm.widthPixels * 0.5f
        return performSwipe(cx, dm.heightPixels * 0.28f, cx, dm.heightPixels * 0.74f, 340L)
    }

    fun swipeLeft(): Boolean {
        val dm = resources.displayMetrics
        val cy = dm.heightPixels * 0.5f
        return performSwipe(dm.widthPixels * 0.84f, cy, dm.widthPixels * 0.16f, cy, 260L)
    }

    fun swipeRight(): Boolean {
        val dm = resources.displayMetrics
        val cy = dm.heightPixels * 0.5f
        return performSwipe(dm.widthPixels * 0.16f, cy, dm.widthPixels * 0.84f, cy, 260L)
    }

    private fun performSwipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long): Boolean {
        val path = Path().apply {
            moveTo(x1, y1)
            lineTo(x2, y2)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceAtLeast(100L))
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return dispatchGesture(gesture, null, null)
    }

    fun clickElementByText(targetText: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val needle = targetText.trim().lowercase()
        if (needle.isEmpty()) return false

        val candidates = if (needle.contains("skip ad")) {
            listOf("skip ad", "skip ads", "skip", "ad को छोड़ें")
        } else {
            listOf(needle)
        }

        var match: AccessibilityNodeInfo? = null
        for (c in candidates) {
            match = findMatchingNode(root, c, depth = 0)
            if (match != null) break
        }
        if (match == null) return false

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

    fun typeAndSendInForegroundApp(message: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val editNode = findFirstEditableNode(root, 0) ?: return false
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, message)
        }
        val setOk = editNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        if (!setOk) return false
        return clickElementByText("send")
    }

    private fun findFirstEditableNode(node: AccessibilityNodeInfo?, depth: Int): AccessibilityNodeInfo? {
        if (node == null || depth > 25) return null
        if (node.isEditable && node.isFocusable) return node
        for (i in 0 until node.childCount) {
            val found = findFirstEditableNode(node.getChild(i), depth + 1)
            if (found != null) return found
        }
        return null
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
