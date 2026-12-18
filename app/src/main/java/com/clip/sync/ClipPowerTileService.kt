package com.clip.sync

import android.app.Dialog
import android.app.PendingIntent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.UserManager
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.text.TextUtils
import android.util.TypedValue
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.Window
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.res.ResourcesCompat
import com.google.android.material.materialswitch.MaterialSwitch

class ClipPowerTileService : TileService() {

    private data class ConnSnapshot(
        val peers: List<OnlineDevice>,
        val lanIds: Set<String>,
        val netLabel: String,
        val netBadge: String,
        val peerCountLabel: String
    )

    private val tileHandler = Handler(Looper.getMainLooper())
    private var tileTickStep = 0
    private var isListening = false

    private val tileTicker = object : Runnable {
        override fun run() {
            if (!isListening) return
            val prefs = Prefs(this@ClipPowerTileService)
            val active = ClipSyncService.isRunning && prefs.serviceEnabled && !prefs.deepFreezeActive
            if (!active) return
            tileTickStep = (tileTickStep + 1) % 3
            refreshTile()
            tileHandler.postDelayed(this, 2000L)
        }
    }

    companion object {
        fun requestUpdate(context: Context) {
            try {
                requestListeningState(
                    context.applicationContext,
                    ComponentName(context.applicationContext, ClipPowerTileService::class.java)
                )
            } catch (_: Exception) {
            }
        }
    }

    private fun isDeviceUnlocked(): Boolean {
        return try {
            val um = getSystemService(UserManager::class.java)
            um?.isUserUnlocked ?: true
        } catch (_: Exception) {
            true
        }
    }

    override fun onTileAdded() {
        super.onTileAdded()
        refreshTile()
    }

    override fun onStartListening() {
        super.onStartListening()
        isListening = true
        tileTickStep = 0
        tileHandler.removeCallbacks(tileTicker)
        if (!isDeviceUnlocked()) {
            updateTileUi(active = false, subtitleText = "Unlock phone")
            return
        }
        refreshTile()
        val prefs = Prefs(this)
        val active = ClipSyncService.isRunning && prefs.serviceEnabled && !prefs.deepFreezeActive
        if (active) {
            tileHandler.postDelayed(tileTicker, 2000L)
        }
    }

    override fun onStopListening() {
        isListening = false
        tileHandler.removeCallbacks(tileTicker)
        tileTickStep = 0
        if (isDeviceUnlocked()) {
            refreshTile()
        }
        super.onStopListening()
    }

    override fun onDestroy() {
        isListening = false
        tileHandler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    override fun onClick() {
        super.onClick()
        unlockAndRun {
            showHubDialog()
        }
    }

    private fun buildConnSnapshot(prefs: Prefs): ConnSnapshot {
        val myId = prefs.deviceId
        val lanIds = ClipSyncService.lanDevices
            .map { it.deviceId }
            .filter { it != myId }
            .toSet()
        val merged = linkedMapOf<String, OnlineDevice>()
        for (d in ClipSyncService.onlineDevices) {
            if (d.deviceId != myId) merged[d.deviceId] = d
        }
        for (d in ClipSyncService.lanDevices) {
            if (d.deviceId != myId) merged.putIfAbsent(d.deviceId, d)
        }
        val peers = merged.values.toList()
        val hasLan = lanIds.isNotEmpty()
        val hasCloudOnlyPeer = peers.any { it.deviceId !in lanIds }
        val hasCloud = ClipSyncService.isConnected

        val netLabel = when {
            hasLan && hasCloudOnlyPeer -> "LAN + Cloud"
            hasLan -> "LAN Direct (Wi-Fi)"
            hasCloud -> "Cloud Sync (Internet)"
            else -> "Connecting..."
        }
        val netBadge = when {
            hasLan && hasCloudOnlyPeer -> "LAN + CLOUD"
            hasLan -> "LIVE • LAN"
            hasCloud -> "LIVE • CLOUD"
            else -> "ON"
        }
        val peerCountLabel = when (peers.size) {
            0 -> "0 devices connected"
            1 -> "1 device: ${peers[0].name}"
            else -> "${peers.size} devices connected"
        }
        return ConnSnapshot(peers, lanIds, netLabel, netBadge, peerCountLabel)
    }

    private fun showHubDialog() {
        val themedCtx = ContextThemeWrapper(this, R.style.Theme_ClipSYNC)
        val prefs = Prefs(this)
        val dp = { v: Int -> (v * resources.displayMetrics.density).toInt() }
        val displayFont = try { ResourcesCompat.getFont(themedCtx, R.font.font_display) } catch (_: Exception) { Typeface.DEFAULT_BOLD }
        val bodyFont = try { ResourcesCompat.getFont(themedCtx, R.font.font_body) } catch (_: Exception) { Typeface.DEFAULT }

        val dialog = Dialog(themedCtx)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val isActive = ClipSyncService.isRunning && prefs.serviceEnabled && !prefs.deepFreezeActive
        val snap = buildConnSnapshot(prefs)

        val root = LinearLayout(themedCtx).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#080B12"))
                setStroke(dp(1), Color.parseColor("#3822D3EE"))
                cornerRadius = dp(24).toFloat()
            }
            setPadding(dp(20), dp(18), dp(20), dp(18))
            minimumWidth = dp(310)
        }

