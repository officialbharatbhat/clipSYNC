package com.clip.sync

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.view.accessibility.AccessibilityManager
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import androidx.appcompat.app.AlertDialog
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.textfield.TextInputEditText
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var prefs: Prefs
    private lateinit var tvStatus: TextView
    private lateinit var tvRoleSummary: TextView
    private lateinit var tvPillState: TextView
    private lateinit var tvTargetHint: TextView
    private lateinit var tvPermStatus: TextView
    private lateinit var viewStatusDot: View
    private lateinit var swService: MaterialSwitch
    private lateinit var swAutoCapture: MaterialSwitch
    private lateinit var swPopup: MaterialSwitch
    private lateinit var btnGhostToggle: MaterialButton
    private lateinit var btnBatteryExempt: MaterialButton
    private lateinit var etDeviceName: TextInputEditText
    private lateinit var etScratchpad: TextInputEditText
    private lateinit var etUrl: TextInputEditText
    private lateinit var etApiKey: TextInputEditText
    private lateinit var etRoomId: TextInputEditText
    private lateinit var etSecret: TextInputEditText
    private lateinit var sectionPinned: LinearLayout
    private lateinit var llPinned: LinearLayout
    private lateinit var llHistory: LinearLayout
    private lateinit var llOnlineDevices: LinearLayout
    private var suppressSwitch = false
    private var searchQuery = ""

    private val notifPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    private val stateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            refreshUiState()
        }
    }

    @SuppressLint("BatteryLife")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.activity_main)
        prefs = Prefs(this)

        val topBar = findViewById<LinearLayout>(R.id.topBar)
        val bottomNav = findViewById<BottomNavigationView>(R.id.bottomNav)
        val topBase = topBar.paddingTop
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.rootLayout)) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            topBar.setPadding(topBar.paddingLeft, topBase + bars.top, topBar.paddingRight, topBar.paddingBottom)
            bottomNav.setPadding(0, 0, 0, bars.bottom)
            insets
        }

        val tabSync = findViewById<View>(R.id.tabSync)
        val tabDevices = findViewById<View>(R.id.tabDevices)
        val tabSettings = findViewById<View>(R.id.tabSettings)

        bottomNav.setOnItemSelectedListener { item ->
            tabSync.visibility = if (item.itemId == R.id.nav_sync) View.VISIBLE else View.GONE
            tabDevices.visibility = if (item.itemId == R.id.nav_devices) View.VISIBLE else View.GONE
            tabSettings.visibility = if (item.itemId == R.id.nav_settings) View.VISIBLE else View.GONE
            true
        }

        findViewById<TextView>(R.id.tvVersionBadge).text = "v${BuildConfig.VERSION_NAME}"
        tvStatus = findViewById(R.id.tvStatus)
        tvRoleSummary = findViewById(R.id.tvRoleSummary)
        tvPillState = findViewById(R.id.tvPillState)
        tvTargetHint = findViewById(R.id.tvTargetHint)
        tvPermStatus = findViewById(R.id.tvPermStatus)
        viewStatusDot = findViewById(R.id.viewStatusDot)
        swService = findViewById(R.id.swService)
        swAutoCapture = findViewById(R.id.swAutoCapture)
        swPopup = findViewById(R.id.swPopup)
        btnGhostToggle = findViewById(R.id.btnGhostToggle)
        btnBatteryExempt = findViewById(R.id.btnBatteryExempt)
        etDeviceName = findViewById(R.id.etDeviceName)
        etScratchpad = findViewById(R.id.etScratchpad)
        etUrl = findViewById(R.id.etUrl)
        etApiKey = findViewById(R.id.etApiKey)
        etRoomId = findViewById(R.id.etRoomId)
        etSecret = findViewById(R.id.etSecret)
        sectionPinned = findViewById(R.id.sectionPinned)
        llPinned = findViewById(R.id.llPinned)
        llHistory = findViewById(R.id.llHistory)
        llOnlineDevices = findViewById(R.id.llOnlineDevices)

        val tgRole = findViewById<MaterialButtonToggleGroup>(R.id.tgRole)
        val tgMode = findViewById<MaterialButtonToggleGroup>(R.id.tgMode)
        val swAutoBoot = findViewById<MaterialSwitch>(R.id.swAutoBoot)
        val swAutoCopy = findViewById<MaterialSwitch>(R.id.swAutoCopy)
        val swNotif = findViewById<MaterialSwitch>(R.id.swNotif)
        val swCleanUrls = findViewById<MaterialSwitch>(R.id.swCleanUrls)
        val swSkipSensitive = findViewById<MaterialSwitch>(R.id.swSkipSensitive)
        val swAutoClean = findViewById<MaterialSwitch>(R.id.swAutoClean)
        val swAutoSaveImg = findViewById<MaterialSwitch>(R.id.swAutoSaveImg)
        val swAutoSyncShot = findViewById<MaterialSwitch>(R.id.swAutoSyncShot)
        val swLanTurbo = findViewById<MaterialSwitch>(R.id.swLanTurbo)
        val swAutoForwardOtp = findViewById<MaterialSwitch>(R.id.swAutoForwardOtp)
        val swAutoTypeOtp = findViewById<MaterialSwitch>(R.id.swAutoTypeOtp)
        val swAutoGhostOtp = findViewById<MaterialSwitch>(R.id.swAutoGhostOtp)
        val swAutoHandoff = findViewById<MaterialSwitch>(R.id.swAutoHandoff)
        val etSearch = findViewById<TextInputEditText>(R.id.etSearch)
        etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                searchQuery = s?.toString()?.trim().orEmpty()
                renderLists()
            }
        })

        etDeviceName.setText(prefs.deviceName)
        etScratchpad.setText(prefs.scratchpadText)
        etUrl.setText(prefs.supabaseUrl)
        etApiKey.setText(prefs.supabaseKey)
        etRoomId.setText(prefs.roomId)
        etSecret.setText(prefs.secretKey)

        tgRole.check(
            if (prefs.deviceRole == Prefs.ROLE_PRIMARY) R.id.btnRolePrimary else R.id.btnRoleSecondary
        )
        tgMode.check(
            if (prefs.syncMode == Prefs.MODE_HUB) R.id.btnModeHub else R.id.btnModeAll
        )

        swAutoBoot.isChecked = prefs.autoStartOnBoot
        swAutoCopy.isChecked = prefs.autoCopy
        swNotif.isChecked = prefs.showNotification
        swPopup.isChecked = prefs.showPopup && Settings.canDrawOverlays(this)
        val a11yOn = isAccessibilityEnabled()
        val logsOn = hasReadLogsPermission() || ClipSyncService.isRootWatcherActive
        val overlayOn = Settings.canDrawOverlays(this)
        swAutoCapture.isChecked = prefs.autoCapture && (a11yOn || logsOn)
        tvPermStatus.text = "Overlay: ${if (overlayOn) "OK" else "OFF"} • Logs/Root: ${if (logsOn) "OK" else "OFF"} • Accessibility: ${if (a11yOn) "ON" else "OFF"}"
        swCleanUrls.isChecked = prefs.cleanUrls
        swSkipSensitive.isChecked = prefs.skipSensitive
        swAutoClean.isChecked = prefs.autoCleanCloud
        swAutoSaveImg.isChecked = prefs.autoSaveImages
        swAutoSyncShot.isChecked = prefs.autoSyncScreenshots
        swLanTurbo.isChecked = prefs.lanTurbo
        swAutoForwardOtp.isChecked = prefs.autoForwardOtp
        swAutoTypeOtp.isChecked = prefs.autoTypeOtp
        swAutoGhostOtp.isChecked = prefs.autoGhostOtp
        swAutoHandoff.isChecked = prefs.autoHandoffLinks

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        if (prefs.isConfigured() && prefs.serviceEnabled && !ClipSyncService.isRunning) {
            ClipSyncService.start(this)
        }

        swService.setOnCheckedChangeListener { _, checked ->
            if (suppressSwitch) return@setOnCheckedChangeListener
            if (checked) {
                saveInputs()
                if (!prefs.isConfigured()) {
                    Toast.makeText(this, "Configure API Key in Devices tab first", Toast.LENGTH_SHORT).show()
                    bottomNav.selectedItemId = R.id.nav_devices
                    suppressSwitch = true
                    swService.isChecked = false
                    suppressSwitch = false
                    return@setOnCheckedChangeListener
                }
                ClipSyncService.start(this)
            } else {
                ClipSyncService.stop(this)
            }
        }

        findViewById<MaterialButton>(R.id.btnSendNow).setOnClickListener {
            saveInputs()
            if (!prefs.isConfigured()) {
                Toast.makeText(this, "Configure API Key in Devices tab first", Toast.LENGTH_SHORT).show()
                bottomNav.selectedItemId = R.id.nav_devices
                return@setOnClickListener
            }
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clip = cm.primaryClip
            val text = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()?.trim()
            if (text.isNullOrEmpty()) {
                Toast.makeText(this, "Clipboard is empty", Toast.LENGTH_SHORT).show()
            } else {
                ClipSyncService.sendText(this, text)
                val label = if (prefs.ghostMode) "Sent Ghost Clip (30s)!" else "Synced clipboard!"
                Toast.makeText(this, label, Toast.LENGTH_SHORT).show()
            }
        }

        btnGhostToggle.setOnClickListener {
            prefs.ghostMode = !prefs.ghostMode
            refreshUiState()
            Toast.makeText(
                this,
                if (prefs.ghostMode) "Ghost Mode ON (30s auto-wipe)" else "Ghost Mode OFF",
                Toast.LENGTH_SHORT
            ).show()
        }

        findViewById<MaterialButton>(R.id.btnHandoff).setOnClickListener {
            saveInputs()
            if (!prefs.isConfigured()) {
                bottomNav.selectedItemId = R.id.nav_devices
                return@setOnClickListener
            }
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val text = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()?.trim().orEmpty()
            val url = ClipSmartParser.extractUrl(text)
            if (url == null) {
                Toast.makeText(this, "Copy a link first for Handoff", Toast.LENGTH_SHORT).show()
            } else {
                ClipSyncService.sendHandoff(this, url)
                Toast.makeText(this, "Link handed off!", Toast.LENGTH_SHORT).show()
            }
        }

        findViewById<MaterialButton>(R.id.btnSaveDeviceName).setOnClickListener {
            val newName = etDeviceName.text?.toString()?.trim().orEmpty()
            if (newName.isEmpty()) {
                Toast.makeText(this, "Enter a device name", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            prefs.deviceName = newName
            ClipSyncService.refreshNotification(this)
            refreshUiState()
            Toast.makeText(this, "Device name saved: $newName", Toast.LENGTH_SHORT).show()
        }

        tgRole.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (isChecked) {
                prefs.deviceRole = if (checkedId == R.id.btnRolePrimary) Prefs.ROLE_PRIMARY else Prefs.ROLE_SECONDARY
                ClipSyncService.refreshNotification(this)
                refreshUiState()
            }
        }

        tgMode.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (isChecked) {
                prefs.syncMode = if (checkedId == R.id.btnModeHub) Prefs.MODE_HUB else Prefs.MODE_ALL
                refreshUiState()
            }
        }

        swAutoBoot.setOnCheckedChangeListener { _, v -> prefs.autoStartOnBoot = v }
        swAutoCopy.setOnCheckedChangeListener { _, v -> prefs.autoCopy = v }
        swNotif.setOnCheckedChangeListener { _, v -> prefs.showNotification = v }
        swCleanUrls.setOnCheckedChangeListener { _, v -> prefs.cleanUrls = v }
        swSkipSensitive.setOnCheckedChangeListener { _, v -> prefs.skipSensitive = v }
        swAutoClean.setOnCheckedChangeListener { _, v -> prefs.autoCleanCloud = v }
        swAutoSaveImg.setOnCheckedChangeListener { _, v -> prefs.autoSaveImages = v }
        swAutoSyncShot.setOnCheckedChangeListener { _, v ->
            prefs.autoSyncScreenshots = v
            if (v && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_IMAGES) != PackageManager.PERMISSION_GRANTED
            ) {
                notifPermLauncher.launch(Manifest.permission.READ_MEDIA_IMAGES)
            }
            ClipSyncService.refreshNotification(this)
        }
        swLanTurbo.setOnCheckedChangeListener { _, v ->
            prefs.lanTurbo = v
            ClipSyncService.refreshNotification(this)
        }
        findViewById<MaterialButton>(R.id.btnSyncNote).setOnClickListener {
            val note = etScratchpad.text?.toString().orEmpty()
            prefs.scratchpadText = note
            if (!prefs.isConfigured()) {
                Toast.makeText(this, "Configure Room first", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            ClipSyncService.sendNote(this, note)
            Toast.makeText(this, "Live Scratchpad synced!", Toast.LENGTH_SHORT).show()
        }

        swAutoForwardOtp.setOnCheckedChangeListener { _, v ->
            prefs.autoForwardOtp = v
            if (v && !ClipNotificationListener.isListenerConnected) {
                try {
                    startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                    Toast.makeText(this, "Enable 'clipSYNC Zero-Touch OTP' or tap Root Setup", Toast.LENGTH_LONG).show()
                } catch (_: Exception) {
                }
            }
        }
        swAutoTypeOtp.setOnCheckedChangeListener { _, v -> prefs.autoTypeOtp = v }
        swAutoGhostOtp.setOnCheckedChangeListener { _, v -> prefs.autoGhostOtp = v }
        swAutoHandoff.setOnCheckedChangeListener { _, v -> prefs.autoHandoffLinks = v }

        findViewById<MaterialButton>(R.id.btnNotifChannels).setOnClickListener {
            val i = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            }
            startActivity(i)
        }

        findViewById<MaterialButton>(R.id.btnBlockedApps).setOnClickListener {
            val input = EditText(this).apply {
                setText(prefs.blockedApps)
                hint = "keepass,bitwarden,phonepe,gpay"
                setSingleLine(false)
                setPadding(48, 32, 48, 24)
            }
            AlertDialog.Builder(this)
                .setTitle("Auto-Capture Blocked Apps")
                .setMessage("Comma-separated app/package keywords to skip during hands-free capture:")
                .setView(input)
                .setPositiveButton("Save") { _, _ ->
                    prefs.blockedApps = input.text?.toString().orEmpty()
                    Toast.makeText(this, "Blocked apps updated", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }

        findViewById<MaterialButton>(R.id.btnPanicWipe).setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("Panic Wipe")
                .setMessage("Clear all local history, pinned snippets, clipboard, and delete all clips in this cloud room?")
                .setPositiveButton("Wipe Now") { _, _ ->
                    ClipSyncService.panicWipe(this)
                }
                .setNegativeButton("Cancel", null)
                .show()
        }

        btnBatteryExempt.setOnClickListener {
            if (!isBatteryUnrestricted()) {
                try {
                    startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                        data = Uri.parse("package:$packageName")
                    })
                } catch (_: Exception) {
                    startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                }
            } else {
                Toast.makeText(this, "Already Unrestricted", Toast.LENGTH_SHORT).show()
            }
        }

        swPopup.setOnCheckedChangeListener { _, checked ->
            if (suppressSwitch) return@setOnCheckedChangeListener
            if (checked && !Settings.canDrawOverlays(this)) {
                prefs.showPopup = false
                suppressSwitch = true
                swPopup.isChecked = false
                suppressSwitch = false
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                Toast.makeText(this, "Grant overlay permission", Toast.LENGTH_LONG).show()
            } else {
                prefs.showPopup = checked
            }
        }

        swAutoCapture.setOnCheckedChangeListener { _, checked ->
            if (suppressSwitch) return@setOnCheckedChangeListener
            prefs.autoCapture = checked
            ClipSyncService.refreshNotification(this)
            if (checked && !isAccessibilityEnabled() && !hasReadLogsPermission()) {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                Toast.makeText(this, "Enable 'clipSYNC Auto-Capture' or tap Root One-Tap Setup", Toast.LENGTH_LONG).show()
            }
            refreshUiState()
        }

        findViewById<MaterialButton>(R.id.btnRootGrant).setOnClickListener {
            Toast.makeText(this, "Running Root One-Tap Setup...", Toast.LENGTH_SHORT).show()
            Thread {
                val res = RootHelper.runOneTapSetup(packageName)
                if (res.hasRoot) {
                    try {
                        Thread.sleep(350L)
                    } catch (_: InterruptedException) {
                    }
                }
                runOnUiThread {
                    if (res.hasRoot) {
                        prefs.showPopup = Settings.canDrawOverlays(this)
                        prefs.autoCapture = true
                        ClipSyncService.refreshNotification(this)
                        refreshUiState()
                        Toast.makeText(
                            this,
                            "Root Setup Done! Auto-Copy + Overlay + Battery active.",
                            Toast.LENGTH_LONG
                        ).show()
                    } else {
                        AlertDialog.Builder(this)
                            .setTitle("Root Permission Needed")
                            .setMessage(res.output)
                            .setPositiveButton("Restart App") { _, _ ->
                                val launch = packageManager.getLaunchIntentForPackage(packageName)
                                if (launch != null) {
                                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                                    startActivity(launch)
                                }
                                android.os.Process.killProcess(android.os.Process.myPid())
                            }
                            .setNegativeButton("Close", null)
                            .show()
                    }
                }
            }.start()
        }

        findViewById<MaterialButton>(R.id.btnSave).setOnClickListener {
            saveInputs()
            if (!prefs.isConfigured()) {
                Toast.makeText(this, "Check URL, API Key, Room & Passphrase", Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }
            ClipSyncService.start(this)
            bottomNav.selectedItemId = R.id.nav_sync
            Toast.makeText(this, "Saved & connecting...", Toast.LENGTH_SHORT).show()
        }

        findViewById<MaterialButton>(R.id.btnCopyPair).setOnClickListener {
            saveInputs()
            if (!prefs.isConfigured()) {
                Toast.makeText(this, "Save valid config first", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val code = prefs.exportPairingCode()
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            ClipSyncService.markLocallyApplied(code)
            cm.setPrimaryClip(ClipData.newPlainText("clipSYNC Pair", code))
            Toast.makeText(this, "Pairing code copied!", Toast.LENGTH_SHORT).show()
        }

        findViewById<MaterialButton>(R.id.btnPastePair).setOnClickListener {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val raw = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()
            if (prefs.importPairingCode(raw)) {
                etDeviceName.setText(prefs.deviceName)
        etScratchpad.setText(prefs.scratchpadText)
        etUrl.setText(prefs.supabaseUrl)
                etApiKey.setText(prefs.supabaseKey)
                etRoomId.setText(prefs.roomId)
                etSecret.setText(prefs.secretKey)
                ClipSyncService.start(this)
                bottomNav.selectedItemId = R.id.nav_sync
                Toast.makeText(this, "Paired & connected!", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "No valid pairing code in clipboard", Toast.LENGTH_SHORT).show()
            }
        }

        findViewById<MaterialButton>(R.id.btnClearHistory).setOnClickListener {
            prefs.clearHistory()
            renderLists()
        }
    }

    private fun isBatteryUnrestricted(): Boolean {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        return pm.isIgnoringBatteryOptimizations(packageName)
    }

    private fun hasReadLogsPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.READ_LOGS
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun isAccessibilityEnabled(): Boolean {
        if (ClipAccessibilityService.isServiceConnected) return true
        try {
            val am = getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
            val list = am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
            if (list.any { it.resolveInfo?.serviceInfo?.packageName == packageName }) {
                return true
            }
        } catch (_: Exception) {
        }
        val enabled = Settings.Secure.getString(
            contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ).orEmpty()
        return enabled.contains("$packageName/$packageName.ClipAccessibilityService") ||
            enabled.contains("$packageName/.ClipAccessibilityService")
    }

    private fun saveInputs() {
        val dn = etDeviceName.text?.toString()?.trim().orEmpty()
        if (dn.isNotEmpty()) prefs.deviceName = dn
        prefs.supabaseUrl = etUrl.text?.toString().orEmpty()
        prefs.supabaseKey = etApiKey.text?.toString().orEmpty()
        prefs.roomId = etRoomId.text?.toString().orEmpty()
        prefs.secretKey = etSecret.text?.toString().orEmpty()
    }

    override fun onStart() {
        super.onStart()
        ContextCompat.registerReceiver(
            this,
            stateReceiver,
            IntentFilter(ClipSyncService.ACTION_STATE_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        refreshUiState()
    }

    override fun onResume() {
        super.onResume()
        refreshUiState()
    }

    override fun onStop() {
        super.onStop()
        try {
            unregisterReceiver(stateReceiver)
        } catch (_: Exception) {
        }
    }

    private fun refreshUiState() {
        tvStatus.text = ClipSyncService.statusText
        val lanIds = ClipSyncService.lanDevices.map { it.deviceId }.toSet()
        val mergedCount = (ClipSyncService.onlineDevices.map { it.deviceId } + lanIds).toSet().size
        val modeLabel = if (prefs.syncMode == Prefs.MODE_HUB) "HUB" else "ALL"
        val targetSuffix = if (prefs.targetDeviceId.isNotBlank()) " • TARGETED" else ""
        val lanTag = when {
            lanIds.isNotEmpty() -> " • LAN Direct (${lanIds.size})"
            prefs.lanTurbo -> " • Cloud/LAN"
            else -> " • Cloud"
        }
        val qTag = if (ClipSyncService.queuedCount > 0) " • ${ClipSyncService.queuedCount} queued" else ""
        tvRoleSummary.text = "${prefs.deviceName} • $modeLabel • $mergedCount online$lanTag$qTag$targetSuffix"

        btnGhostToggle.text = if (prefs.ghostMode) "Ghost: 30s" else "Ghost: OFF"

        val (pillLabel, dotColor) = when {
            ClipSyncService.isConnected -> "Live" to Color.parseColor("#2E7D32")
            ClipSyncService.isRunning -> "Syncing" to Color.parseColor("#EF6C00")
            else -> "Paused" to Color.parseColor("#757575")
        }
        tvPillState.text = pillLabel
        viewStatusDot.backgroundTintList = ColorStateList.valueOf(dotColor)

        btnBatteryExempt.text = if (isBatteryUnrestricted()) {
            "Battery: Unrestricted (OK)"
        } else {
            "Battery: Allow Unrestricted"
        }

        suppressSwitch = true
        swService.isChecked = ClipSyncService.isRunning
        swPopup.isChecked = prefs.showPopup && Settings.canDrawOverlays(this)
        val a11yOn = isAccessibilityEnabled()
        val logsOn = hasReadLogsPermission() || ClipSyncService.isRootWatcherActive
        val overlayOn = Settings.canDrawOverlays(this)
        swAutoCapture.isChecked = prefs.autoCapture && (a11yOn || logsOn)
        tvPermStatus.text = "Overlay: ${if (overlayOn) "OK" else "OFF"} • Logs/Root: ${if (logsOn) "OK" else "OFF"} • Accessibility: ${if (a11yOn) "ON" else "OFF"}"
        suppressSwitch = false

        if (!etScratchpad.hasFocus() && etScratchpad.text?.toString() != prefs.scratchpadText) {
            etScratchpad.setText(prefs.scratchpadText)
        }
        renderOnlineDevices()
        renderLists()
    }

    private fun renderOnlineDevices() {
        llOnlineDevices.removeAllViews()
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val primary = MaterialColors.getColor(this, com.google.android.material.R.attr.colorPrimary, Color.CYAN)
        val onSurface = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface, Color.WHITE)
        val onSurfaceVar = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurfaceVariant, Color.GRAY)
        val surfaceHigh = MaterialColors.getColor(this, com.google.android.material.R.attr.colorSurfaceContainerHigh, Color.DKGRAY)

        val lanIds = ClipSyncService.lanDevices.map { it.deviceId }.toSet()
        val mergedMap = linkedMapOf<String, OnlineDevice>()
        for (d in ClipSyncService.onlineDevices) mergedMap[d.deviceId] = d
        for (d in ClipSyncService.lanDevices) mergedMap.putIfAbsent(d.deviceId, d)
        val devices = mergedMap.values.toList()
        val currentTarget = prefs.targetDeviceId
        tvTargetHint.text = if (currentTarget.isBlank()) {
            "Target: Default routing (tap any device to target only it)"
        } else {
            "Targeted send active (tap 'All / Default' to reset)"
        }

        // "All / Default" reset pill
        val allRow = TextView(this).apply {
            text = if (currentTarget.isBlank()) "✓  All / Default Routing" else "○  All / Default Routing"
            setTextColor(if (currentTarget.isBlank()) primary else onSurface)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                setColor(surfaceHigh)
                cornerRadius = dp(12).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(6) }
            setOnClickListener {
                prefs.targetDeviceId = ""
                refreshUiState()
            }
        }
        llOnlineDevices.addView(allRow)

        if (devices.isEmpty()) {
            val tv = TextView(this).apply {
                text = "Connect to see live online devices"
                setTextColor(onSurfaceVar)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setPadding(dp(4), dp(4), dp(4), dp(4))
            }
            llOnlineDevices.addView(tv)
            return
        }

        val chipBg = MaterialColors.getColor(this, com.google.android.material.R.attr.colorSecondaryContainer, Color.GRAY)
        val onChip = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSecondaryContainer, Color.WHITE)
        for (d in devices) {
            val isMe = d.deviceId == prefs.deviceId
            val isTargeted = d.deviceId == currentTarget
            val prefix = when {
                isMe -> "● (This device) "
                isTargeted -> "✓ [TARGET] "
                else -> "● "
            }
            val batTag = if (d.batteryPct >= 0) " • ${d.batteryPct}%${if (d.isCharging) " ⚡" else ""}" else ""
            val netTag = if (d.deviceId in lanIds) " [Wi-Fi]" else ""

            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(10), dp(12), dp(10))
                background = GradientDrawable().apply {
                    setColor(surfaceHigh)
                    cornerRadius = dp(14).toFloat()
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
            }

            val tv = TextView(this).apply {
                text = "$prefix${d.name} (${d.role})$batTag$netTag"
                setTextColor(if (isTargeted) primary else onSurface)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                if (!isMe) {
                    setOnClickListener {
                        prefs.targetDeviceId = if (isTargeted) "" else d.deviceId
                        refreshUiState()
                    }
                }
            }
            box.addView(tv)

            if (!isMe) {
                val actions = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, dp(8), 0, 0)
                }
                fun makeActionChip(label: String, onClick: () -> Unit): TextView {
                    return TextView(this).apply {
                        text = label
                        setTextColor(onChip)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        setTypeface(null, Typeface.BOLD)
                        background = GradientDrawable().apply {
                            setColor(chipBg)
                            cornerRadius = dp(999).toFloat()
                        }
                        setPadding(dp(12), dp(5), dp(12), dp(5))
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { marginEnd = dp(8) }
                        setOnClickListener { onClick() }
                    }
                }
                actions.addView(makeActionChip("Ring Phone") {
                    ClipSyncService.sendRing(this, d.deviceId)
                    Toast.makeText(this, "Ringing ${d.name}...", Toast.LENGTH_SHORT).show()
                })
                actions.addView(makeActionChip("Snap Screen") {
                    ClipSyncService.requestRemoteSnap(this, d.deviceId)
                    Toast.makeText(this, "Requesting screenshot from ${d.name}...", Toast.LENGTH_SHORT).show()
                })
                box.addView(actions)
            }
            llOnlineDevices.addView(box)
        }
    }

    private fun renderLists() {
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        val cardBg = MaterialColors.getColor(this, com.google.android.material.R.attr.colorSurfaceContainer, Color.DKGRAY)
        val chipBg = MaterialColors.getColor(this, com.google.android.material.R.attr.colorSecondaryContainer, Color.GRAY)
        val onChip = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSecondaryContainer, Color.WHITE)
        val onSurface = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface, Color.WHITE)
        val onSurfaceVar = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurfaceVariant, Color.GRAY)
        val primaryColor = MaterialColors.getColor(this, com.google.android.material.R.attr.colorPrimary, Color.CYAN)

        llPinned.removeAllViews()
        val q = searchQuery.lowercase()
        val pinned = prefs.getPinned().filter { q.isEmpty() || it.lowercase().contains(q) }
        sectionPinned.visibility = if (pinned.isEmpty()) View.GONE else View.VISIBLE
        for (text in pinned) {
            llPinned.addView(
                buildClipCard(
                    meta = "PINNED",
                    actionLabel = "Unpin",
                    body = text,
                    type = ClipEnvelope.TYPE_TEXT,
                    cardBg = cardBg,
                    chipBg = chipBg,
                    onChip = onChip,
                    primaryColor = primaryColor,
                    onSurface = onSurface,
                    dp = ::dp,
                    onAction = {
                        prefs.togglePin(text)
                        renderLists()
                    }
                )
            )
        }

        llHistory.removeAllViews()
        val items = prefs.getHistory().filter { q.isEmpty() || (it.type != ClipEnvelope.TYPE_IMAGE && it.text.lowercase().contains(q)) }
        if (items.isEmpty()) {
            val emptyCard = MaterialCardView(this).apply {
                radius = dp(18).toFloat()
                cardElevation = 0f
                strokeWidth = 0
                setCardBackgroundColor(cardBg)
            }
            val empty = TextView(this).apply {
                text = "No clips yet. Copy any text or share an image to clipSYNC."
                setTextColor(onSurfaceVar)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                setPadding(dp(16), dp(20), dp(16), dp(20))
            }
            emptyCard.addView(empty)
            llHistory.addView(emptyCard)
            return
        }

        val fmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
        for (item in items) {
            val from = item.senderName.ifBlank { item.sourceRole }
            val dir = if (item.outgoing) "SENT" else "FROM $from"
            val time = if (item.timestamp > 0) fmt.format(Date(item.timestamp)) else ""
            val action = when {
                item.type == ClipEnvelope.TYPE_IMAGE -> "Save"
                prefs.isPinned(item.text) -> "Pinned"
                else -> "Pin"
            }
            llHistory.addView(
                buildClipCard(
                    meta = "$dir • $time",
                    actionLabel = action,
                    body = item.text,
                    type = item.type,
                    cardBg = cardBg,
                    chipBg = chipBg,
                    onChip = onChip,
                    primaryColor = primaryColor,
                    onSurface = onSurface,
                    dp = ::dp,
                    onAction = {
                        if (item.type == ClipEnvelope.TYPE_IMAGE) {
                            val ok = ClipImageHelper.saveBase64ToGallery(this, item.text)
                            Toast.makeText(this, if (ok) "Saved to Pictures/clipSYNC" else "Save failed", Toast.LENGTH_SHORT).show()
                        } else {
                            val nowPinned = prefs.togglePin(item.text)
                            Toast.makeText(this, if (nowPinned) "Pinned snippet" else "Unpinned", Toast.LENGTH_SHORT).show()
                            renderLists()
                        }
                    }
                )
            )
        }
    }

    private fun buildClipCard(
        meta: String,
        actionLabel: String,
        body: String,
        type: String,
        cardBg: Int,
        chipBg: Int,
        onChip: Int,
        primaryColor: Int,
        onSurface: Int,
        dp: (Int) -> Int,
        onAction: () -> Unit
    ): MaterialCardView {
        val isImage = type == ClipEnvelope.TYPE_IMAGE
        val card = MaterialCardView(this).apply {
            radius = dp(18).toFloat()
            cardElevation = 0f
            strokeWidth = 0
            setCardBackgroundColor(cardBg)
            isClickable = true
            isFocusable = true
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
            setOnClickListener {
                if (isImage) {
                    val ok = ClipImageHelper.saveBase64ToGallery(this@MainActivity, body)
                    Toast.makeText(this@MainActivity, if (ok) "Saved to Pictures/clipSYNC" else "Save failed", Toast.LENGTH_SHORT).show()
                } else {
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    ClipSyncService.markLocallyApplied(body)
                    cm.setPrimaryClip(ClipData.newPlainText("clipSYNC", body))
                    Toast.makeText(this@MainActivity, "Copied to Gboard / Clipboard", Toast.LENGTH_SHORT).show()
                }
            }
        }

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }

        val metaRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val tvMeta = TextView(this).apply {
            text = meta
            setTextColor(primaryColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.MONOSPACE
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val tvAction = TextView(this).apply {
            text = actionLabel
            setTextColor(primaryColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(10), dp(4), dp(2), dp(4))
            setOnClickListener { onAction() }
        }

        metaRow.addView(tvMeta)
        metaRow.addView(tvAction)
        row.addView(metaRow)

        if (isImage) {
            val bmp = ClipImageHelper.decodeBase64(body)
            if (bmp != null) {
                val iv = ImageView(this).apply {
                    setImageBitmap(bmp)
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        dp(150)
                    ).apply { topMargin = dp(8) }
                }
                row.addView(iv)
            }
        } else {
            val tvBody = TextView(this).apply {
                text = body.replace("\n", " ").take(220)
                setTextColor(onSurface)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(6), 0, 0)
            }
            row.addView(tvBody)

            // Smart Extractor Action Chips (OTP / URL / Email / Phone)
            val smart = ClipSmartParser.analyze(body)
            val chips = mutableListOf<Pair<String, () -> Unit>>()
            smart.otp?.let { otp ->
                chips.add("Copy OTP $otp" to {
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    ClipSyncService.markLocallyApplied(otp)
                    cm.setPrimaryClip(ClipData.newPlainText("clipSYNC OTP", otp))
                    Toast.makeText(this, "OTP $otp copied", Toast.LENGTH_SHORT).show()
                })
            }
            smart.url?.let { url ->
                chips.add("Open Link" to {
                    try {
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                    } catch (_: Exception) {
                    }
                })
            }
            smart.email?.let { em ->
                chips.add("Copy Email" to {
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    ClipSyncService.markLocallyApplied(em)
                    cm.setPrimaryClip(ClipData.newPlainText("Email", em))
                    Toast.makeText(this, "Email copied", Toast.LENGTH_SHORT).show()
                })
            }
            smart.upi?.let { upi ->
                chips.add("Pay UPI" to {
                    try {
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("upi://pay?pa=$upi")))
                    } catch (_: Exception) {
                        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        ClipSyncService.markLocallyApplied(upi)
                        cm.setPrimaryClip(ClipData.newPlainText("UPI", upi))
                        Toast.makeText(this, "UPI $upi copied", Toast.LENGTH_SHORT).show()
                    }
                })
            }
            smart.ip?.let { ip ->
                chips.add("Copy IP" to {
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    ClipSyncService.markLocallyApplied(ip)
                    cm.setPrimaryClip(ClipData.newPlainText("IP", ip))
                    Toast.makeText(this, "IP $ip copied", Toast.LENGTH_SHORT).show()
                })
            }
            smart.phone?.let { ph ->
                chips.add("Copy Phone" to {
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    ClipSyncService.markLocallyApplied(ph)
                    cm.setPrimaryClip(ClipData.newPlainText("Phone", ph))
                    Toast.makeText(this, "Phone copied", Toast.LENGTH_SHORT).show()
                })
            }

            if (chips.isNotEmpty()) {
                val chipRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, dp(8), 0, 0)
                }
                for ((label, handler) in chips.take(2)) {
                    val chip = TextView(this).apply {
                        text = label
                        setTextColor(onChip)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                        setTypeface(null, Typeface.BOLD)
                        background = GradientDrawable().apply {
                            setColor(chipBg)
                            cornerRadius = dp(999).toFloat()
                        }
                        setPadding(dp(12), dp(5), dp(12), dp(5))
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { marginEnd = dp(8) }
                        setOnClickListener { handler() }
                    }
                    chipRow.addView(chip)
                }
                row.addView(chipRow)
            }
        }

        card.addView(row)
        return card
    }
}
