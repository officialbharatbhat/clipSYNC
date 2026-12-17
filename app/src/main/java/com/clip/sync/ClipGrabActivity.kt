package com.clip.sync

import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

class ClipGrabActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_SILENT = "extra_silent"
        const val EXTRA_TARGET_ID = "extra_target_id"
    }

    private var handled = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private val safetyTimeout = Runnable {
        if (!handled && !isFinishing) {
            handled = true
            finishSilently()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        suppressTransitions()

        if (intent?.action == Intent.ACTION_SEND) {
            val mime = intent.type.orEmpty()
            if (mime == "text/plain") {
                val shared = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim()
                if (!shared.isNullOrEmpty()) {
                    handled = true
                    ClipSyncService.sendText(this, shared)
                    Toast.makeText(this, "Syncing shared text...", Toast.LENGTH_SHORT).show()
                }
                finishSilently()
                return
            } else if (mime.startsWith("image/")) {
                handled = true
                @Suppress("DEPRECATION")
                val uri: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
                if (uri != null) {
                    Toast.makeText(this, "Syncing original image...", Toast.LENGTH_SHORT).show()
                    Thread {
                        val b64 = ClipImageHelper.encodeUriOriginal(this, uri, allowLargeLan = ClipSyncService.lanDevices.isNotEmpty())
                        runOnUiThread {
                            if (b64 != null) {
                                ClipSyncService.sendImage(this, b64)
                            } else {
                                Toast.makeText(this, "Image too large or unreadable", Toast.LENGTH_SHORT).show()
                            }
                            finishSilently()
                        }
                    }.start()
                } else {
                    finishSilently()
                }
                return
            }
        }

        mainHandler.postDelayed(safetyTimeout, 900L)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus || handled) return
        handled = true
        mainHandler.removeCallbacks(safetyTimeout)

        val silent = intent?.getBooleanExtra(EXTRA_SILENT, false) == true
        val prefs = Prefs(this)
        if (!prefs.isConfigured()) {
            if (!silent) Toast.makeText(this, "clipSYNC not configured yet", Toast.LENGTH_SHORT).show()
            finishSilently()
            return
        }

        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = cm.primaryClip
        if (clip == null || clip.itemCount == 0) {
            if (!silent) Toast.makeText(this, "Clipboard is empty", Toast.LENGTH_SHORT).show()
            finishSilently()
            return
        }

        if (prefs.skipSensitive && isSensitive(clip.description)) {
            if (!silent) Toast.makeText(this, "Skipped sensitive clipboard item", Toast.LENGTH_SHORT).show()
            finishSilently()
            return
        }

        val text = clip.getItemAt(0).coerceToText(this)?.toString()?.trim()
        if (text.isNullOrEmpty()) {
            if (!silent) Toast.makeText(this, "No text in clipboard", Toast.LENGTH_SHORT).show()
        } else {
            ClipSyncService.sendText(this, text, intent?.getStringExtra(EXTRA_TARGET_ID))
            if (!silent) Toast.makeText(this, "Synced clip!", Toast.LENGTH_SHORT).show()
        }
        finishSilently()
    }

    private fun finishSilently() {
        finish()
        suppressTransitions()
    }

    private fun suppressTransitions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0)
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(safetyTimeout)
        super.onDestroy()
    }

    private fun isSensitive(desc: ClipDescription?): Boolean {
        val extras = desc?.extras ?: return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            extras.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE, false)
        } else {
            extras.getBoolean("android.content.extra.IS_SENSITIVE", false)
        }
    }
}
