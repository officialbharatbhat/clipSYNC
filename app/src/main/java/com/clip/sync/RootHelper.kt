package com.clip.sync

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

data class RootResult(
    val hasRoot: Boolean,
    val output: String
)

data class GboardClearResult(
    val ok: Boolean,
    val deletedCount: Int,
    val keptPinnedCount: Int,
    val message: String
)

object RootHelper {

    private val gboardClearInProgress = AtomicBoolean(false)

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
            appops set $packageName RUN_IN_BACKGROUND allow 2>&1 || true
            appops set $packageName RUN_ANY_IN_BACKGROUND allow 2>&1 || true
            appops set $packageName START_FOREGROUND allow 2>&1 || true
            appops set $packageName AUTO_START allow 2>&1 || true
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

    fun clearGboardClipboardKeepPinned(context: Context): GboardClearResult {
        if (!gboardClearInProgress.compareAndSet(false, true)) {
            return GboardClearResult(false, 0, 0, "Gboard clear already running")
        }
        val tmpDir = File(context.cacheDir, "gb_clean")
        try {
            if (!checkRoot()) {
                return GboardClearResult(false, 0, 0, "Root required to clear Gboard clipboard")
            }
            if (tmpDir.exists()) tmpDir.deleteRecursively()
            tmpDir.mkdirs()
            val tmpDirPath = tmpDir.absolutePath.replace("'", "'\\''")

            // Step 1: Stop Gboard to flush WAL/locks, then copy DB + sidecars to temp cache
            val pullScript = """
                DB=""
                for P in /data/user/0/com.google.android.inputmethod.latin/databases/gboard_clipboard.db /data/data/com.google.android.inputmethod.latin/databases/gboard_clipboard.db /data/user_de/0/com.google.android.inputmethod.latin/databases/gboard_clipboard.db; do
                    if [ -f "${'$'}P" ]; then
                        DB="${'$'}P"
                        break
                    fi
                done
                if [ -z "${'$'}DB" ]; then
                    echo "GB_NO_DB"
                    exit 0
                fi
                am force-stop com.google.android.inputmethod.latin 2>/dev/null || true
                sleep 0.25 2>/dev/null || sleep 1
                OWNER=$(stat -c '%u:%g' "${'$'}DB" 2>/dev/null || echo "")
                PERM=$(stat -c '%a' "${'$'}DB" 2>/dev/null || echo "660")
                cp -f "${'$'}DB" '$tmpDirPath/gboard_clipboard.db' || exit 2
                for EXT in -wal -shm -journal; do
                    if [ -f "${'$'}DB${'$'}EXT" ]; then
                        cp -f "${'$'}DB${'$'}EXT" '$tmpDirPath/gboard_clipboard.db'"${'$'}EXT" 2>/dev/null || true
                    fi
                done
                APP_OWNER=$(stat -c '%u:%g' '$tmpDirPath' 2>/dev/null || echo "")
                if [ -n "${'$'}APP_OWNER" ]; then
                    chown "${'$'}APP_OWNER" '$tmpDirPath'/gboard_clipboard.db* 2>/dev/null || true
                    chmod 660 '$tmpDirPath'/gboard_clipboard.db* 2>/dev/null || true
                else
                    chmod 666 '$tmpDirPath'/gboard_clipboard.db* 2>/dev/null || true
                fi
                restorecon '$tmpDirPath'/gboard_clipboard.db* 2>/dev/null || true
                echo "GB_DB_PATH=${'$'}DB"
                echo "GB_OWNER=${'$'}OWNER"
                echo "GB_PERM=${'$'}PERM"
                echo "GB_PULL_OK"
                exit 0
            """.trimIndent()

            val suCmd = resolveMountMasterSu()
            val pullOut = runRootScript(pullScript, 8, suCmd)
            if (pullOut.contains("GB_NO_DB")) {
                return GboardClearResult(false, 0, 0, "Gboard clipboard DB not found")
            }
            if (!pullOut.contains("GB_PULL_OK")) {
                return GboardClearResult(false, 0, 0, "Failed to read Gboard clipboard DB")
            }

            val targetDbPath = pullOut.lineSequence()
                .firstOrNull { it.startsWith("GB_DB_PATH=") }
                ?.removePrefix("GB_DB_PATH=")
                ?.trim()
                ?: return GboardClearResult(false, 0, 0, "Gboard DB path missing")
            val owner = pullOut.lineSequence()
                .firstOrNull { it.startsWith("GB_OWNER=") }
                ?.removePrefix("GB_OWNER=")
                ?.trim()
                .orEmpty()
            val permRaw = pullOut.lineSequence()
                .firstOrNull { it.startsWith("GB_PERM=") }
                ?.removePrefix("GB_PERM=")
                ?.trim()
                .orEmpty()
            val perm = if (Regex("^[0-7]{3,4}$").matches(permRaw)) permRaw else "660"

            val localDbFile = File(tmpDir, "gboard_clipboard.db")
            if (!localDbFile.exists()) {
                return GboardClearResult(false, 0, 0, "Temp Gboard DB copy missing")
            }

            // Step 2: Safely verify schema and delete ONLY unpinned rows (item_type = 0)
            var deleted = 0
            var keptPinned = 0
            val db = SQLiteDatabase.openDatabase(
                localDbFile.absolutePath,
                null,
                SQLiteDatabase.OPEN_READWRITE
            )
            try {
                val hasClipsTable = db.rawQuery(
                    "SELECT name FROM sqlite_master WHERE type='table' AND name='clips'",
                    null
                ).use { it.moveToFirst() }
                if (!hasClipsTable) {
                    return GboardClearResult(false, 0, 0, "Gboard clips table not found")
                }

                var hasItemType = false
                db.rawQuery("PRAGMA table_info(clips)", null).use { c ->
                    val nameIdx = c.getColumnIndex("name")
                    while (c.moveToNext()) {
                        if (nameIdx >= 0 && c.getString(nameIdx) == "item_type") {
                            hasItemType = true
                            break
                        }
                    }
                }
                if (!hasItemType) {
                    return GboardClearResult(false, 0, 0, "Unsupported Gboard schema (aborted safely)")
                }

                val pinnedBefore = db.rawQuery(
                    "SELECT COUNT(*) FROM clips WHERE (item_type & 1) = 1",
                    null
                ).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }

                deleted = db.delete("clips", "item_type = 0", null)

                val pinnedAfter = db.rawQuery(
                    "SELECT COUNT(*) FROM clips WHERE (item_type & 1) = 1",
                    null
                ).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }

                if (pinnedAfter != pinnedBefore) {
                    return GboardClearResult(false, 0, pinnedBefore, "Pin integrity check failed (aborted)")
                }
                keptPinned = pinnedAfter

                try {
                    db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
                } catch (_: Exception) {
                }
            } finally {
                try {
                    db.close()
                } catch (_: Exception) {
                }
            }

