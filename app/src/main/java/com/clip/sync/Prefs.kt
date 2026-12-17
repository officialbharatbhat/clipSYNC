package com.clip.sync

import android.content.Context
import android.os.Build
import android.util.Base64
import org.json.JSONArray
import java.util.Calendar
import org.json.JSONObject
import java.security.SecureRandom
import java.util.UUID

data class ClipItem(
    val text: String,
    val sourceRole: String,
    val timestamp: Long,
    val outgoing: Boolean,
    val type: String = ClipEnvelope.TYPE_TEXT,
    val senderName: String = ""
)

data class BackupRestoreResult(
    val pinsCount: Int,
    val prefsCount: Int
)

class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("clipsync_prefs", Context.MODE_PRIVATE)

    companion object {
        const val ROLE_PRIMARY = "PRIMARY"
        const val ROLE_SECONDARY = "SECONDARY"
        const val MODE_HUB = "HUB"
        const val MODE_ALL = "ALL"
        const val DEFAULT_URL = ""
        private const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        private const val BACKUP_SCHEMA = "clipsync_backup_v1"
    }

    var supabaseUrl: String
        get() = sp.getString("supabase_url", DEFAULT_URL)?.trim().orEmpty().ifEmpty { DEFAULT_URL }
        set(v) = sp.edit().putString("supabase_url", v.trim().trimEnd('/')).apply()

    var supabaseKey: String
        get() = sp.getString("supabase_key", "")?.trim().orEmpty()
        set(v) = sp.edit().putString("supabase_key", v.trim()).apply()

    var roomId: String
        get() {
            val existing = sp.getString("room_id", null)
            if (!existing.isNullOrBlank()) return existing
            val generated = "ROOM-" + randomCode(6)
            sp.edit().putString("room_id", generated).apply()
            return generated
        }
        set(v) = sp.edit().putString("room_id", v.trim()).apply()

    var secretKey: String
        get() {
            val existing = sp.getString("secret_key", null)
            if (!existing.isNullOrBlank()) return existing
            val generated = randomCode(16)
            sp.edit().putString("secret_key", generated).apply()
            return generated
        }
        set(v) = sp.edit().putString("secret_key", v.trim()).apply()

    val deviceId: String
        get() {
            val existing = sp.getString("device_id", null)
            if (!existing.isNullOrBlank()) return existing
            val cleanModel = Build.MODEL.replace(Regex("[^A-Za-z0-9_-]"), "_")
            val id = "$cleanModel-${UUID.randomUUID().toString().take(8)}"
            sp.edit().putString("device_id", id).apply()
            return id
        }

    var deviceName: String
        get() = sp.getString("device_name", null)?.trim()?.takeIf { it.isNotEmpty() }
            ?: Build.MODEL.ifBlank { "Android" }
        set(v) = sp.edit().putString("device_name", v.trim()).apply()

    var deviceRole: String
        get() = sp.getString("device_role", ROLE_PRIMARY) ?: ROLE_PRIMARY
        set(v) = sp.edit().putString("device_role", v).apply()

    var syncMode: String
        get() = sp.getString("sync_mode", MODE_HUB) ?: MODE_HUB
        set(v) = sp.edit().putString("sync_mode", v).apply()

    var targetDeviceId: String
        get() = sp.getString("target_device_id", "") ?: ""
        set(v) = sp.edit().putString("target_device_id", v).apply()

    var ghostMode: Boolean
        get() = sp.getBoolean("ghost_mode", false)
        set(v) = sp.edit().putBoolean("ghost_mode", v).apply()

    var cleanUrls: Boolean
        get() = sp.getBoolean("clean_urls", true)
        set(v) = sp.edit().putBoolean("clean_urls", v).apply()

    var autoCopy: Boolean
        get() = sp.getBoolean("auto_copy", true)
        set(v) = sp.edit().putBoolean("auto_copy", v).apply()

    var showNotification: Boolean
        get() = sp.getBoolean("show_notification", true)
        set(v) = sp.edit().putBoolean("show_notification", v).apply()

    var showPopup: Boolean
        get() = sp.getBoolean("show_popup", false)
        set(v) = sp.edit().putBoolean("show_popup", v).apply()

    var skipSensitive: Boolean
        get() = sp.getBoolean("skip_sensitive", true)
        set(v) = sp.edit().putBoolean("skip_sensitive", v).apply()

    var autoCapture: Boolean
        get() = sp.getBoolean("auto_capture", true)
        set(v) = sp.edit().putBoolean("auto_capture", v).apply()

    var autoCleanCloud: Boolean
        get() = sp.getBoolean("auto_clean_cloud", true)
        set(v) = sp.edit().putBoolean("auto_clean_cloud", v).apply()

    var autoStartOnBoot: Boolean
        get() = sp.getBoolean("auto_start_boot", true)
        set(v) = sp.edit().putBoolean("auto_start_boot", v).apply()

    var autoGhostOtp: Boolean
        get() = sp.getBoolean("auto_ghost_otp", true)
        set(v) = sp.edit().putBoolean("auto_ghost_otp", v).apply()

    var autoHandoffLinks: Boolean
        get() = sp.getBoolean("auto_handoff_links", false)
        set(v) = sp.edit().putBoolean("auto_handoff_links", v).apply()

    var autoSaveImages: Boolean
        get() = sp.getBoolean("auto_save_images", true)
        set(v) = sp.edit().putBoolean("auto_save_images", v).apply()

    var autoForwardOtp: Boolean
        get() = sp.getBoolean("auto_forward_otp", true)
        set(v) = sp.edit().putBoolean("auto_forward_otp", v).apply()

    var autoTypeOtp: Boolean
        get() = sp.getBoolean("auto_type_otp", false)
        set(v) = sp.edit().putBoolean("auto_type_otp", v).apply()

    var scratchpadText: String
        get() = sp.getString("scratchpad_text", "") ?: ""
        set(v) = sp.edit().putString("scratchpad_text", v).apply()

    var autoSyncScreenshots: Boolean
        get() = sp.getBoolean("auto_sync_screenshots", true)
        set(v) = sp.edit().putBoolean("auto_sync_screenshots", v).apply()

    var lanTurbo: Boolean
        get() = sp.getBoolean("lan_turbo", true)
        set(v) = sp.edit().putBoolean("lan_turbo", v).apply()

    var blockedApps: String
        get() = sp.getString("blocked_apps", "keepass,bitwarden,1password,proton.pass") ?: ""
        set(v) = sp.edit().putString("blocked_apps", v.trim()).apply()

    var deepFreezeActive: Boolean
        get() = sp.getBoolean("deep_freeze_active", false)
        set(v) {
            sp.edit().putBoolean("deep_freeze_active", v).commit()
        }

    fun setServicePowerState(enabled: Boolean, frozen: Boolean) {
        sp.edit()
            .putBoolean("service_enabled", enabled)
            .putBoolean("deep_freeze_active", frozen)
            .commit()
    }

    var receiveOnly: Boolean
        get() = sp.getBoolean("receive_only", false)
        set(v) { sp.edit().putBoolean("receive_only", v).commit() }

    var serviceEnabled: Boolean
        get() = sp.getBoolean("service_enabled", false)
        set(v) = sp.edit().putBoolean("service_enabled", v).apply()

    fun isConfigured(): Boolean =
        supabaseUrl.startsWith("https://") &&
            supabaseKey.isNotBlank() &&
            roomId.isNotBlank() &&
            secretKey.length >= 6

    private fun saveHistoryList(items: List<ClipItem>) {
        val arr = JSONArray()
        for (c in items) {
            arr.put(JSONObject().apply {
                put("text", c.text)
                put("role", c.sourceRole)
                put("ts", c.timestamp)
                put("out", c.outgoing)
                put("type", c.type)
                put("name", c.senderName)
            })
        }
        sp.edit().putString("history_json", arr.toString()).apply()
    }

    fun addHistory(item: ClipItem) {
        val list = getHistory().toMutableList()
        if (item.type != ClipEnvelope.TYPE_IMAGE) {
            list.removeAll { it.text == item.text && it.type == item.type }
        }
        list.add(0, item)
        // Prune expired items + keep max 20 items (and max 3 images so SharedPreferences stays tiny)
        var imgCount = 0
        val filtered = pruneExpiredHistory(list).filter {
            if (it.type == ClipEnvelope.TYPE_IMAGE) {
                imgCount++
                imgCount <= 3
            } else true
        }.take(20)
        saveHistoryList(filtered)
    }

    fun updateHistoryItem(timestamp: Long, oldText: String, newText: String): Boolean {
        val clean = newText.trim()
        if (clean.isEmpty()) return false
        val list = getHistory().toMutableList()
        val idx = list.indexOfFirst {
            it.type != ClipEnvelope.TYPE_IMAGE && it.timestamp == timestamp && it.text == oldText
        }.let { found ->
            if (found >= 0) found else list.indexOfFirst { it.type != ClipEnvelope.TYPE_IMAGE && it.text == oldText }
        }
        if (idx < 0) return false
        val current = list[idx]
        list[idx] = current.copy(text = clean)
        saveHistoryList(list)
        return true
    }

    private fun pruneExpiredHistory(items: List<ClipItem>): List<ClipItem> {
        val hours = historyExpiryHours
        if (hours <= 0) return items
        val cutoffMs = System.currentTimeMillis() - (hours * 3_600_000L)
        return items.filter { it.timestamp <= 0L || it.timestamp >= cutoffMs }
    }

    fun getHistory(): List<ClipItem> {
        val raw = sp.getString("history_json", null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            val all = List(arr.length()) { i ->
                val o = arr.getJSONObject(i)
                ClipItem(
                    text = o.optString("text"),
                    sourceRole = o.optString("role", ROLE_SECONDARY),
                    timestamp = o.optLong("ts", 0L),
                    outgoing = o.optBoolean("out", false),
                    type = o.optString("type", ClipEnvelope.TYPE_TEXT),
                    senderName = o.optString("name", "")
                )
            }
            val valid = pruneExpiredHistory(all)
            if (valid.size != all.size) {
                saveHistoryList(valid)
            }
            valid
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun clearHistory() {
        sp.edit().remove("history_json").apply()
    }

    fun clearAllClips() {
        sp.edit().remove("history_json").remove("pinned_json").apply()
    }

    private fun savePinnedList(items: List<String>) {
        val arr = JSONArray()
        items.filter { it.isNotBlank() }.distinct().take(30).forEach { arr.put(it) }
        sp.edit().putString("pinned_json", arr.toString()).apply()
    }

    fun getPinned(): List<String> {
        val raw = sp.getString("pinned_json", null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            List(arr.length()) { i -> arr.optString(i) }.filter { it.isNotBlank() }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun isPinned(text: String): Boolean = getPinned().contains(text)

    fun addPin(text: String): Boolean {
        val clean = text.trim()
        if (clean.isEmpty()) return false
        val list = getPinned().toMutableList()
        list.remove(clean)
        list.add(0, clean)
        savePinnedList(list)
        return true
    }

    fun updatePin(oldText: String, newText: String): Boolean {
        val clean = newText.trim()
        if (clean.isEmpty()) return false
        val list = getPinned().toMutableList()
        val idx = list.indexOf(oldText)
        if (idx < 0) return false
        list[idx] = clean
        savePinnedList(list)
        return true
    }

    fun togglePin(text: String): Boolean {
        val list = getPinned().toMutableList()
        val pinnedNow = if (list.contains(text)) {
            list.remove(text)
            false
        } else {
            list.add(0, text)
            true
        }
        savePinnedList(list)
        return pinnedNow
    }

    private fun randomCode(len: Int): String {
        val rng = SecureRandom()
        return buildString(len) {
            repeat(len) { append(ALPHABET[rng.nextInt(ALPHABET.length)]) }
        }
    }

    // === v3.0 Features ===
    var autoDeleteScreenshots: Boolean
        get() = sp.getBoolean("auto_delete_screenshots", false)
        set(v) = sp.edit().putBoolean("auto_delete_screenshots", v).apply()

    var quietHoursEnabled: Boolean
        get() = sp.getBoolean("quiet_hours_enabled", false)
        set(v) = sp.edit().putBoolean("quiet_hours_enabled", v).apply()

    var quietStartHour: Int
        get() = sp.getInt("quiet_start_hour", 23)
        set(v) = sp.edit().putInt("quiet_start_hour", v.coerceIn(0, 23)).apply()

    var quietEndHour: Int
        get() = sp.getInt("quiet_end_hour", 7)
        set(v) = sp.edit().putInt("quiet_end_hour", v.coerceIn(0, 23)).apply()

    fun isQuietHoursNow(): Boolean {
        if (!quietHoursEnabled) return false
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val s = quietStartHour
        val e = quietEndHour
        return if (s <= e) (h in s until e) else (h >= s || h < e)
    }

    var historyExpiryHours: Int
        get() = sp.getInt("history_expiry_hours", 0)
        set(v) = sp.edit().putInt("history_expiry_hours", v).apply()

    val lanSyncCount: Int get() = sp.getInt("stat_lan_count", 0)
    val cloudSyncCount: Int get() = sp.getInt("stat_cloud_count", 0)
    val lanSavedKb: Long get() = sp.getLong("stat_lan_saved_kb", 0L)

    fun recordLanSync(bytes: Int) {
        val addKb = maxOf(1L, (bytes / 1024L))
        sp.edit()
            .putInt("stat_lan_count", lanSyncCount + 1)
            .putLong("stat_lan_saved_kb", lanSavedKb + addKb)
            .apply()
    }

    fun recordCloudSync() {
        sp.edit().putInt("stat_cloud_count", cloudSyncCount + 1).apply()
    }

    fun resetSyncStats() {
        sp.edit()
            .putInt("stat_lan_count", 0)
            .putInt("stat_cloud_count", 0)
            .putLong("stat_lan_saved_kb", 0L)
            .apply()
    }

    // === v3.3.5 ROM Flash JSON Backup & Restore (Credentials Excluded for Safety) ===
    fun exportSettingsBackupJson(): String {
        val root = JSONObject()
        root.put("schema", BACKUP_SCHEMA)
        root.put("appVersion", BuildConfig.VERSION_NAME)
        root.put("exportedAt", System.currentTimeMillis())

        val pinsArr = JSONArray()
        getPinned().forEach { pinsArr.put(it) }
        root.put("pinned", pinsArr)
        root.put("blockedApps", blockedApps)

        root.put("quietHours", JSONObject().apply {
            put("enabled", quietHoursEnabled)
            put("startHour", quietStartHour)
            put("endHour", quietEndHour)
        })

        root.put("device", JSONObject().apply {
            put("name", deviceName)
            put("role", deviceRole)
            put("syncMode", syncMode)
            put("receiveOnly", receiveOnly)
        })

        root.put("prefs", JSONObject().apply {
            put("autoStartOnBoot", autoStartOnBoot)
            put("autoCopy", autoCopy)
            put("showNotification", showNotification)
            put("showPopup", showPopup)
            put("autoCapture", autoCapture)
            put("cleanUrls", cleanUrls)
            put("skipSensitive", skipSensitive)
            put("autoCleanCloud", autoCleanCloud)
            put("autoSaveImages", autoSaveImages)
            put("autoSyncScreenshots", autoSyncScreenshots)
            put("lanTurbo", lanTurbo)
            put("autoForwardOtp", autoForwardOtp)
            put("autoTypeOtp", autoTypeOtp)
            put("autoGhostOtp", autoGhostOtp)
            put("autoHandoffLinks", autoHandoffLinks)
            put("autoDeleteScreenshots", autoDeleteScreenshots)
            put("ghostMode", ghostMode)
            put("historyExpiryHours", historyExpiryHours)
        })
        return root.toString(2)
    }

    fun importSettingsBackupJson(raw: String): BackupRestoreResult? {
        return try {
            val root = JSONObject(raw.trim())
            val schema = root.optString("schema", "")
            if (schema.isNotEmpty() && schema != BACKUP_SCHEMA) return null
            if (!root.has("pinned") && !root.has("prefs") && !root.has("blockedApps") && !root.has("quietHours")) {
                return null
            }

            var pinsRestored = 0
            var prefsRestored = 0
            val ed = sp.edit()

            if (root.has("pinned")) {
                val arr = root.optJSONArray("pinned")
                if (arr != null) {
                    val out = JSONArray()
                    val seen = linkedSetOf<String>()
                    for (i in 0 until arr.length()) {
                        val s = arr.optString(i, "").trim()
                        if (s.isNotEmpty() && seen.add(s) && seen.size <= 30) {
                            out.put(s)
                        }
                    }
                    ed.putString("pinned_json", out.toString())
                    pinsRestored = seen.size
                }
            }

            if (root.has("blockedApps")) {
                ed.putString("blocked_apps", root.optString("blockedApps", "").trim())
                prefsRestored++
            }

            root.optJSONObject("quietHours")?.let { q ->
                if (q.has("enabled")) {
                    ed.putBoolean("quiet_hours_enabled", q.optBoolean("enabled", false))
                    prefsRestored++
                }
                if (q.has("startHour")) {
                    ed.putInt("quiet_start_hour", q.optInt("startHour", 23).coerceIn(0, 23))
                    prefsRestored++
                }
                if (q.has("endHour")) {
                    ed.putInt("quiet_end_hour", q.optInt("endHour", 7).coerceIn(0, 23))
                    prefsRestored++
                }
            }

            root.optJSONObject("device")?.let { d ->
                val dn = d.optString("name", "").trim()
                if (dn.isNotEmpty()) {
                    ed.putString("device_name", dn)
                    prefsRestored++
                }
                val role = d.optString("role", "")
                if (role == ROLE_PRIMARY || role == ROLE_SECONDARY) {
                    ed.putString("device_role", role)
                    prefsRestored++
                }
                val mode = d.optString("syncMode", "")
                if (mode == MODE_HUB || mode == MODE_ALL) {
                    ed.putString("sync_mode", mode)
                    prefsRestored++
                }
                if (d.has("receiveOnly")) {
                    ed.putBoolean("receive_only", d.optBoolean("receiveOnly", false))
                    prefsRestored++
                }
            }

            root.optJSONObject("prefs")?.let { p ->
                val boolKeys = listOf(
                    "autoStartOnBoot" to "auto_start_boot",
                    "autoCopy" to "auto_copy",
                    "showNotification" to "show_notification",
                    "showPopup" to "show_popup",
                    "autoCapture" to "auto_capture",
                    "cleanUrls" to "clean_urls",
                    "skipSensitive" to "skip_sensitive",
                    "autoCleanCloud" to "auto_clean_cloud",
                    "autoSaveImages" to "auto_save_images",
                    "autoSyncScreenshots" to "auto_sync_screenshots",
                    "lanTurbo" to "lan_turbo",
                    "autoForwardOtp" to "auto_forward_otp",
                    "autoTypeOtp" to "auto_type_otp",
                    "autoGhostOtp" to "auto_ghost_otp",
                    "autoHandoffLinks" to "auto_handoff_links",
                    "autoDeleteScreenshots" to "auto_delete_screenshots",
                    "ghostMode" to "ghost_mode"
                )
                for ((jsonKey, prefKey) in boolKeys) {
                    if (p.has(jsonKey)) {
                        ed.putBoolean(prefKey, p.optBoolean(jsonKey))
                        prefsRestored++
                    }
                }
                if (p.has("historyExpiryHours")) {
                    val hrs = p.optInt("historyExpiryHours", 0)
                    val safeHrs = if (hrs == 24 || hrs == 168) hrs else 0
                    ed.putInt("history_expiry_hours", safeHrs)
                    prefsRestored++
                }
            }

            ed.commit()
            BackupRestoreResult(pinsRestored, prefsRestored)
        } catch (_: Exception) {
            null
        }
    }

    fun exportPairingBundle(): String {
        val json = JSONObject().apply {
            put("u", supabaseUrl)
            put("k", supabaseKey)
            put("r", roomId)
            put("s", secretKey)
        }.toString()
        val b64 = Base64.encodeToString(json.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        return "CLIPSYNC_PAIR:$b64"
    }

    fun importPairingBundle(raw: String): Boolean {
        val trimmed = raw.trim()
        val b64 = when {
            trimmed.startsWith("CLIPSYNC_PAIR:") -> trimmed.removePrefix("CLIPSYNC_PAIR:").trim()
            trimmed.startsWith("clipsync://") -> trimmed.removePrefix("clipsync://").trim()
            else -> return false
        }
        return try {
            val jsonStr = String(Base64.decode(b64, Base64.DEFAULT), Charsets.UTF_8)
            val o = JSONObject(jsonStr)
            val u = o.optString("u", "").trim().trimEnd('/')
            val k = o.optString("k", "").trim()
            val r = o.optString("r", "").trim()
            val s = o.optString("s", "").trim()
            if (!u.startsWith("https://") || k.isEmpty() || r.isEmpty() || s.length < 6) return false
            sp.edit()
                .putString("supabase_url", u)
                .putString("supabase_key", k)
                .putString("room_id", r)
                .putString("secret_key", s)
                .commit()
            true
        } catch (_: Exception) {
            false
        }
    }
}
