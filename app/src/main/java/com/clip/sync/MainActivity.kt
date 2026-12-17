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
import android.widget.HorizontalScrollView
import android.provider.MediaStore
import android.content.ContentValues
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
    private lateinit var swReceiveOnly: MaterialSwitch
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
    private lateinit var llFilterChips: LinearLayout
    private lateinit var llHistory: LinearLayout
    private lateinit var llOnlineDevices: LinearLayout
    private lateinit var tgRole: MaterialButtonToggleGroup
    private lateinit var tgMode: MaterialButtonToggleGroup
    private lateinit var swAutoBoot: MaterialSwitch
    private lateinit var swAutoCopy: MaterialSwitch
    private lateinit var swNotif: MaterialSwitch
    private lateinit var swCleanUrls: MaterialSwitch
    private lateinit var swSkipSensitive: MaterialSwitch
    private lateinit var swAutoClean: MaterialSwitch
    private lateinit var swAutoSaveImg: MaterialSwitch
    private lateinit var swAutoSyncShot: MaterialSwitch
    private lateinit var swLanTurbo: MaterialSwitch
    private lateinit var swAutoForwardOtp: MaterialSwitch
    private lateinit var swAutoTypeOtp: MaterialSwitch
    private lateinit var swAutoGhostOtp: MaterialSwitch
    private lateinit var swAutoHandoff: MaterialSwitch
    private lateinit var swAutoDeleteSs: MaterialSwitch
    private lateinit var swQuiet: MaterialSwitch
    private lateinit var btnExpiry: MaterialButton
    private lateinit var btnMergeMode: MaterialButton
    private lateinit var cardMergeBar: MaterialCardView
    private lateinit var tvMergeStatus: TextView
    private lateinit var btnMergeSep: MaterialButton
    private var suppressSwitch = false
    private var searchQuery = ""
    private var activeFilter = "ALL"
    private var mergeMode = false
    private var mergeSepIndex = 0
    private val selectedMergeClips = mutableListOf<Pair<String, String>>()

    private val notifPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    private val restoreJsonLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            importBackupJsonFromUri(uri)
        }
    }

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
        llFilterChips = findViewById(R.id.llFilterChips)
        llPinned = findViewById(R.id.llPinned)
        llHistory = findViewById(R.id.llHistory)
        llOnlineDevices = findViewById(R.id.llOnlineDevices)

        tgRole = findViewById(R.id.tgRole)
        tgMode = findViewById(R.id.tgMode)
        swAutoBoot = findViewById(R.id.swAutoBoot)
        swAutoCopy = findViewById(R.id.swAutoCopy)
        swNotif = findViewById(R.id.swNotif)
        swCleanUrls = findViewById(R.id.swCleanUrls)
        swSkipSensitive = findViewById(R.id.swSkipSensitive)
        swAutoClean = findViewById(R.id.swAutoClean)
        swAutoSaveImg = findViewById(R.id.swAutoSaveImg)
        swAutoSyncShot = findViewById(R.id.swAutoSyncShot)
        swLanTurbo = findViewById(R.id.swLanTurbo)
        swAutoForwardOtp = findViewById(R.id.swAutoForwardOtp)
        swAutoTypeOtp = findViewById(R.id.swAutoTypeOtp)
        swAutoGhostOtp = findViewById(R.id.swAutoGhostOtp)
        swAutoHandoff = findViewById(R.id.swAutoHandoff)
        swAutoDeleteSs = findViewById(R.id.swAutoDeleteScreenshots)
        swQuiet = findViewById(R.id.swQuietHours)
        btnExpiry = findViewById(R.id.btnHistoryExpiry)
        btnMergeMode = findViewById(R.id.btnMergeMode)
        cardMergeBar = findViewById(R.id.cardMergeBar)
        tvMergeStatus = findViewById(R.id.tvMergeStatus)
        btnMergeSep = findViewById(R.id.btnMergeSep)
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

        if (prefs.isConfigured() && prefs.serviceEnabled && !prefs.deepFreezeActive && !ClipSyncService.isRunning) {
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
                prefs.setServicePowerState(enabled = true, frozen = false)
                ClipSyncService.start(this)
                val appCtx = applicationContext
                val pkg = packageName
                Thread {
                    RootHelper.setNotificationListenerEnabled(pkg, true)
                    ClipNotificationListener.rebindIfPossible(appCtx)
                }.start()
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
            if (suppressSwitch) return@addOnButtonCheckedListener
            if (isChecked) {
                prefs.deviceRole = if (checkedId == R.id.btnRolePrimary) Prefs.ROLE_PRIMARY else Prefs.ROLE_SECONDARY
                ClipSyncService.refreshNotification(this)
                refreshUiState()
            }
        }

        tgMode.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (suppressSwitch) return@addOnButtonCheckedListener
            if (isChecked) {
                prefs.syncMode = if (checkedId == R.id.btnModeHub) Prefs.MODE_HUB else Prefs.MODE_ALL
                refreshUiState()
            }
        }

        swReceiveOnly = findViewById(R.id.swReceiveOnly)
        swReceiveOnly.isChecked = prefs.receiveOnly
        swReceiveOnly.setOnCheckedChangeListener { _, checked ->
            if (suppressSwitch) return@setOnCheckedChangeListener
            prefs.receiveOnly = checked
            ClipSyncService.refreshNotification(this)
            refreshUiState()
            Toast.makeText(
                this,
                if (checked) "Receive-Only ON (no auto-send from this device)" else "Receive-Only OFF (2-way sync)",
                Toast.LENGTH_SHORT
            ).show()
        }

        swAutoBoot.setOnCheckedChangeListener { _, v -> if (!suppressSwitch) prefs.autoStartOnBoot = v }
        swAutoCopy.setOnCheckedChangeListener { _, v -> if (!suppressSwitch) prefs.autoCopy = v }
        swNotif.setOnCheckedChangeListener { _, v -> if (!suppressSwitch) prefs.showNotification = v }
        swCleanUrls.setOnCheckedChangeListener { _, v -> if (!suppressSwitch) prefs.cleanUrls = v }
        swSkipSensitive.setOnCheckedChangeListener { _, v -> if (!suppressSwitch) prefs.skipSensitive = v }
        swAutoClean.setOnCheckedChangeListener { _, v -> if (!suppressSwitch) prefs.autoCleanCloud = v }
        swAutoSaveImg.setOnCheckedChangeListener { _, v -> if (!suppressSwitch) prefs.autoSaveImages = v }
        swAutoSyncShot.setOnCheckedChangeListener { _, v ->
            if (suppressSwitch) return@setOnCheckedChangeListener
            prefs.autoSyncScreenshots = v
            if (v && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_IMAGES) != PackageManager.PERMISSION_GRANTED
            ) {
                notifPermLauncher.launch(Manifest.permission.READ_MEDIA_IMAGES)
            }
            ClipSyncService.refreshNotification(this)
        }
        swLanTurbo.setOnCheckedChangeListener { _, v ->
            if (suppressSwitch) return@setOnCheckedChangeListener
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
            if (suppressSwitch) return@setOnCheckedChangeListener
            prefs.autoForwardOtp = v
            if (v && !ClipNotificationListener.isListenerConnected) {
                try {
                    startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                    Toast.makeText(this, "Enable 'clipSYNC Zero-Touch OTP' or tap Root Setup", Toast.LENGTH_LONG).show()
                } catch (_: Exception) {
                }
            }
        }
        swAutoTypeOtp.setOnCheckedChangeListener { _, v -> if (!suppressSwitch) prefs.autoTypeOtp = v }
        swAutoGhostOtp.setOnCheckedChangeListener { _, v -> if (!suppressSwitch) prefs.autoGhostOtp = v }
        swAutoHandoff.setOnCheckedChangeListener { _, v -> if (!suppressSwitch) prefs.autoHandoffLinks = v }

        findViewById<MaterialButton>(R.id.btnNotifChannels).setOnClickListener {
            val i = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            }
            startActivity(i)
        }

        findViewById<MaterialButton>(R.id.btnBlockedApps).setOnClickListener {
            val presets = listOf(
                "Password Managers" to "keepass,bitwarden,1password,proton.pass",
                "Banking & UPI" to "phonepe,gpay,paytm,cred,bhim,sbi,hdfc,icici,axis",
                "Games (BGMI/COD)" to "pubg,bgmi,codm,freefire",
                "Browsers" to "chrome,firefox,brave,kiwi"
            )
            val container = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(20), dp(12), dp(20), dp(8))
            }
            val input = EditText(this).apply {
                setText(prefs.blockedApps)
                hint = "keepass,bitwarden,phonepe,gpay"
                setSingleLine(false)
            }
            val presetScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
            val presetRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, 0, 0, dp(10))
            }
            for ((label, kw) in presets) {
                val b = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                    text = "+ $label"
                    textSize = 11.5f
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { marginEnd = dp(6) }
                    setOnClickListener {
                        val existing = input.text.toString().split(",").map { it.trim() }.filter { it.isNotEmpty() }.toMutableSet()
                        kw.split(",").forEach { existing.add(it) }
                        input.setText(existing.joinToString(","))
                    }
                }
                presetRow.addView(b)
            }
            presetScroll.addView(presetRow)
            container.addView(presetScroll)
            container.addView(input)

            AlertDialog.Builder(this)
                .setTitle("Blocked Apps (1-Tap Presets)")
                .setMessage("Tap presets to add or edit keywords:")
                .setView(container)
                .setPositiveButton("Save") { _, _ ->
                    prefs.blockedApps = input.text?.toString().orEmpty().trim()
                    Toast.makeText(this, "Blocked apps updated", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }

        // === v3.0 Wiring: Pairing Bundle, Stats, Auto-Delete, Quiet Hours, Expiry & Export ===
        findViewById<MaterialButton>(R.id.btnExportPair).setOnClickListener {
            saveInputs()
            if (!prefs.isConfigured()) {
                Toast.makeText(this, "Set URL & API Key first", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val bundle = prefs.exportPairingBundle()
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            ClipSyncService.markLocallyApplied(bundle)
            cm.setPrimaryClip(ClipData.newPlainText("clipSYNC Pairing", bundle))
            Toast.makeText(this, "Pairing bundle copied! Paste on other phone", Toast.LENGTH_LONG).show()
        }

        findViewById<MaterialButton>(R.id.btnImportPair).setOnClickListener {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clipText = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty().trim()
            if ((clipText.startsWith("CLIPSYNC_PAIR:") || clipText.startsWith("clipsync://")) && prefs.importPairingBundle(clipText)) {
                etUrl.setText(prefs.supabaseUrl)
                etApiKey.setText(prefs.supabaseKey)
                etRoomId.setText(prefs.roomId)
                etSecret.setText(prefs.secretKey)
                ClipSyncService.start(this)
                refreshUiState()
                Toast.makeText(this, "Paired & Connected!", Toast.LENGTH_LONG).show()
            } else {
                val box = EditText(this).apply {
                    hint = "Paste CLIPSYNC_PAIR:... string"
                    setPadding(dp(20), dp(14), dp(20), dp(14))
                }
                AlertDialog.Builder(this)
                    .setTitle("Paste Pairing Bundle")
                    .setView(box)
                    .setPositiveButton("Import") { _, _ ->
                        if (prefs.importPairingBundle(box.text.toString())) {
                            etUrl.setText(prefs.supabaseUrl)
                            etApiKey.setText(prefs.supabaseKey)
                            etRoomId.setText(prefs.roomId)
                            etSecret.setText(prefs.secretKey)
                            ClipSyncService.start(this)
                            refreshUiState()
                            Toast.makeText(this, "Paired & Connected!", Toast.LENGTH_LONG).show()
                        } else {
                            Toast.makeText(this, "Invalid pairing bundle", Toast.LENGTH_SHORT).show()
                        }
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
        }

        findViewById<MaterialButton>(R.id.btnShowPairQr).setOnClickListener {
            saveInputs()
            if (!prefs.isConfigured()) {
                Toast.makeText(this, "Set URL & API Key first", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val bundle = prefs.exportPairingBundle()
            val bmp = QrCodeGenerator.generateBitmap(bundle, dp(260))
            if (bmp == null) {
                Toast.makeText(this, "Pairing string too large for QR", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val iv = ImageView(this).apply {
                setImageBitmap(bmp)
                adjustViewBounds = true
                setPadding(dp(20), dp(16), dp(20), dp(8))
            }
            AlertDialog.Builder(this)
                .setTitle("Scan to Pair (${prefs.roomId})")
                .setMessage("Scan with another phone or copy the bundle below.")
                .setView(iv)
                .setPositiveButton("Copy Code") { _, _ ->
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    ClipSyncService.markLocallyApplied(bundle)
                    cm.setPrimaryClip(ClipData.newPlainText("clipSYNC Pairing", bundle))
                    Toast.makeText(this, "Pairing bundle copied!", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("Close", null)
                .show()
        }

        findViewById<TextView>(R.id.tvSyncStats).setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("Reset Sync Stats?")
                .setMessage("Reset LAN & Cloud sync counters to zero?")
                .setPositiveButton("Reset") { _, _ ->
                    prefs.resetSyncStats()
                    refreshUiState()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }

        swAutoDeleteSs.isChecked = prefs.autoDeleteScreenshots
        swAutoDeleteSs.setOnCheckedChangeListener { _, v -> if (!suppressSwitch) prefs.autoDeleteScreenshots = v }

        swQuiet.isChecked = prefs.quietHoursEnabled
        updateQuietLabel()
        swQuiet.setOnCheckedChangeListener { _, v -> if (!suppressSwitch) prefs.quietHoursEnabled = v }
        swQuiet.setOnLongClickListener {
            val box = EditText(this).apply {
                setText("${prefs.quietStartHour}-${prefs.quietEndHour}")
                hint = "23-7"
                setPadding(dp(20), dp(14), dp(20), dp(14))
            }
            AlertDialog.Builder(this)
                .setTitle("Quiet Hours (24h Start-End)")
                .setView(box)
                .setPositiveButton("Save") { _, _ ->
                    val parts = box.text.toString().split("-").mapNotNull { it.trim().toIntOrNull() }
                    if (parts.size == 2) {
                        prefs.quietStartHour = parts[0]
                        prefs.quietEndHour = parts[1]
                        updateQuietLabel()
                    }
                }
                .setNegativeButton("Cancel", null)
                .show()
            true
        }

        updateExpiryLabel()
        btnExpiry.setOnClickListener {
            prefs.historyExpiryHours = when (prefs.historyExpiryHours) {
                0 -> 24
                24 -> 168
                else -> 0
            }
            updateExpiryLabel()
            renderLists()
        }

        findViewById<MaterialButton>(R.id.btnExportHistory).setOnClickListener {
            exportHistoryToDownloads()
        }

        findViewById<MaterialButton>(R.id.btnBackupJson).setOnClickListener {
            exportBackupJsonToDownloads()
        }

        findViewById<MaterialButton>(R.id.btnRestoreJson).setOnClickListener {
            try {
                restoreJsonLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
            } catch (e: Exception) {
                Toast.makeText(this, "File picker unavailable: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }

        findViewById<MaterialButton>(R.id.btnAddPin).setOnClickListener {
            showAddPinDialog()
        }

        btnMergeMode.setOnClickListener {
            mergeMode = !mergeMode
            selectedMergeClips.clear()
            renderLists()
        }

        btnMergeSep.setOnClickListener {
            mergeSepIndex = (mergeSepIndex + 1) % 3
            updateMergeBarUi()
        }

        findViewById<MaterialButton>(R.id.btnMergeCopy).setOnClickListener {
            executeMerge(sendToDevices = false)
        }

        findViewById<MaterialButton>(R.id.btnMergeSend).setOnClickListener {
            executeMerge(sendToDevices = true)
        }

        findViewById<MaterialButton>(R.id.btnMergeCancel).setOnClickListener {
            mergeMode = false
            selectedMergeClips.clear()
            renderLists()
        }

        findViewById<MaterialButton>(R.id.btnPanicWipe).setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("Panic Wipe")
                .setMessage("Clear all local history, pinned snippets, clipboard, and delete all clips in this cloud room?")
                .setPositiveButton("Wipe Now") { _, _ ->
                    mergeMode = false
                    selectedMergeClips.clear()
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

        findViewById<MaterialButton>(R.id.btnClearHistory).setOnClickListener {
            prefs.clearHistory()
            if (mergeMode) {
                mergeMode = false
                selectedMergeClips.clear()
            }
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
            ClipSyncService.isConnected -> "Live" to Color.parseColor("#10B981")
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
        swReceiveOnly.isChecked = prefs.receiveOnly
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
        findViewById<TextView>(R.id.tvSyncStats)?.text = "Stats: ${prefs.lanSyncCount} LAN (${prefs.lanSavedKb} KB saved) • ${prefs.cloudSyncCount} Cloud"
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
                val actionScroll = HorizontalScrollView(this).apply {
                    isHorizontalScrollBarEnabled = false
                    setPadding(0, dp(8), 0, 0)
                }
                val actions = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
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
                actions.addView(makeActionChip("Grab Clip") {
                    ClipSyncService.requestPullClip(this, d.deviceId)
                    Toast.makeText(this, "Grabbing clipboard from ${d.name}...", Toast.LENGTH_SHORT).show()
                })
                actions.addView(makeActionChip("Type Clip") {
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    val prefill = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()?.trim().orEmpty()
                    val boxInput = EditText(this).apply {
                        setText(prefill)
                        hint = "Text or command to type on ${d.name}"
                        setPadding(dp(20), dp(14), dp(20), dp(14))
                    }
                    AlertDialog.Builder(this)
                        .setTitle("Send & Type on ${d.name}")
                        .setView(boxInput)
                        .setPositiveButton("Type Now") { _, _ ->
                            val toType = boxInput.text?.toString()?.trim().orEmpty()
                            if (toType.isNotEmpty()) {
                                ClipSyncService.sendRemoteType(this, toType, d.deviceId)
                                Toast.makeText(this, "Typing on ${d.name}...", Toast.LENGTH_SHORT).show()
                            }
                        }
                        .setNegativeButton("Cancel", null)
                        .show()
                })
                actionScroll.addView(actions)
                box.addView(actionScroll)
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

        val onPrimary = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnPrimary, Color.BLACK)
        val surfaceHigh = MaterialColors.getColor(this, com.google.android.material.R.attr.colorSurfaceContainerHigh, Color.DKGRAY)
        val outlineColor = resolveThemeColor(com.google.android.material.R.attr.colorOutlineVariant)

        llFilterChips.removeAllViews()
        val filters = listOf(
            "ALL" to "All",
            "LINKS" to "Links",
            "IMAGES" to "Images",
            "SENT" to "Sent",
            "RECEIVED" to "Received"
        )
        for ((key, label) in filters) {
            val selected = activeFilter == key
            val pill = TextView(this).apply {
                text = label
                setTextColor(if (selected) onPrimary else onSurface)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
                background = GradientDrawable().apply {
                    setColor(if (selected) primaryColor else surfaceHigh)
                    if (!selected) setStroke(dp(1), outlineColor)
                    cornerRadius = dp(999).toFloat()
                }
                setPadding(dp(14), dp(6), dp(14), dp(6))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(8) }
                setOnClickListener {
                    if (activeFilter != key) {
                        activeFilter = key
                        renderLists()
                    }
                }
            }
            llFilterChips.addView(pill)
        }

        updateMergeBarUi()

        llPinned.removeAllViews()
        val q = searchQuery.lowercase()
        val showPins = activeFilter == "ALL" || activeFilter == "LINKS"
        val pinned = if (showPins) {
            prefs.getPinned().filter {
                (q.isEmpty() || it.lowercase().contains(q)) &&
                    (activeFilter != "LINKS" || ClipSmartParser.extractUrl(it) != null)
            }
        } else emptyList()
        sectionPinned.visibility = if (showPins) View.VISIBLE else View.GONE
        pinned.forEachIndexed { idx, text ->
            llPinned.addView(
                buildClipCard(
                    selectionKey = "pin:$idx:${text.hashCode()}",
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
                        selectedMergeClips.removeAll { it.second == text }
                        renderLists()
                    },
                    onEdit = {
                        showEditClipDialog(oldText = text, isPinnedCard = true, historyTimestamp = 0L)
                    }
                )
            )
        }

        llHistory.removeAllViews()
        val items = prefs.getHistory().filter { item ->
            val matchesQuery = q.isEmpty() || (item.type != ClipEnvelope.TYPE_IMAGE && item.text.lowercase().contains(q))
            val matchesFilter = when (activeFilter) {
                "LINKS" -> item.type != ClipEnvelope.TYPE_IMAGE && ClipSmartParser.extractUrl(item.text) != null
                "IMAGES" -> item.type == ClipEnvelope.TYPE_IMAGE
                "SENT" -> item.outgoing
                "RECEIVED" -> !item.outgoing
                else -> true
            }
            matchesQuery && matchesFilter
        }
        if (items.isEmpty()) {
            val emptyCard = MaterialCardView(this).apply {
                radius = dp(18).toFloat()
                cardElevation = 0f
                strokeWidth = dp(1)
                strokeColor = resolveThemeColor(com.google.android.material.R.attr.colorOutlineVariant)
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
        items.forEachIndexed { idx, item ->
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
                    selectionKey = "hist:$idx:${item.timestamp}:${item.text.hashCode()}",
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
                    },
                    onEdit = if (item.type != ClipEnvelope.TYPE_IMAGE) {
                        { showEditClipDialog(oldText = item.text, isPinnedCard = false, historyTimestamp = item.timestamp) }
                    } else null
                )
            )
        }
    }

    private fun buildClipCard(
        selectionKey: String,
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
        onAction: () -> Unit,
        onEdit: (() -> Unit)? = null
    ): MaterialCardView {
        val isImage = type == ClipEnvelope.TYPE_IMAGE
        val mergeOrderIdx = if (mergeMode && !isImage) {
            selectedMergeClips.indexOfFirst { it.first == selectionKey }
        } else -1
        val isSelectedForMerge = mergeOrderIdx >= 0

        val card = MaterialCardView(this).apply {
            radius = dp(20).toFloat()
            cardElevation = 0f
            strokeWidth = if (isSelectedForMerge) dp(2) else dp(1)
            strokeColor = if (isSelectedForMerge) primaryColor else resolveThemeColor(com.google.android.material.R.attr.colorOutlineVariant)
            setCardBackgroundColor(cardBg)
            isClickable = true
            isFocusable = true
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
            setOnClickListener {
                if (mergeMode) {
                    if (isImage) {
                        Toast.makeText(this@MainActivity, "Only text clips can be merged", Toast.LENGTH_SHORT).show()
                    } else {
                        toggleMergeSelection(selectionKey, body)
                    }
                } else if (isImage) {
                    val ok = ClipImageHelper.saveBase64ToGallery(this@MainActivity, body)
                    Toast.makeText(this@MainActivity, if (ok) "Saved to Pictures/clipSYNC" else "Save failed", Toast.LENGTH_SHORT).show()
                } else {
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    ClipSyncService.markLocallyApplied(body)
                    cm.setPrimaryClip(ClipData.newPlainText("clipSYNC", body))
                    Toast.makeText(this@MainActivity, "Copied to Gboard / Clipboard", Toast.LENGTH_SHORT).show()
                }
            }
            if (!isImage) {
                setOnLongClickListener {
                    if (!mergeMode) {
                        mergeMode = true
                        selectedMergeClips.clear()
                        selectedMergeClips.add(selectionKey to body)
                        Toast.makeText(this@MainActivity, "Merge mode: tap 1-3 more clips", Toast.LENGTH_SHORT).show()
                        renderLists()
                    } else {
                        toggleMergeSelection(selectionKey, body)
                    }
                    true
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
            text = if (isSelectedForMerge) "[${mergeOrderIdx + 1}] $meta" else meta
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
                val digits = ph.filter { it.isDigit() }
                val waDigits = if (digits.length == 10) "91$digits" else digits
                chips.add("WhatsApp" to {
                    try {
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/$waDigits")))
                    } catch (_: Exception) {
                    }
                })
                chips.add("Call" to {
                    try {
                        startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$ph")))
                    } catch (_: Exception) {
                    }
                })
            }
            if (!isImage) {
                // #12 Smart Dev / Power Transforms (Contextual)
                ClipSmartParser.prettyPrintJson(body)?.let { prettyJson ->
                    chips.add("Format JSON" to {
                        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        ClipSyncService.markLocallyApplied(prettyJson)
                        cm.setPrimaryClip(ClipData.newPlainText("clipSYNC JSON", prettyJson))
                        Toast.makeText(this, "Formatted JSON copied!", Toast.LENGTH_SHORT).show()
                    })
                }
                ClipSmartParser.tryDecodeBase64(body)?.let { decoded ->
                    chips.add("Decode B64" to {
                        AlertDialog.Builder(this)
                            .setTitle("Base64 Decoded")
                            .setMessage(decoded.take(2000))
                            .setPositiveButton("Copy Decoded") { _, _ ->
                                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                ClipSyncService.markLocallyApplied(decoded)
                                cm.setPrimaryClip(ClipData.newPlainText("clipSYNC Base64", decoded))
                                Toast.makeText(this, "Decoded text copied!", Toast.LENGTH_SHORT).show()
                            }
                            .setNegativeButton("Close", null)
                            .show()
                    })
                }
                val allUrls = ClipSmartParser.extractAllUrls(body)
                if (allUrls.size >= 2) {
                    chips.add("All Links (${allUrls.size})" to {
                        val joined = allUrls.joinToString("\n")
                        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        ClipSyncService.markLocallyApplied(joined)
                        cm.setPrimaryClip(ClipData.newPlainText("clipSYNC Links", joined))
                        Toast.makeText(this, "${allUrls.size} links copied!", Toast.LENGTH_SHORT).show()
                    })
                }

                // #14 Instant Resend + Show QR
                chips.add("Resend" to {
                    if (!prefs.isConfigured()) {
                        Toast.makeText(this, "Configure API Key in Devices tab first", Toast.LENGTH_SHORT).show()
                    } else {
                        ClipSyncService.sendText(this, body, forceResend = true)
                        Toast.makeText(this, "Resent clip!", Toast.LENGTH_SHORT).show()
                    }
                })
                chips.add("QR" to {
                    showClipQrDialog(body)
                })

                if (onEdit != null) {
                    chips.add("Edit" to { onEdit() })
                }
                chips.add("Case" to {
                    showCaseTransformDialog(body)
                })
                chips.add("Clean" to {
                    val cleaned = body.replace(Regex("\\s+"), " ").trim()
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    ClipSyncService.markLocallyApplied(cleaned)
                    cm.setPrimaryClip(ClipData.newPlainText("clipSYNC Clean", cleaned))
                    Toast.makeText(this, "Cleaned text copied", Toast.LENGTH_SHORT).show()
                })
                chips.add("Share" to {
                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                        setType("text/plain")
                        putExtra(Intent.EXTRA_TEXT, body)
                    }
                    startActivity(Intent.createChooser(shareIntent, "Share clip"))
                })
            }

            if (chips.isNotEmpty()) {
                val chipScroll = HorizontalScrollView(this).apply {
                    isHorizontalScrollBarEnabled = false
                    setPadding(0, dp(8), 0, 0)
                }
                val chipRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                }
                for ((label, handler) in chips) {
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
                chipScroll.addView(chipRow)
                row.addView(chipScroll)
            }
        }

        card.addView(row)
        return card
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun resolveThemeColor(attr: Int): Int {
        val tv = TypedValue()
        theme.resolveAttribute(attr, tv, true)
        return tv.data
    }

    private fun exportHistoryToDownloads() {
        try {
            val sb = StringBuilder()
            sb.append("clipSYNC Backup Export\n")
            sb.append("======================\n\n")
            val pins = prefs.getPinned()
            if (pins.isNotEmpty()) {
                sb.append("--- PINNED SNIPPETS ---\n")
                pins.forEachIndexed { idx, p -> sb.append("${idx + 1}. $p\n\n") }
            }
            val items = prefs.getHistory().filter { it.type != ClipEnvelope.TYPE_IMAGE }
            sb.append("--- RECENT CLIPS (${items.size}) ---\n")
            val df = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
            for (it in items) {
                val dir = if (it.outgoing) "SENT" else "RECV"
                sb.append("[${df.format(Date(it.timestamp))}] [$dir] ${it.senderName.ifBlank { it.sourceRole }}:\n${it.text}\n\n")
            }
            val cv = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, "clipSYNC-history-${System.currentTimeMillis() / 1000}.txt")
                put(MediaStore.Downloads.MIME_TYPE, "text/plain")
                put(MediaStore.Downloads.RELATIVE_PATH, "Download/")
            }
            val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv)
            if (uri != null) {
                contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(sb.toString().toByteArray(Charsets.UTF_8))
                }
                Toast.makeText(this, "Exported to Downloads!", Toast.LENGTH_LONG).show()
            } else {
                Toast.makeText(this, "Export failed", Toast.LENGTH_SHORT).show()
            }
        } catch (e: Exception) {
            Toast.makeText(this, "Export error: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }


    private fun updateQuietLabel() {
        swQuiet.text = String.format(
            Locale.US,
            "Quiet Hours (%02d:00-%02d:00 • Hold to edit)",
            prefs.quietStartHour,
            prefs.quietEndHour
        )
    }

    private fun updateExpiryLabel() {
        btnExpiry.text = when (prefs.historyExpiryHours) {
            24 -> "Auto-Clean: 24h"
            168 -> "Auto-Clean: 7d"
            else -> "Auto-Clean: Off"
        }
    }

    private fun syncAllSettingsViewsFromPrefs() {
        suppressSwitch = true
        etDeviceName.setText(prefs.deviceName)
        tgRole.check(if (prefs.deviceRole == Prefs.ROLE_PRIMARY) R.id.btnRolePrimary else R.id.btnRoleSecondary)
        tgMode.check(if (prefs.syncMode == Prefs.MODE_HUB) R.id.btnModeHub else R.id.btnModeAll)
        swReceiveOnly.isChecked = prefs.receiveOnly
        swAutoBoot.isChecked = prefs.autoStartOnBoot
        swAutoCopy.isChecked = prefs.autoCopy
        swNotif.isChecked = prefs.showNotification
        swPopup.isChecked = prefs.showPopup && Settings.canDrawOverlays(this)
        val a11yOn = isAccessibilityEnabled()
        val logsOn = hasReadLogsPermission() || ClipSyncService.isRootWatcherActive
        swAutoCapture.isChecked = prefs.autoCapture && (a11yOn || logsOn)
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
        swAutoDeleteSs.isChecked = prefs.autoDeleteScreenshots
        swQuiet.isChecked = prefs.quietHoursEnabled
        updateQuietLabel()
        updateExpiryLabel()
        suppressSwitch = false
    }

    private fun showAddPinDialog() {
        val box = EditText(this).apply {
            hint = "Enter snippet (UPI, address, command...)"
            minLines = 3
            maxLines = 8
            gravity = Gravity.TOP or Gravity.START
            setPadding(dp(20), dp(14), dp(20), dp(14))
        }
        AlertDialog.Builder(this)
            .setTitle("Add Pinned Snippet")
            .setView(box)
            .setPositiveButton("Save Pin") { _, _ ->
                val txt = box.text?.toString()?.trim().orEmpty()
                if (txt.isEmpty()) {
                    Toast.makeText(this, "Snippet cannot be empty", Toast.LENGTH_SHORT).show()
                } else {
                    prefs.addPin(txt)
                    renderLists()
                    Toast.makeText(this, "Pinned snippet added!", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showEditClipDialog(oldText: String, isPinnedCard: Boolean, historyTimestamp: Long) {
        val box = EditText(this).apply {
            setText(oldText)
            setSelection(oldText.length)
            minLines = 3
            maxLines = 8
            gravity = Gravity.TOP or Gravity.START
            setPadding(dp(20), dp(14), dp(20), dp(14))
        }
        fun persistEdit(updated: String) {
            if (isPinnedCard) {
                prefs.updatePin(oldText, updated)
            } else {
                prefs.updateHistoryItem(historyTimestamp, oldText, updated)
            }
            selectedMergeClips.removeAll { it.second == oldText }
        }
        AlertDialog.Builder(this)
            .setTitle(if (isPinnedCard) "Edit Pinned Snippet" else "Edit Clip")
            .setView(box)
            .setPositiveButton("Save & Copy") { _, _ ->
                val updated = box.text?.toString()?.trim().orEmpty()
                if (updated.isEmpty()) {
                    Toast.makeText(this, "Clip cannot be empty", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                persistEdit(updated)
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                ClipSyncService.markLocallyApplied(updated)
                cm.setPrimaryClip(ClipData.newPlainText("clipSYNC", updated))
                renderLists()
                Toast.makeText(this, "Updated & copied!", Toast.LENGTH_SHORT).show()
            }
            .setNeutralButton("Save & Sync") { _, _ ->
                val updated = box.text?.toString()?.trim().orEmpty()
                if (updated.isEmpty()) {
                    Toast.makeText(this, "Clip cannot be empty", Toast.LENGTH_SHORT).show()
                    return@setNeutralButton
                }
                persistEdit(updated)
                if (prefs.isConfigured()) {
                    ClipSyncService.sendText(this, updated)
                    Toast.makeText(this, "Updated & synced!", Toast.LENGTH_SHORT).show()
                } else {
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    ClipSyncService.markLocallyApplied(updated)
                    cm.setPrimaryClip(ClipData.newPlainText("clipSYNC", updated))
                    Toast.makeText(this, "Saved locally (configure Room to sync)", Toast.LENGTH_SHORT).show()
                }
                renderLists()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun updateMergeBarUi() {
        btnMergeMode.text = if (mergeMode) "Done" else "Merge"
        cardMergeBar.visibility = if (mergeMode) View.VISIBLE else View.GONE
        tvMergeStatus.text = "Select 2-4 clips (${selectedMergeClips.size}/4)"
        btnMergeSep.text = when (mergeSepIndex) {
            1 -> "Sep: Space"
            2 -> "Sep: Comma"
            else -> "Sep: Newline"
        }
    }

    private fun toggleMergeSelection(key: String, text: String) {
        val idx = selectedMergeClips.indexOfFirst { it.first == key }
        if (idx >= 0) {
            selectedMergeClips.removeAt(idx)
        } else {
            if (selectedMergeClips.size >= 4) {
                Toast.makeText(this, "Max 4 clips can be merged", Toast.LENGTH_SHORT).show()
                return
            }
            selectedMergeClips.add(key to text)
        }
        renderLists()
    }

    private fun executeMerge(sendToDevices: Boolean) {
        if (selectedMergeClips.size < 2) {
            Toast.makeText(this, "Select at least 2 clips to merge", Toast.LENGTH_SHORT).show()
            return
        }
        val sep = when (mergeSepIndex) {
            1 -> " "
            2 -> ", "
            else -> "\n"
        }
        val merged = selectedMergeClips.joinToString(sep) { it.second }
        val count = selectedMergeClips.size
        if (sendToDevices) {
            if (!prefs.isConfigured()) {
                Toast.makeText(this, "Configure API Key in Devices tab first", Toast.LENGTH_SHORT).show()
                return
            }
            ClipSyncService.sendText(this, merged)
            Toast.makeText(this, "Merged $count clips & synced!", Toast.LENGTH_SHORT).show()
        } else {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            ClipSyncService.markLocallyApplied(merged)
            cm.setPrimaryClip(ClipData.newPlainText("clipSYNC Merged", merged))
            Toast.makeText(this, "Merged $count clips & copied!", Toast.LENGTH_SHORT).show()
        }
        mergeMode = false
        selectedMergeClips.clear()
        renderLists()
    }

    private fun exportBackupJsonToDownloads() {
        try {
            val json = prefs.exportSettingsBackupJson()
            val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
            val fileName = "clipSYNC-backup-$stamp.json"
            val cv = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, "application/json")
                put(MediaStore.Downloads.RELATIVE_PATH, "Download/")
            }
            val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv)
            if (uri != null) {
                contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(json.toByteArray(Charsets.UTF_8))
                }
                Toast.makeText(this, "Backup saved: Download/$fileName", Toast.LENGTH_LONG).show()
            } else {
                Toast.makeText(this, "Backup failed", Toast.LENGTH_SHORT).show()
            }
        } catch (e: Exception) {
            Toast.makeText(this, "Backup error: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun importBackupJsonFromUri(uri: Uri) {
        try {
            val raw = contentResolver.openInputStream(uri)?.use { input ->
                val buf = ByteArray(2_000_000)
                var total = 0
                while (total < buf.size) {
                    val n = input.read(buf, total, buf.size - total)
                    if (n <= 0) break
                    total += n
                }
                String(buf, 0, total, Charsets.UTF_8)
            }.orEmpty()
            val res = prefs.importSettingsBackupJson(raw)
            if (res != null) {
                syncAllSettingsViewsFromPrefs()
                ClipSyncService.refreshNotification(this)
                refreshUiState()
                Toast.makeText(
                    this,
                    "Restored ${res.pinsCount} pins & ${res.prefsCount} settings!",
                    Toast.LENGTH_LONG
                ).show()
            } else {
                Toast.makeText(this, "Invalid clipSYNC backup JSON", Toast.LENGTH_LONG).show()
            }
        } catch (e: Exception) {
            Toast.makeText(this, "Restore error: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }


    private fun showClipQrDialog(text: String) {
        val bmp = QrCodeGenerator.generateBitmap(text, dp(260))
        if (bmp == null) {
            Toast.makeText(this, "Clip too large for QR (max ~850 chars)", Toast.LENGTH_SHORT).show()
            return
        }
        val iv = ImageView(this).apply {
            setImageBitmap(bmp)
            adjustViewBounds = true
            setPadding(dp(20), dp(16), dp(20), dp(8))
        }
        AlertDialog.Builder(this)
            .setTitle("Clip QR Code")
            .setMessage(text.replace("\n", " ").take(90))
            .setView(iv)
            .setPositiveButton("Copy Text") { _, _ ->
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                ClipSyncService.markLocallyApplied(text)
                cm.setPrimaryClip(ClipData.newPlainText("clipSYNC", text))
                Toast.makeText(this, "Copied!", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showCaseTransformDialog(text: String) {
        val options = arrayOf("UPPERCASE", "lowercase", "Title Case")
        AlertDialog.Builder(this)
            .setTitle("Transform Case & Copy")
            .setItems(options) { _, which ->
                val result = when (which) {
                    0 -> text.uppercase(Locale.getDefault())
                    1 -> text.lowercase(Locale.getDefault())
                    else -> ClipSmartParser.toTitleCase(text)
                }
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                ClipSyncService.markLocallyApplied(result)
                cm.setPrimaryClip(ClipData.newPlainText("clipSYNC Transform", result))
                Toast.makeText(this, "${options[which]} copied!", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

}