        // Header Row: clipSYNC Hub + Status Pill
        val header = LinearLayout(themedCtx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(12))
        }
        val titleTv = TextView(themedCtx).apply {
            text = "clipSYNC Hub"
            typeface = displayFont
            setTextColor(Color.parseColor("#F8FAFC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                .apply { marginEnd = dp(8) }
        }
        val statusPill = TextView(themedCtx).apply {
            text = when {
                isActive -> snap.netBadge
                prefs.deepFreezeActive -> "FROZEN"
                else -> "OFF"
            }
            typeface = displayFont
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            setTextColor(
                when {
                    isActive && (snap.lanIds.isNotEmpty() || ClipSyncService.isConnected) -> Color.parseColor("#34D399")
                    isActive -> Color.parseColor("#22D3EE")
                    else -> Color.parseColor("#94A3B8")
                }
            )
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#111927"))
                setStroke(dp(1), Color.parseColor("#263449"))
                cornerRadius = dp(999).toFloat()
            }
            setPadding(dp(10), dp(4), dp(10), dp(4))
        }
        header.addView(titleTv)
        header.addView(statusPill)
        root.addView(header)

        // Live Connection Info Card (Devices + Network Route)
        var devicesTv: TextView? = null
        var netTv: TextView? = null
        fun applyLiveConnUi(curSnap: ConnSnapshot) {
            val activeNow = ClipSyncService.isRunning && prefs.serviceEnabled && !prefs.deepFreezeActive
            statusPill.text = when {
                activeNow -> curSnap.netBadge
                prefs.deepFreezeActive -> "FROZEN"
                else -> "OFF"
            }
            statusPill.setTextColor(
                when {
                    activeNow && (curSnap.lanIds.isNotEmpty() || ClipSyncService.isConnected) -> Color.parseColor("#34D399")
                    activeNow -> Color.parseColor("#22D3EE")
                    else -> Color.parseColor("#94A3B8")
                }
            )
            devicesTv?.text = if (curSnap.peers.isNotEmpty()) {
                "Connected: " + curSnap.peers.joinToString(", ") { d ->
                    val tag = if (d.deviceId in curSnap.lanIds) "LAN" else "Cloud"
                    "${d.name} ($tag)"
                }
            } else {
                "Connected: Waiting for other devices..."
            }
            netTv?.text = "Network: ${curSnap.netLabel}"
            netTv?.setTextColor(if (curSnap.lanIds.isNotEmpty()) Color.parseColor("#34D399") else Color.parseColor("#38BDF8"))
        }
        if (isActive) {
            val infoCard = LinearLayout(themedCtx).apply {
                orientation = LinearLayout.VERTICAL
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#0D1524"))
                    setStroke(dp(1), Color.parseColor("#25364E"))
                    cornerRadius = dp(14).toFloat()
                }
                setPadding(dp(12), dp(9), dp(12), dp(9))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(10) }
            }
            devicesTv = TextView(themedCtx).apply {
                typeface = bodyFont
                setTextColor(Color.parseColor("#E2E8F0"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            }
            netTv = TextView(themedCtx).apply {
                typeface = Typeface.MONOSPACE
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setPadding(0, dp(3), 0, 0)
            }
            infoCard.addView(devicesTv)
            infoCard.addView(netTv)
            applyLiveConnUi(snap)
            root.addView(infoCard)
        }

        // Helper for sleek switch row cards
        fun makeSwitchRow(
            label: String,
            subtitle: String,
            checked: Boolean,
            onToggle: (Boolean) -> Unit
        ): LinearLayout {
            val row = LinearLayout(themedCtx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#0F1522"))
                    setStroke(dp(1), Color.parseColor("#1E293B"))
                    cornerRadius = dp(16).toFloat()
                }
                setPadding(dp(14), dp(10), dp(12), dp(10))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(10) }
            }
            val textCol = LinearLayout(themedCtx).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            textCol.addView(TextView(themedCtx).apply {
                text = label
                typeface = displayFont
                setTextColor(Color.parseColor("#F8FAFC"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            })
            textCol.addView(TextView(themedCtx).apply {
                text = subtitle
                typeface = bodyFont
                setTextColor(Color.parseColor("#94A3B8"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            })
            val sw = MaterialSwitch(themedCtx).apply {
                isChecked = checked
                setOnCheckedChangeListener { _, isChecked -> onToggle(isChecked) }
            }
            row.addView(textCol)
            row.addView(sw)
            return row
        }

        // 1. Master On / Off (Deep Freeze)
        root.addView(
            makeSwitchRow(
                label = "Master Power",
                subtitle = if (isActive) "Running • Tap OFF to freeze" else "Frozen • Tap ON to resume",
                checked = isActive
            ) { turnOn ->
                if (turnOn) {
                    if (!prefs.isConfigured()) {
                        Toast.makeText(this, "Open clipSYNC & set Supabase URL/Key first", Toast.LENGTH_SHORT).show()
                        dialog.dismiss()
                        return@makeSwitchRow
                    }
                    prefs.setServicePowerState(enabled = true, frozen = false)
                    updateTileUi(active = true, subtitleText = "Starting...")
                    try {
                        ClipSyncService.start(this)
                    } catch (_: Exception) {
                    }
                    val appCtx = applicationContext
                    val pkg = packageName
                    Thread {
                        try {
                            RootHelper.setNotificationListenerEnabled(pkg, true)
                            ClipNotificationListener.rebindIfPossible(appCtx)
                        } catch (_: Exception) {
                        }
                    }.start()
                    Toast.makeText(this, "clipSYNC resumed", Toast.LENGTH_SHORT).show()
                    dialog.dismiss()
                } else {
                    dialog.dismiss()
                    performDeepFreeze(prefs)
                }
            }
        )

        // 2. Receive-Only Mode Toggle
        root.addView(
            makeSwitchRow(
                label = "Receive-Only Mode",
                subtitle = "Receive clips only, don't auto-send",
                checked = prefs.receiveOnly
            ) { checked ->
                prefs.receiveOnly = checked
                ClipSyncService.refreshNotification(this)
                sendBroadcast(Intent(ClipSyncService.ACTION_STATE_CHANGED).setPackage(packageName))
                refreshTile()
                Toast.makeText(
                    this,
                    if (checked) "Receive-Only ON" else "Receive-Only OFF (2-way sync)",
                    Toast.LENGTH_SHORT
                ).show()
            }
        )

        // Action Buttons Row: Send Clipboard + Clear Recent
        val btnRow = LinearLayout(themedCtx).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(2) }
        }

        fun makeActionBtn(label: String, primary: Boolean, onClick: () -> Unit): TextView {
            return TextView(themedCtx).apply {
                text = label
                typeface = displayFont
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTextColor(if (primary) Color.parseColor("#001B24") else Color.parseColor("#E2E8F0"))
                background = GradientDrawable().apply {
                    setColor(if (primary) Color.parseColor("#22D3EE") else Color.parseColor("#131C2B"))
                    if (!primary) setStroke(dp(1), Color.parseColor("#283548"))
                    cornerRadius = dp(14).toFloat()
                }
                setPadding(dp(10), dp(12), dp(10), dp(12))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (primary) marginEnd = dp(6) else marginStart = dp(6)
                }
                setOnClickListener { onClick() }
            }
        }

        // 3. Send Clipboard Now
        btnRow.addView(makeActionBtn("Send Clip", primary = true) {
            dialog.dismiss()
            val intent = Intent(this, ClipGrabActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            launchActivityAndCollapse(intent, 101)
        })

        // 4. Clear Recent Clips (keeps Pinned Snippets safe)
        btnRow.addView(makeActionBtn("Clear Recent", primary = false) {
            prefs.clearHistory()
            sendBroadcast(Intent(ClipSyncService.ACTION_STATE_CHANGED).setPackage(packageName))
            Toast.makeText(this, "Recent clips cleared (pins kept)", Toast.LENGTH_SHORT).show()
            dialog.dismiss()
        })
        root.addView(btnRow)

        // 4b. Clear Gboard Clipboard (keeps Gboard Pinned Clips 100% safe, root)
        val clearGboardBtn = TextView(themedCtx).apply {
            text = "Clear Gboard (Keep Pins)"
            typeface = displayFont
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(Color.parseColor("#7DD3FC"))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#0F1826"))
                setStroke(dp(1), Color.parseColor("#2A415C"))
                cornerRadius = dp(14).toFloat()
            }
            setPadding(dp(10), dp(11), dp(10), dp(11))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
            setOnClickListener {
                dialog.dismiss()
                val appCtx = applicationContext
                Thread {
                    val res = RootHelper.clearGboardClipboardKeepPinned(appCtx)
                    Handler(Looper.getMainLooper()).post {
                        if (res.ok) {
                            try {
                                val cm = appCtx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.clearPrimaryClip()
                            } catch (_: Exception) {
                            }
                        }
                        Toast.makeText(appCtx, res.message, Toast.LENGTH_SHORT).show()
                    }
                }.start()
            }
        }
        root.addView(clearGboardBtn)

        // 5. Quick-Copy Last 3 Text Clips / Pinned Snippets
        val quickItems = linkedMapOf<String, Boolean>() // text -> isPin
        for (p in prefs.getPinned().take(2)) {
            if (p.isNotBlank()) quickItems[p] = true
        }
        for (h in prefs.getHistory()) {
            if (quickItems.size >= 3) break
            if (h.type != ClipEnvelope.TYPE_IMAGE && h.text.isNotBlank()) {
                quickItems.putIfAbsent(h.text, false)
            }
        }
        if (quickItems.isNotEmpty()) {
            root.addView(TextView(themedCtx).apply {
                text = "QUICK COPY"
                typeface = Typeface.MONOSPACE
                setTextColor(Color.parseColor("#22D3EE"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                setPadding(dp(2), dp(12), dp(2), dp(6))
            })
            for ((clipText, isPin) in quickItems.entries.take(3)) {
                val clipRow = LinearLayout(themedCtx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#0F1522"))
                        setStroke(dp(1), Color.parseColor("#1E293B"))
                        cornerRadius = dp(12).toFloat()
                    }
                    setPadding(dp(12), dp(9), dp(10), dp(9))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(6) }
                    setOnClickListener {
                        try {
                            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            ClipSyncService.markLocallyApplied(clipText)
                            cm.setPrimaryClip(ClipData.newPlainText("clipSYNC", clipText))
                            Toast.makeText(this@ClipPowerTileService, "Copied to clipboard", Toast.LENGTH_SHORT).show()
                        } catch (_: Exception) {
                        }
                        dialog.dismiss()
                    }
                }
                clipRow.addView(TextView(themedCtx).apply {
                    text = clipText.replace("\n", " ").take(64)
                    typeface = bodyFont
                    setTextColor(Color.parseColor("#E2E8F0"))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                        .apply { marginEnd = dp(8) }
                })
                clipRow.addView(TextView(themedCtx).apply {
                    text = if (isPin) "PIN" else "COPY"
                    typeface = Typeface.MONOSPACE
                    setTextColor(if (isPin) Color.parseColor("#34D399") else Color.parseColor("#7DD3FC"))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                })
                root.addView(clipRow)
            }
        }

        // Subtle Footer: Open Full App
        val openAppTv = TextView(themedCtx).apply {
            text = "Open clipSYNC App"
            typeface = bodyFont
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#7DD3FC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setPadding(dp(8), dp(14), dp(8), dp(2))
            setOnClickListener {
                dialog.dismiss()
                val launch = Intent(this@ClipPowerTileService, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                }
                launchActivityAndCollapse(launch, 102)
            }
        }
        root.addView(openAppTv)

        val scroll = ScrollView(themedCtx).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = ScrollView.OVER_SCROLL_IF_CONTENT_SCROLLS
            addView(root)
        }
        dialog.setContentView(scroll)
        val hubRefresher = object : Runnable {
            override fun run() {
                if (!dialog.isShowing) return
                applyLiveConnUi(buildConnSnapshot(prefs))
                tileHandler.postDelayed(this, 1500L)
            }
        }
        dialog.setOnDismissListener {
            tileHandler.removeCallbacks(hubRefresher)
        }
        try {
            showDialog(dialog)
            if (isActive) {
                try {
                    ClipSyncService.refreshNotification(this)
                } catch (_: Exception) {
                }
                tileHandler.postDelayed(hubRefresher, 1000L)
            }
        } catch (_: Exception) {
            tileHandler.removeCallbacks(hubRefresher)
        }
    }

    private fun performDeepFreeze(prefs: Prefs) {
        tileHandler.removeCallbacks(tileTicker)
        prefs.setServicePowerState(enabled = false, frozen = true)
        ClipSyncService.cancelKeepalive(this)
        updateTileUi(active = false, subtitleText = "Frozen")
        try {
            stopService(Intent(this, ClipSyncService::class.java))
        } catch (_: Exception) {
        }
        val pkg = packageName
        Thread {
            try {
                ClipAccessibilityService.disableIfRunning()
                ClipNotificationListener.unbindIfConnected()
                RootHelper.setNotificationListenerEnabled(pkg, false)
                RootHelper.disableSelfAccessibility(pkg)
                RootHelper.killOrphanWatchers()
                Thread.sleep(350L)
            } catch (_: Exception) {
            } finally {
                Process.killProcess(Process.myPid())
            }
        }.start()
    }

    private fun launchActivityAndCollapse(intent: Intent, reqCode: Int) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pi = PendingIntent.getActivity(
                this,
                reqCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            startActivityAndCollapse(pi)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    private fun refreshTile() {
        if (!isDeviceUnlocked()) {
            updateTileUi(active = false, subtitleText = "Unlock phone")
            return
        }
        val prefs = Prefs(this)
        val active = ClipSyncService.isRunning && prefs.serviceEnabled && !prefs.deepFreezeActive
        val sub = if (active) {
            val snap = buildConnSnapshot(prefs)
            when (tileTickStep % 3) {
                0 -> when {
                    prefs.receiveOnly -> "Receive-Only"
                    ClipSyncService.isConnected || snap.lanIds.isNotEmpty() -> "Live Hub"
                    else -> "Connecting..."
                }
                1 -> snap.peerCountLabel
                else -> snap.netLabel
            }
        } else if (prefs.deepFreezeActive) {
            "Frozen"
        } else {
            "Off"
        }
        updateTileUi(active, sub)
    }

    private fun updateTileUi(active: Boolean, subtitleText: String) {
        val tile = qsTile ?: return
        tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = "clipSYNC"
        tile.subtitle = subtitleText
        tile.updateTile()
    }
}
