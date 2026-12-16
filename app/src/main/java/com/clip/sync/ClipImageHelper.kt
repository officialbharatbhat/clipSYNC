package com.clip.sync

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import java.io.ByteArrayOutputStream

object ClipImageHelper {
    private const val MAX_LAN_RAW_BYTES = 12_000_000
    private const val MAX_CLOUD_RAW_BYTES = 2_600_000
    private const val CLOUD_FALLBACK_MAX_DIM = 2400

    fun encodeUriOriginal(context: Context, uri: Uri, allowLargeLan: Boolean): String? {
        return try {
            val rawBytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: return null
            if (rawBytes.isEmpty()) return null

            val limit = if (allowLargeLan) MAX_LAN_RAW_BYTES else MAX_CLOUD_RAW_BYTES
            if (rawBytes.size <= limit) {
                return Base64.encodeToString(rawBytes, Base64.NO_WRAP)
            }

            // Only compress if file exceeds limit (high quality WebP 90, up to 2400px)
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, opts)
            if (opts.outWidth <= 0 || opts.outHeight <= 0) return null

            var sample = 1
            while (opts.outWidth / sample > CLOUD_FALLBACK_MAX_DIM * 2 || opts.outHeight / sample > CLOUD_FALLBACK_MAX_DIM * 2) {
                sample *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
            val rawBmp = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decodeOpts) ?: return null
            val bmp = scaleDown(rawBmp, CLOUD_FALLBACK_MAX_DIM)
            val baos = ByteArrayOutputStream()
            val fmt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Bitmap.CompressFormat.WEBP_LOSSY
            } else {
                @Suppress("DEPRECATION")
                Bitmap.CompressFormat.WEBP
            }
            bmp.compress(fmt, 90, baos)
            if (bmp !== rawBmp) bmp.recycle()
            rawBmp.recycle()

            val compressed = baos.toByteArray()
            if (compressed.size > MAX_LAN_RAW_BYTES) return null
            Base64.encodeToString(compressed, Base64.NO_WRAP)
        } catch (_: Exception) {
            null
        }
    }

    fun makeCloudSafeBase64(b64: String): String {
        // Supabase Realtime WebSocket drops messages > ~1MB; keep cloud fallback <= 620KB Base64
        if (b64.length <= 620_000) return b64
        return try {
            val bytes = Base64.decode(b64, Base64.DEFAULT)
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            var sample = 1
            while (opts.outWidth / sample > 1600 * 2 || opts.outHeight / sample > 1600 * 2) {
                sample *= 2
            }
            val rawBmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
                ?: return b64
            val bmp = scaleDown(rawBmp, 1600)
            val fmt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Bitmap.CompressFormat.WEBP_LOSSY
            } else {
                @Suppress("DEPRECATION")
                Bitmap.CompressFormat.WEBP
            }
            var q = 84
            var outB64 = b64
            while (q >= 52) {
                val baos = ByteArrayOutputStream()
                bmp.compress(fmt, q, baos)
                val encoded = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
                outB64 = encoded
                if (encoded.length <= 620_000) break
                q -= 10
            }
            if (bmp !== rawBmp) bmp.recycle()
            rawBmp.recycle()
            outB64
        } catch (_: Exception) {
            b64
        }
    }

    fun makeHistoryThumb(b64: String): String {
        return try {
            val bmp = decodeBase64(b64, maxDim = 480) ?: return ""
            val baos = ByteArrayOutputStream()
            val fmt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Bitmap.CompressFormat.WEBP_LOSSY
            } else {
                @Suppress("DEPRECATION")
                Bitmap.CompressFormat.WEBP
            }
            bmp.compress(fmt, 70, baos)
            bmp.recycle()
            Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
        } catch (_: Exception) {
            ""
        }
    }

    fun decodeBase64(b64: String, maxDim: Int = 1080): Bitmap? {
        return try {
            val bytes = Base64.decode(b64, Base64.DEFAULT)
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            var sample = 1
            if (maxDim > 0 && opts.outWidth > 0 && opts.outHeight > 0) {
                while (opts.outWidth / sample > maxDim * 2 || opts.outHeight / sample > maxDim * 2) {
                    sample *= 2
                }
            }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
        } catch (_: Exception) {
            null
        }
    }

    fun detectMimeAndExt(bytes: ByteArray): Pair<String, String> {
        if (bytes.size >= 4) {
            if (bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() && bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte()) {
                return "image/png" to "png"
            }
            if (bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()) {
                return "image/jpeg" to "jpg"
            }
        }
        return "image/webp" to "webp"
    }

    fun saveBase64ToGalleryUri(context: Context, b64: String): Uri? {
        return try {
            val bytes = Base64.decode(b64, Base64.DEFAULT)
            val (mime, ext) = detectMimeAndExt(bytes)
            val filename = "clipSYNC_${System.currentTimeMillis()}.$ext"
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, filename)
                put(MediaStore.Images.Media.MIME_TYPE, mime)
                put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/clipSYNC")
            }
            val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: return null
            context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
            uri
        } catch (_: Exception) {
            null
        }
    }

    fun saveBase64ToGallery(context: Context, b64: String): Boolean {
        return saveBase64ToGalleryUri(context, b64) != null
    }

    private fun scaleDown(src: Bitmap, maxDim: Int): Bitmap {
        val w = src.width
        val h = src.height
        if (w <= maxDim && h <= maxDim) return src
        val ratio = maxDim.toFloat() / maxOf(w, h).toFloat()
        return Bitmap.createScaledBitmap(src, (w * ratio).toInt(), (h * ratio).toInt(), true)
    }
}