            if (deleted == 0) {
                val msg = if (keptPinned > 0) {
                    "Gboard already clean ($keptPinned pin${if (keptPinned == 1) "" else "s"} kept)"
                } else {
                    "Gboard clipboard already empty"
                }
                return GboardClearResult(true, 0, keptPinned, msg)
            }

            // Step 3: Atomically replace Gboard DB, drop stale WAL/SHM, restore owner/perm/SELinux
            val escapedTarget = targetDbPath.replace("'", "'\\''")
            val escapedLocal = localDbFile.absolutePath.replace("'", "'\\''")
            val chownLine = if (Regex("^[0-9]+:[0-9]+$").matches(owner)) {
                "chown $owner '$escapedTarget'"
            } else {
                ""
            }
            val pushScript = """
                am force-stop com.google.android.inputmethod.latin 2>/dev/null || true
                cp -f '$escapedLocal' '$escapedTarget' || exit 2
                rm -f '${escapedTarget}-wal' '${escapedTarget}-shm' '${escapedTarget}-journal' 2>/dev/null || true
                $chownLine
                chmod $perm '$escapedTarget'
                restorecon '$escapedTarget' 2>/dev/null || true
                echo "GB_PUSH_OK"
                exit 0
            """.trimIndent()

            val pushOut = runRootScript(pushScript, 8, suCmd)
            if (!pushOut.contains("GB_PUSH_OK")) {
                return GboardClearResult(false, 0, keptPinned, "Failed to update Gboard DB")
            }

            val pinPart = if (keptPinned > 0) {
                " ($keptPinned pin${if (keptPinned == 1) "" else "s"} kept)"
            } else {
                ""
            }
            return GboardClearResult(
                ok = true,
                deletedCount = deleted,
                keptPinnedCount = keptPinned,
                message = "Gboard cleared: $deleted clip${if (deleted == 1) "" else "s"} removed$pinPart"
            )
        } catch (e: Exception) {
            return GboardClearResult(false, 0, 0, e.message ?: "Gboard clear failed")
        } finally {
            try {
                tmpDir.deleteRecursively()
            } catch (_: Exception) {
            }
            gboardClearInProgress.set(false)
        }
    }

    private fun resolveMountMasterSu(): List<String> {
        val candidates = listOf(
            listOf("su", "--mount-master"),
            listOf("su", "-M"),
            listOf("su", "-mm"),
            listOf("su")
        )
        for (cmd in candidates) {
            try {
                val pb = ProcessBuilder(cmd + listOf("-c", "id")).redirectErrorStream(true)
                val proc = pb.start()
                val out = BufferedReader(InputStreamReader(proc.inputStream)).use { it.readText() }
                val finished = proc.waitFor(2, TimeUnit.SECONDS)
                if (finished && proc.exitValue() == 0 && out.contains("uid=0")) {
                    return cmd
                }
                if (!finished) proc.destroyForcibly()
            } catch (_: Exception) {
            }
        }
        return listOf("su")
    }

    private fun runRootScript(
        script: String,
        timeoutSec: Long,
        suCmd: List<String> = listOf("su")
    ): String {
        return try {
            val pb = ProcessBuilder(suCmd).redirectErrorStream(true)
            val proc = pb.start()
            OutputStreamWriter(proc.outputStream).use { w ->
                w.write(script)
                w.write("\n")
                w.flush()
            }
            val out = BufferedReader(InputStreamReader(proc.inputStream)).use { it.readText() }
            val finished = proc.waitFor(timeoutSec, TimeUnit.SECONDS)
            if (!finished) {
                proc.destroyForcibly()
                return ""
            }
            out
        } catch (_: Exception) {
            ""
        }
    }
}
