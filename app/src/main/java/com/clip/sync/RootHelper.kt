package com.clip.sync

import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.concurrent.TimeUnit

data class RootResult(
    val hasRoot: Boolean,
    val output: String
)

object RootHelper {

    fun checkRoot(): Boolean {
        return try {
            val pb = ProcessBuilder("su", "-c", "id").redirectErrorStream(true)
            val proc = pb.start()
            val out = BufferedReader(InputStreamReader(proc.inputStream)).use { it.readText() }
            val finished = proc.waitFor(4, TimeUnit.SECONDS)
            if (!finished) {
                proc.destroyForcibly()
                return false
            }
            out.contains("uid=0")
        } catch (_: Exception) {
            false
        }
    }

    fun runOneTapSetup(packageName: String): RootResult {
        if (!checkRoot()) {
            return RootResult(
                hasRoot = false,
                output = "Root not granted for this process. If you just enabled SU in KernelSU/Magisk, force-stop & reopen clipSYNC."
            )
        }
        val notifListener = "$packageName/$packageName.ClipNotificationListener"
        // Root-only zero-lag setup: do NOT enable Accessibility on rooted devices
        // (su logcat + su input text cover 100% of auto-copy & direct inject with zero InputDispatcher lag).
        val script = """
            pm grant $packageName android.permission.READ_LOGS 2>&1 || true
            pm grant $packageName android.permission.READ_MEDIA_IMAGES 2>&1 || true
            appops set $packageName READ_CLIPBOARD allow 2>&1 || true
            appops set $packageName SYSTEM_ALERT_WINDOW allow 2>&1 || true
            dumpsys deviceidle whitelist +$packageName 2>&1 || true
            cmd notification allow_listener $notifListener 2>&1 || true
            CUR=$(settings get secure enabled_accessibility_services)
            if [ "${'$'}CUR" != "null" ] && [ -n "${'$'}CUR" ] && echo "${'$'}CUR" | grep -q "$packageName"; then
                NEW=$(echo "${'$'}CUR" | tr ':' '\n' | grep -v "$packageName" | paste -sd ':' -)
                if [ -z "${'$'}NEW" ]; then
                    settings put secure enabled_accessibility_services ""
                else
                    settings put secure enabled_accessibility_services "${'$'}NEW"
                fi
            fi
            echo "CLIPSYNC_ROOT_OK"
            exit 0
        """.trimIndent()

        return try {
            val pb = ProcessBuilder("su").redirectErrorStream(true)
            val proc = pb.start()
            OutputStreamWriter(proc.outputStream).use { w ->
                w.write(script)
                w.write("\n")
                w.flush()
            }
            val out = BufferedReader(InputStreamReader(proc.inputStream)).use { it.readText() }
            val finished = proc.waitFor(8, TimeUnit.SECONDS)
            if (!finished) {
                proc.destroyForcibly()
                return RootResult(false, "Root setup timed out")
            }
            RootResult(out.contains("CLIPSYNC_ROOT_OK"), out.trim())
        } catch (e: Exception) {
            RootResult(false, e.message ?: "Root exec failed")
        }
    }

    fun setNotificationListenerEnabled(packageName: String, enabled: Boolean): Boolean {
        val action = if (enabled) "allow_listener" else "disallow_listener"
        val comp = "$packageName/$packageName.ClipNotificationListener"
        return runQuickRoot("cmd notification $action $comp 2>/dev/null || true")
    }

    fun disableSelfAccessibility(packageName: String): Boolean {
        val cmd = """
            CUR=$(settings get secure enabled_accessibility_services)
            if [ "${'$'}CUR" != "null" ] && [ -n "${'$'}CUR" ] && echo "${'$'}CUR" | grep -q "$packageName"; then
                NEW=$(echo "${'$'}CUR" | tr ':' '\n' | grep -v "$packageName" | paste -sd ':' -)
                settings put secure enabled_accessibility_services "${'$'}NEW"
            fi
        """.trimIndent()
        return runQuickRoot(cmd)
    }

    fun deleteFileAsRoot(path: String): Boolean {
        val clean = path.trim()
        if (!(clean.startsWith("/storage/") || clean.startsWith("/sdcard/"))) return false
        val escaped = clean.replace("'", "'\\''")
        return runQuickRoot("rm -f '$escaped' 2>/dev/null || true")
    }

    fun killOrphanWatchers(): Boolean {
        return runQuickRoot("pkill -f 'ClipboardService:E' 2>/dev/null || true")
    }

    private fun runQuickRoot(cmd: String): Boolean {
        return try {
            val proc = ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start()
            proc.inputStream.use { it.readBytes() }
            proc.waitFor(3, TimeUnit.SECONDS)
        } catch (_: Exception) {
            false
        }
    }

    fun injectText(text: String): Boolean {
        val clean = text.replace("\n", " ").trim().take(180)
        if (clean.isEmpty()) return false
        val escaped = clean
            .replace("'", "'\\''")
            .replace(" ", "%s")
        return try {
            val proc = ProcessBuilder("su", "-c", "input text '$escaped'")
                .redirectErrorStream(true)
                .start()
            proc.inputStream.use { it.readBytes() }
            proc.waitFor(4, TimeUnit.SECONDS) && proc.exitValue() == 0
        } catch (_: Exception) {
            false
        }
    }

    fun captureScreenPngBytes(): ByteArray? {
        return try {
            val proc = ProcessBuilder("su", "-c", "screencap -p").start()
            val baos = ByteArrayOutputStream()
            proc.inputStream.use { input ->
                val buf = ByteArray(16_384)
                while (true) {
                    val r = input.read(buf)
                    if (r <= 0) break
                    baos.write(buf, 0, r)
                    if (baos.size() > 14_000_000) break
                }
            }
            proc.errorStream.use { it.readBytes() }
            val ok = proc.waitFor(6, TimeUnit.SECONDS) && proc.exitValue() == 0
            val bytes = baos.toByteArray()
            if (ok && bytes.size > 100 && bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte()) {
                bytes
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }
}
