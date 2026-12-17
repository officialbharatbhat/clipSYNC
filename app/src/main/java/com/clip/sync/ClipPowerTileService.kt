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
import android.os.Process
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.text.TextUtils
import android.util.TypedValue
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.Window
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.res.ResourcesCompat
import com.google.android.material.materialswitch.MaterialSwitch

class ClipPowerTileService : TileService() {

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

    override fun onStartListening() {
        super.onStartListening()
        refreshTile()
    }

    override fun onClick() {
        super.onClick()
        unlockAndRun {
            showHubDialog()
        }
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

        val isActive = (ClipSyncService.isRunning || prefs.serviceEnabled) && !prefs.deepFreezeActive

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
            setPadding(0, 0, 0, dp(14))
        }
        val titleTv = TextView(themedCtx).apply {
            text = "clipSYNC Hub"
            typeface = displayFont
            setTextColor(Color.parseColor("#F8FAFC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val statusPill = TextView(themedCtx).apply {
            text = when {
                ClipSyncService.isConnected -> "LIVE"
                isActive -> "ON"
                prefs.deepFreezeActive -> "FROZEN"
                else -> "OFF"
            }
            typeface = displayFont
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            setTextColor(
                when {
                    ClipSyncService.isConnected -> Color.parseColor("#34D399")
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

        // 1. Master On / Off (Deep Freeze 0% CPU)
        root.addView(
            makeSwitchRow(
                label = "Master Power",
                subtitle = if (isActive) "Running • Tap OFF to freeze (0% CPU)" else "Frozen (0% CPU) • Tap ON to resume",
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

        dialog.setContentView(root)
        try {
            showDialog(dialog)
        } catch (_: Exception) {
        }
    }

    private fun performDeepFreeze(prefs: Prefs) {
        prefs.setServicePowerState(enabled = false, frozen = true)
        ClipSyncService.cancelKeepalive(this)
        updateTileUi(active = false, subtitleText = "Frozen (0% CPU)")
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
        val prefs = Prefs(this)
        val active = ClipSyncService.isRunning && prefs.serviceEnabled && !prefs.deepFreezeActive
        val sub = when {
            active && prefs.receiveOnly -> "Receive-Only"
            active && ClipSyncService.isConnected -> "Live Hub"
            active -> "Connecting..."
            prefs.deepFreezeActive -> "Frozen (0% CPU)"
            else -> "Off"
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
