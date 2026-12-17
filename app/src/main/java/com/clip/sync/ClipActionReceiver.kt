package com.clip.sync

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.widget.Toast

class ClipActionReceiver : BroadcastReceiver() {
    companion object {
        const val ACTION_COPY_CLIP = "com.clip.sync.ACTION_COPY_CLIP"
        const val ACTION_SAVE_IMAGE = "com.clip.sync.ACTION_SAVE_IMAGE"
        const val ACTION_INJECT_TEXT = "com.clip.sync.ACTION_INJECT_TEXT"
        const val ACTION_STOP_RING = "com.clip.sync.ACTION_STOP_RING"
        const val EXTRA_TEXT = "extra_text"
        const val EXTRA_NOTIF_ID = "extra_notif_id"
    }

    override fun onReceive(context: Context, intent: Intent) {
        val notifId = intent.getIntExtra(EXTRA_NOTIF_ID, -1)
        when (intent.action) {
            ACTION_COPY_CLIP -> {
                val text = intent.getStringExtra(EXTRA_TEXT) ?: return
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                ClipSyncService.markLocallyApplied(text)
                cm.setPrimaryClip(ClipData.newPlainText("clipSYNC", text))
                if (notifId != -1) {
                    (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(notifId)
                }
                Toast.makeText(context, "Copied to Gboard / Clipboard", Toast.LENGTH_SHORT).show()
            }
            ACTION_INJECT_TEXT -> {
                val text = intent.getStringExtra(EXTRA_TEXT) ?: return
                if (notifId != -1) {
                    (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(notifId)
                }
                Thread {
                    val ok = RootHelper.injectText(text) || ClipAccessibilityService.pasteIntoFocusedNode(text)
                    Handler(Looper.getMainLooper()).post {
                        if (!ok) {
                            try {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                ClipSyncService.markLocallyApplied(text)
                                cm.setPrimaryClip(ClipData.newPlainText("clipSYNC", text))
                            } catch (_: Exception) {
                            }
                        }
                        Toast.makeText(
                            context,
                            if (ok) "Typed into active box!" else "Copied (tap input box & paste)",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }.start()
            }
            ACTION_STOP_RING -> {
                ClipSyncService.stopRing(context)
                if (notifId != -1) {
                    (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(notifId)
                }
            }
            ACTION_SAVE_IMAGE -> {
                val b64 = ClipSyncService.lastReceivedImageB64 ?: return
                val ok = ClipImageHelper.saveBase64ToGallery(context, b64)
                if (notifId != -1) {
                    (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(notifId)
                }
                Toast.makeText(
                    context,
                    if (ok) "Saved to Pictures/clipSYNC" else "Failed to save image",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }
}
