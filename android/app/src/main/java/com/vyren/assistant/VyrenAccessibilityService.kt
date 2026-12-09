package com.vyren.assistant

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/** User-enabled screen context. Never reads editable/password fields or stores history. */
class VyrenAccessibilityService : AccessibilityService() {
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val root = rootInActiveWindow ?: return
        val lines = ArrayList<String>()
        collectVisibleText(root, lines, 0)
        latestVisibleText = lines.distinct().joinToString("\n").take(5000)
        latestPackage = event.packageName?.toString().orEmpty()
        latestUpdatedAt = System.currentTimeMillis()
        root.recycle()
    }

    private fun collectVisibleText(node: AccessibilityNodeInfo?, out: MutableList<String>, depth: Int) {
        if (node == null || depth > 24 || out.size >= 180) return
        if (node.isVisibleToUser && !node.isPassword && !node.isEditable) {
            node.text?.toString()?.trim()?.takeIf { it.isNotBlank() }?.let { out.add(it) }
            node.contentDescription?.toString()?.trim()?.takeIf { it.isNotBlank() }?.let { out.add(it) }
        }
        for (i in 0 until node.childCount) collectVisibleText(node.getChild(i), out, depth + 1)
    }

    override fun onInterrupt() {}

    companion object {
        @Volatile var latestVisibleText: String = ""
        @Volatile var latestPackage: String = ""
        @Volatile var latestUpdatedAt: Long = 0L
    }
}
