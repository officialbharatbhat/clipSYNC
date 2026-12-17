package com.clip.sync

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            val prefs = Prefs(context)
            if (!prefs.deepFreezeActive && prefs.autoStartOnBoot && prefs.serviceEnabled && prefs.isConfigured()) {
                try {
                    ClipSyncService.start(context)
                } catch (_: Exception) {
                }
            }
        }
    }
}
