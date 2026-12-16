package com.clip.sync

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class QueuedClip(
    val encryptedPayload: String,
    val clipHash: String,
    val plainPreview: String,
    val type: String,
    val ghostSec: Int
)

class OfflineQueue(context: Context) {
    private val sp = context.getSharedPreferences("clipsync_queue", Context.MODE_PRIVATE)

    @Synchronized
    fun enqueue(item: QueuedClip) {
        val list = getAll().toMutableList()
        list.removeAll { it.clipHash == item.clipHash }
        list.add(item)
        save(list.takeLast(25))
    }

    @Synchronized
    fun getAll(): List<QueuedClip> {
        val raw = sp.getString("items", null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            List(arr.length()) { i ->
                val o = arr.getJSONObject(i)
                QueuedClip(
                    encryptedPayload = o.optString("p"),
                    clipHash = o.optString("h"),
                    plainPreview = o.optString("t"),
                    type = o.optString("ty", ClipEnvelope.TYPE_TEXT),
                    ghostSec = o.optInt("g", 0)
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    @Synchronized
    fun removeByHash(hash: String) {
        val list = getAll().filterNot { it.clipHash == hash }
        save(list)
    }

    @Synchronized
    fun size(): Int = getAll().size

    @Synchronized
    fun clear() {
        sp.edit().remove("items").apply()
    }

    private fun save(list: List<QueuedClip>) {
        val arr = JSONArray()
        for (item in list) {
            arr.put(JSONObject().apply {
                put("p", item.encryptedPayload)
                put("h", item.clipHash)
                put("t", item.plainPreview)
                put("ty", item.type)
                put("g", item.ghostSec)
            })
        }
        sp.edit().putString("items", arr.toString()).apply()
    }
}
