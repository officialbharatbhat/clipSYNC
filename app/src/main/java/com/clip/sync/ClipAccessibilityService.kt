package com.clip.sync

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class ClipAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile var isServiceConnected: Boolean = false
        @Volatile private var instance: ClipAccessibilityService? = null

        fun disableIfRunning() {
            try {
                instance?.disableSelf()
            } catch (_: Exception) {
            }
        }

        fun pasteIntoFocusedNode(text: String): Boolean {
            val svc = instance ?: return false
            return try {
                val root = svc.rootInActiveWindow ?: return false
                val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false
                val args = Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
                }
                focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args) ||
                    focused.performAction(AccessibilityNodeInfo.ACTION_PASTE)
            } catch (_: Exception) {
                false
            }
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private var lastTriggerAt = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        isServiceConnected = true
        sendBroadcast(Intent(ClipSyncService.ACTION_STATE_CHANGED).setPackage(packageName))
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString().orEmpty().lowercase()
        if (pkg == packageName.lowercase()) return

        val prefs = Prefs(this)
        if (prefs.deepFreezeActive || prefs.receiveOnly || !prefs.autoCapture || !prefs.serviceEnabled || !prefs.isConfigured()) return

        val blocked = prefs.blockedApps.split(",").map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        if (blocked.any { pkg.contains(it) }) return

        val shouldGrab = when (event.eventType) {
            AccessibilityEvent.TYPE_VIEW_CLICKED -> {
                val label = buildString {
                    event.text?.forEach { append(it).append(' ') }
                    event.contentDescription?.let { append(it).append(' ') }
                    try {
                        event.source?.viewIdResourceName?.let { append(it) }
                    } catch (_: Exception) {
                    }
                }.trim().lowercase()
                label == "copy" ||
                    label == "cut" ||
                    label.startsWith("copy ") ||
                    label.endsWith(" copy") ||
                    label.contains("copy link") ||
                    label.contains("copy code") ||
                    label.contains("copy otp") ||
                    label.contains("id/copy") ||
                    label.contains("_copy")
            }
            AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED -> {
                val msg = event.text?.joinToString(" ")?.lowercase().orEmpty()
                msg.contains("copied")
            }
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> {
                if (pkg == "com.android.systemui") {
                    val cls = event.className?.toString().orEmpty().lowercase()
                    val msg = buildString {
                        event.text?.forEach { append(it).append(' ') }
                        event.contentDescription?.let { append(it) }
                    }.lowercase()
                    cls.contains("clipboard") || msg.contains("copied") || msg.contains("clipboard")
                } else {
                    false
                }
            }
            else -> false
        }

        if (!shouldGrab) return
        val now = System.currentTimeMillis()
        if (now - lastTriggerAt < 1_300L) return
        lastTriggerAt = now

        handler.postDelayed({
            if (ClipSyncService.isRecentlyApplied(2_200L)) return@postDelayed
            try {
                val i = Intent(this, ClipGrabActivity::class.java).apply {
                    addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_CLEAR_TOP or
                            Intent.FLAG_ACTIVITY_NO_ANIMATION
                    )
                    putExtra(ClipGrabActivity.EXTRA_SILENT, true)
                }
                startActivity(i)
            } catch (_: Exception) {
            }
        }, 160L)
    }

    override fun onUnbind(intent: Intent?): Boolean {
        if (instance === this) instance = null
        isServiceConnected = false
        sendBroadcast(Intent(ClipSyncService.ACTION_STATE_CHANGED).setPackage(packageName))
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        isServiceConnected = false
        sendBroadcast(Intent(ClipSyncService.ACTION_STATE_CHANGED).setPackage(packageName))
        super.onDestroy()
    }

    override fun onInterrupt() {}
}
