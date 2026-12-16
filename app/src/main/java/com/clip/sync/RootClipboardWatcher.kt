package com.clip.sync

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedReader
import java.io.InputStreamReader

class RootClipboardWatcher(
    private val context: Context,
    private val scope: CoroutineScope
) {
    private var job: Job? = null
    @Volatile private var proc: Process? = null
    @Volatile var isActiveWatcher: Boolean = false
        private set

    fun start(onExternalCopyDetected: () -> Unit) {
        if (job?.isActive == true) return
        stop()
        job = scope.launch(Dispatchers.IO) {
            val pkg = context.packageName
            var lastFiredAt = 0L

            while (isActive) {
                val hasRoot = RootHelper.checkRoot()
                val hasReadLogs = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.READ_LOGS
                ) == PackageManager.PERMISSION_GRANTED

                // Prefer `su` logcat on rooted devices because Android 13-17 logd hides
                // system_server ClipboardService logs from non-root untrusted_app processes.
                val cmd = when {
                    hasRoot -> arrayOf("su", "-c", "logcat -T 1 -s ClipboardService:E ClipboardService:W")
                    hasReadLogs -> arrayOf("logcat", "-T", "1", "-s", "ClipboardService:E", "ClipboardService:W")
                    else -> {
                        isActiveWatcher = false
                        delay(8_000L)
                        continue
                    }
                }

                try {
                    val p = ProcessBuilder(*cmd).redirectErrorStream(true).start()
                    proc = p
                    isActiveWatcher = true
                    BufferedReader(InputStreamReader(p.inputStream)).use { reader ->
                        while (isActive) {
                            val line = reader.readLine() ?: break
                            if (line.contains(pkg) && line.contains("Denying clipboard access", ignoreCase = true)) {
                                val now = System.currentTimeMillis()
                                if (now - lastFiredAt > 900L) {
                                    lastFiredAt = now
                                    onExternalCopyDetected()
                                }
                            }
                        }
                    }
                } catch (_: Exception) {
                } finally {
                    isActiveWatcher = false
                    try {
                        proc?.destroyForcibly()
                    } catch (_: Exception) {
                    }
                    proc = null
                }
                delay(3_000L)
            }
        }
    }

    fun stop() {
        isActiveWatcher = false
        job?.cancel()
        job = null
        try {
            proc?.destroyForcibly()
        } catch (_: Exception) {
        }
        proc = null
    }
}
