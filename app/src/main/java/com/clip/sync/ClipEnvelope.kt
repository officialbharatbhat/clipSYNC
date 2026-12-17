package com.clip.sync

import org.json.JSONObject

data class ClipEnvelope(
    val type: String = TYPE_TEXT,
    val body: String,
    val targetDeviceId: String = "",
    val ghostSec: Int = 0,
    val senderName: String = ""
) {
    companion object {
        const val TYPE_TEXT = "text"
        const val TYPE_IMAGE = "image"
        const val TYPE_HANDOFF = "handoff"
        const val TYPE_NOTE = "note"
        const val TYPE_CMD_RING = "cmd_ring"
        const val TYPE_CMD_SNAP = "cmd_snap"
        const val TYPE_CMD_PULL_CLIP = "cmd_pull_clip"
        const val TYPE_CMD_TYPE_TEXT = "cmd_type_text"

        fun encode(env: ClipEnvelope): String {
            return JSONObject().apply {
                put("v", 2)
                put("type", env.type)
                put("body", env.body)
                if (env.targetDeviceId.isNotBlank()) put("target", env.targetDeviceId)
                if (env.ghostSec > 0) put("ghostSec", env.ghostSec)
                if (env.senderName.isNotBlank()) put("senderName", env.senderName)
            }.toString()
        }

        fun decode(raw: String): ClipEnvelope {
            val trimmed = raw.trim()
            if (trimmed.startsWith("{") && trimmed.endsWith("}")) {
                try {
                    val o = JSONObject(trimmed)
                    if (o.optInt("v", -1) == 2 && o.has("body")) {
                        return ClipEnvelope(
                            type = o.optString("type", TYPE_TEXT),
                            body = o.optString("body", ""),
                            targetDeviceId = o.optString("target", ""),
                            ghostSec = o.optInt("ghostSec", 0),
                            senderName = o.optString("senderName", "")
                        )
                    }
                } catch (_: Exception) {
                }
            }
            return ClipEnvelope(type = TYPE_TEXT, body = raw)
        }
    }
}
