package com.clip.sync

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.os.UserManager

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED &&
            action != Intent.ACTION_USER_UNLOCKED &&
            action != Intent.ACTION_MY_PACKAGE_REPLACED
        ) {
            return
        }

        val um = context.getSystemService(UserManager::class.java)
        if (um != null && !um.isUserUnlocked) return

        ClipPowerTileService.requestUpdate(context)

        val prefs = Prefs(context)
        if (!prefs.deepFreezeActive && prefs.autoStartOnBoot && prefs.serviceEnabled && prefs.isConfigured()) {
            if (ClipSyncService.isRunning) return
            try {
                ClipSyncService.start(context)
            } catch (_: Exception) {
                // Fallback if Android 15-17 restricts direct FGS start inside BOOT_COMPLETED
                scheduleDelayedBootStart(context)
            }
        }
    }

    private fun scheduleDelayedBootStart(context: Context) {
        try {
            val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val i = Intent(context.applicationContext, ClipSyncService::class.java).apply {
                action = ClipSyncService.ACTION_START
            }
            val pi = PendingIntent.getForegroundService(
                context.applicationContext,
                9002,
                i,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            am.setAndAllowWhileIdle(
                AlarmManager.ELAPSED_REALTIME_WAKEUP,
                SystemClock.elapsedRealtime() + 5_000L,
                pi
            )
        } catch (_: Exception) {
        }
    }
}
