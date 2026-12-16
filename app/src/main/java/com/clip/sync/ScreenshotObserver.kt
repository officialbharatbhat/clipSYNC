package com.clip.sync

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class ScreenshotObserver(
    private val context: Context,
    private val scope: CoroutineScope,
    private val onScreenshotReady: (Uri) -> Unit
) {
    private var registered = false
    @Volatile private var lastSyncedId: Long = -1L
    private var debounceJob: Job? = null

    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean, uri: Uri?) {
            super.onChange(selfChange, uri)
            // Trailing debounce: never drop the IS_PENDING=0 completion event!
            debounceJob?.cancel()
            debounceJob = scope.launch(Dispatchers.IO) {
                val delays = longArrayOf(450L, 900L, 1_600L)
                for (waitMs in delays) {
                    delay(waitMs)
                    val handledOrDone = checkLatestScreenshot()
                    if (handledOrDone) break
                }
            }
        }
    }

    fun start() {
        if (registered) return
        if (!hasMediaPermission()) return
        try {
            seedLatestId()
            context.contentResolver.registerContentObserver(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                true,
                observer
            )
            registered = true
        } catch (_: Exception) {
        }
    }

    fun stop() {
        debounceJob?.cancel()
        debounceJob = null
        if (!registered) return
        try {
            context.contentResolver.unregisterContentObserver(observer)
        } catch (_: Exception) {
        }
        registered = false
    }

    private fun hasMediaPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun seedLatestId() {
        try {
            val proj = arrayOf(MediaStore.Images.Media._ID)
            context.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                proj,
                null,
                null,
                "${MediaStore.Images.Media._ID} DESC"
            )?.use { c ->
                if (c.moveToFirst()) {
                    lastSyncedId = c.getLong(0)
                }
            }
        } catch (_: Exception) {
        }
    }

    // Returns true if synced or definitely not a pending screenshot; false means IS_PENDING=1 -> retry!
    private fun checkLatestScreenshot(): Boolean {
        return try {
            val proj = arrayOf(
                MediaStore.Images.Media._ID,
                MediaStore.Images.Media.DISPLAY_NAME,
                MediaStore.Images.Media.RELATIVE_PATH,
                MediaStore.Images.Media.DATE_ADDED,
                MediaStore.Images.Media.IS_PENDING,
                MediaStore.Images.Media.SIZE
            )
            context.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                proj,
                null,
                null,
                "${MediaStore.Images.Media._ID} DESC"
            )?.use { c ->
                if (!c.moveToFirst()) return true
                val id = c.getLong(0)
                if (id <= lastSyncedId) return true
                val name = c.getString(1).orEmpty().lowercase()
                val relPath = c.getString(2).orEmpty().lowercase()
                val dateAddedSec = c.getLong(3)
                val isPending = c.getInt(4)
                val sizeBytes = c.getLong(5)

                if (relPath.contains("clipsync") || name.startsWith("clipsync_")) {
                    lastSyncedId = id
                    return true
                }
                val isScreenshot = relPath.contains("screenshot") || name.contains("screenshot")
                if (!isScreenshot) {
                    lastSyncedId = id
                    return true
                }
                // Still being written by SystemUI -> return false so debounce loop retries!
                if (isPending != 0 || sizeBytes <= 0L) {
                    return false
                }
                val ageSec = (System.currentTimeMillis() / 1000L) - dateAddedSec
                if (ageSec <= 30L) {
                    lastSyncedId = id
                    val contentUri = Uri.withAppendedPath(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id.toString())
                    onScreenshotReady(contentUri)
                } else {
                    lastSyncedId = id
                }
                true
            } ?: true
        } catch (_: Exception) {
            true
        }
    }
}
