package com.clip.sync

import android.app.Notification
import android.content.Intent
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

class ClipNotificationListener : NotificationListenerService() {

    companion object {
        @Volatile var isListenerConnected: Boolean = false
    }

    @Volatile private var lastOtp: String = ""
    @Volatile private var lastOtpAt: Long = 0L

    override fun onListenerConnected() {
        super.onListenerConnected()
        isListenerConnected = true
        sendBroadcast(Intent(ClipSyncService.ACTION_STATE_CHANGED).setPackage(packageName))
    }

    override fun onListenerDisconnected() {
        isListenerConnected = false
        sendBroadcast(Intent(ClipSyncService.ACTION_STATE_CHANGED).setPackage(packageName))
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        val pkg = sbn.packageName.orEmpty().lowercase()
        if (pkg == packageName.lowercase()) return
        if (sbn.isOngoing) return

        val prefs = Prefs(this)
        if (!prefs.autoForwardOtp || !prefs.serviceEnabled || !prefs.isConfigured()) return

        val blocked = prefs.blockedApps.split(",").map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        if (blocked.any { pkg.contains(it) }) return

        val extras = sbn.notification?.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
        val combined = listOf(title, bigText.ifBlank { text }).filter { it.isNotBlank() }.joinToString("\n")
        if (combined.length < 4) return

        val otp = ClipSmartParser.extractOtp(combined) ?: return
        val now = System.currentTimeMillis()
        if (otp == lastOtp && (now - lastOtpAt) < 12_000L) return
        lastOtp = otp
        lastOtpAt = now

        // Beam ONLY the clean OTP as a 30s Ghost clip!
        ClipSyncService.sendOtp(this, otp)
    }
}
