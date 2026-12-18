package com.clip.sync

import android.app.AlarmManager
import android.app.Notification
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import android.app.KeyguardManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.Uri
import android.provider.MediaStore
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.content.BroadcastReceiver
import android.content.IntentFilter
import android.os.PowerManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.BatteryManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Base64
import android.widget.Toast
import java.util.concurrent.atomic.AtomicBoolean
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class ClipSyncService : Service() {

    companion object {
        const val ACTION_START = "com.clip.sync.START"
        const val ACTION_STOP = "com.clip.sync.STOP"
        const val ACTION_KEEPALIVE = "com.clip.sync.KEEPALIVE"
        const val ACTION_SEND_TEXT = "com.clip.sync.SEND_TEXT"
        const val ACTION_SEND_IMAGE = "com.clip.sync.SEND_IMAGE"
        const val ACTION_SEND_HANDOFF = "com.clip.sync.SEND_HANDOFF"
        const val ACTION_REFRESH_NOTIF = "com.clip.sync.REFRESH_NOTIF"
        const val ACTION_SEND_OTP = "com.clip.sync.SEND_OTP"
        const val ACTION_SEND_NOTE = "com.clip.sync.SEND_NOTE"
        const val ACTION_SEND_RING = "com.clip.sync.SEND_RING"
        const val ACTION_SEND_SNAP = "com.clip.sync.SEND_SNAP"
        const val ACTION_SEND_PULL_CLIP = "com.clip.sync.SEND_PULL_CLIP"
        const val ACTION_SEND_TYPE_TEXT = "com.clip.sync.SEND_TYPE_TEXT"
        const val ACTION_STOP_RING = "com.clip.sync.STOP_RING"
        const val ACTION_PANIC_WIPE = "com.clip.sync.PANIC_WIPE"
        const val ACTION_STATE_CHANGED = "com.clip.sync.STATE_CHANGED"
        const val EXTRA_TEXT = "extra_text"
        const val EXTRA_TARGET_ID = "extra_target_id"
        const val EXTRA_FORCE_RESEND = "extra_force_resend"

        // 6 Independent Topic Notification Channels
        const val CHANNEL_BG_STATUS = "clipsync_ch_bg_status"
        const val CHANNEL_CLIPS = "clipsync_ch_clips"
        const val CHANNEL_SCREENSHOTS = "clipsync_ch_screenshots"
        const val CHANNEL_OTP_GHOST = "clipsync_ch_otp_ghost"
        const val CHANNEL_HANDOFF = "clipsync_ch_handoff"
        const val CHANNEL_RING = "clipsync_ch_ring"

        private const val SERVICE_NOTIF_ID = 1001

        @Volatile var isRunning = false
        @Volatile var isConnected = false
        @Volatile var statusText = "Stopped"
        @Volatile var queuedCount = 0
        @Volatile var onlineDevices: List<OnlineDevice> = emptyList()
        @Volatile var lanDevices: List<OnlineDevice> = emptyList()
        @Volatile var lastReceivedImageB64: String? = null

        @Volatile private var pendingImageUploadB64: String? = null
        @Volatile private var lastAppliedHash: String = ""
        @Volatile private var lastAppliedAt: Long = 0L

        fun markLocallyApplied(text: String) {
            lastAppliedHash = SyncCrypto.sha256(text)
            lastAppliedAt = System.currentTimeMillis()
        }

        fun isRecentlyApplied(windowMs: Long = 2_500L): Boolean {
            return (System.currentTimeMillis() - lastAppliedAt) < windowMs
        }

        @Volatile var isRootWatcherActive: Boolean = false

        fun start(context: Context) {
            val i = Intent(context, ClipSyncService::class.java).apply { action = ACTION_START }
            ContextCompat.startForegroundService(context, i)
        }

        fun cancelKeepalive(context: Context) {
            try {
                val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
                val i = Intent(context.applicationContext, ClipSyncService::class.java).apply { action = ACTION_KEEPALIVE }
                val pi = PendingIntent.getForegroundService(
                    context.applicationContext, 9001, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                am.cancel(pi)
            } catch (_: Exception) {
            }
        }

        fun stop(context: Context) {
            val i = Intent(context, ClipSyncService::class.java).apply { action = ACTION_STOP }
            try {
                context.startService(i)
            } catch (_: Exception) {
            }
        }

        fun refreshNotification(context: Context) {
            if (!isRunning) return
            val i = Intent(context, ClipSyncService::class.java).apply { action = ACTION_REFRESH_NOTIF }
            context.startService(i)
        }

        fun sendText(context: Context, text: String, targetDeviceId: String? = null, forceResend: Boolean = false) {
            val i = Intent(context, ClipSyncService::class.java).apply {
                action = ACTION_SEND_TEXT
                putExtra(EXTRA_TEXT, text)
                if (!targetDeviceId.isNullOrBlank()) putExtra(EXTRA_TARGET_ID, targetDeviceId)
                if (forceResend) putExtra(EXTRA_FORCE_RESEND, true)
            }
            ContextCompat.startForegroundService(context, i)
        }

        fun requestPullClip(context: Context, targetDeviceId: String) {
            val i = Intent(context, ClipSyncService::class.java).apply {
                action = ACTION_SEND_PULL_CLIP
                putExtra(EXTRA_TARGET_ID, targetDeviceId)
            }
            ContextCompat.startForegroundService(context, i)
        }

        fun sendRemoteType(context: Context, text: String, targetDeviceId: String) {
            val i = Intent(context, ClipSyncService::class.java).apply {
                action = ACTION_SEND_TYPE_TEXT
                putExtra(EXTRA_TEXT, text)
                putExtra(EXTRA_TARGET_ID, targetDeviceId)
            }
            ContextCompat.startForegroundService(context, i)
        }

        fun sendHandoff(context: Context, url: String) {
            val i = Intent(context, ClipSyncService::class.java).apply {
                action = ACTION_SEND_HANDOFF
                putExtra(EXTRA_TEXT, url)
            }
            ContextCompat.startForegroundService(context, i)
        }

        fun sendImage(context: Context, b64Webp: String) {
            pendingImageUploadB64 = b64Webp
            val i = Intent(context, ClipSyncService::class.java).apply {
                action = ACTION_SEND_IMAGE
            }
            ContextCompat.startForegroundService(context, i)
        }

        fun sendOtp(context: Context, otp: String) {
            val i = Intent(context, ClipSyncService::class.java).apply {
                action = ACTION_SEND_OTP
                putExtra(EXTRA_TEXT, otp)
            }
            ContextCompat.startForegroundService(context, i)
        }

        fun sendNote(context: Context, note: String) {
            val i = Intent(context, ClipSyncService::class.java).apply {
                action = ACTION_SEND_NOTE
                putExtra(EXTRA_TEXT, note)
            }
            ContextCompat.startForegroundService(context, i)
        }

        fun sendRing(context: Context, targetDeviceId: String) {
            val i = Intent(context, ClipSyncService::class.java).apply {
                action = ACTION_SEND_RING
                putExtra(EXTRA_TARGET_ID, targetDeviceId)
            }
            ContextCompat.startForegroundService(context, i)
        }

        fun requestRemoteSnap(context: Context, targetDeviceId: String) {
            val i = Intent(context, ClipSyncService::class.java).apply {
                action = ACTION_SEND_SNAP
                putExtra(EXTRA_TARGET_ID, targetDeviceId)
            }
            ContextCompat.startForegroundService(context, i)
        }

        fun stopRing(context: Context) {
            if (!isRunning) return
            val i = Intent(context, ClipSyncService::class.java).apply { action = ACTION_STOP_RING }
            try {
                context.startService(i)
            } catch (_: Exception) {
            }
        }

        fun panicWipe(context: Context) {
            val i = Intent(context, ClipSyncService::class.java).apply { action = ACTION_PANIC_WIPE }
            ContextCompat.startForegroundService(context, i)
        }
    }

    private lateinit var prefs: Prefs
    private lateinit var queue: OfflineQueue
    private lateinit var clipboardManager: ClipboardManager
    private lateinit var notificationManager: NotificationManager
    private lateinit var connectivityManager: ConnectivityManager
    private lateinit var supabase: SupabaseClient
    private lateinit var lanSync: LanSyncEngine
    private lateinit var rootWatcher: RootClipboardWatcher
    private lateinit var screenshotObserver: ScreenshotObserver
    @Volatile private var lastActiveNetwork: Network? = null
    @Volatile private var consecutiveDisconnects = 0
    @Volatile private var activeRingtone: Ringtone? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var reconnectJob: Job? = null
    private var watchdogJob: Job? = null
    private var reconnectAttempt = 0
    private var incomingNotifCounter = 2000
    private var lastConnectedRoom = ""
    private var lastConnectedKey = ""
    private val isDrainingQueue = AtomicBoolean(false)
    @Volatile private var pendingLockClipboardText: String? = null
    private val processedHashes = ConcurrentHashMap<String, Long>()

    private fun isHashRecentlyProcessed(hash: String, now: Long = System.currentTimeMillis()): Boolean {
        if (hash.isBlank()) return false
        val ts = processedHashes[hash] ?: return false
        if (now - ts < 150_000L) return true
        processedHashes.remove(hash)
        return false
    }

    private fun markHashProcessed(hash: String, now: Long = System.currentTimeMillis()): Boolean {
        if (hash.isBlank()) return true
        val prev = processedHashes[hash]
        if (prev != null && (now - prev) < 150_000L) return false
        processedHashes[hash] = now
        if (processedHashes.size > 120) {
            val cutoff = now - 150_000L
            processedHashes.entries.removeIf { it.value < cutoff }
        }
        return true
    }

    private val clipListener = ClipboardManager.OnPrimaryClipChangedListener {
        if (prefs.receiveOnly) return@OnPrimaryClipChangedListener
        try {
            val clip = clipboardManager.primaryClip ?: return@OnPrimaryClipChangedListener
            if (clip.itemCount == 0) return@OnPrimaryClipChangedListener
            if (prefs.skipSensitive && isSensitive(clip.description)) return@OnPrimaryClipChangedListener
            val text = clip.getItemAt(0).coerceToText(this)?.toString()?.trim()
            if (!text.isNullOrEmpty()) {
                uploadEnvelope(ClipEnvelope.TYPE_TEXT, text)
            }
        } catch (_: Exception) {
        }
    }

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            val switched = lastActiveNetwork != null && lastActiveNetwork != network
            lastActiveNetwork = network
            if (!isRunning || !prefs.serviceEnabled) return
            reconnectAttempt = 0
            consecutiveDisconnects = 0
            if (prefs.lanTurbo) {
                lanSync.pingNow()
            }
            if (!isConnected || switched) {
                acquireBriefWakeLock(5_000L)
                connectNow(force = true, silent = true)
            } else {
                val (bat, chg) = getBatteryInfo()
                supabase.updatePresence(
                    prefs.deviceId,
                    prefs.deviceName,
                    prefs.deviceRole,
                    lanSync.getLocalWifiIpv4(),
                    bat,
                    chg
                )
            }
            drainOfflineQueue()
        }

        override fun onLost(network: Network) {
            if (!isRunning) return
            // Only mark offline if no other active network (e.g. Wi-Fi <-> 5G handoff already happened)
            val current = connectivityManager.activeNetwork
            if (current != null && current != network) {
                lastActiveNetwork = current
                if (prefs.lanTurbo) lanSync.pingNow()
                connectNow(force = true, silent = true)
                return
            }
            lastActiveNetwork = null
            val hasLan = lanDevices.isNotEmpty()
            updateState(false, if (hasLan) "Wi-Fi Direct (No Internet)" else "Waiting for network...")
        }
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (!isRunning || !prefs.serviceEnabled || !prefs.isConfigured()) return
            if (intent.action == Intent.ACTION_USER_PRESENT) {
                val pending = pendingLockClipboardText
                if (pending != null && prefs.autoCopy) {
                    pendingLockClipboardText = null
                    mainHandler.post {
                        try {
                            markLocallyApplied(pending)
                            clipboardManager.setPrimaryClip(ClipData.newPlainText("clipSYNC", pending))
                        } catch (_: Exception) {
                        }
                    }
                }
            }
            if (prefs.lanTurbo) lanSync.pingNow()
            if (!isConnected) {
                reconnectAttempt = 0
                connectNow(force = true, silent = true)
            } else {
                catchUpMissedClips()
            }
        }
    }

    private fun scheduleKeepaliveAlarm() {
        try {
            val am = getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val i = Intent(this, ClipSyncService::class.java).apply { action = ACTION_KEEPALIVE }
            val pi = PendingIntent.getForegroundService(
                this, 9001, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val triggerAt = SystemClock.elapsedRealtime() + 45_000L
            am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi)
        } catch (_: Exception) {
        }
    }

    private fun cancelKeepaliveAlarm() {
        try {
            val am = getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val i = Intent(this, ClipSyncService::class.java).apply { action = ACTION_KEEPALIVE }
            val pi = PendingIntent.getForegroundService(
                this, 9001, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            am.cancel(pi)
        } catch (_: Exception) {
        }
    }

    private fun catchUpMissedClips() {
        if (!prefs.isConfigured() || !isRunning || !prefs.serviceEnabled) return
        scope.launch(Dispatchers.IO) {
            val recent = supabase.fetchRecentClips(prefs.supabaseUrl, prefs.supabaseKey, prefs.roomId, limit = 3)
            for (clip in recent) {
                if (clip.senderId == prefs.deviceId) continue
                if (isHashRecentlyProcessed(clip.clipHash)) continue
                handleIncoming(clip)
            }
        }
    }

    private fun acquireBriefWakeLock(durationMs: Long = 5_000L) {
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            val wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "clipSYNC:SyncBurst")
            wl.acquire(durationMs)
        } catch (_: Exception) {
        }
    }

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        queue = OfflineQueue(this)
        queuedCount = queue.size()
        clipboardManager = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        connectivityManager = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        supabase = SupabaseClient(scope)
        lanSync = LanSyncEngine(applicationContext, scope)
        rootWatcher = RootClipboardWatcher(applicationContext, scope)
        screenshotObserver = ScreenshotObserver(applicationContext, scope) { uri ->
            if (!isRunning || !prefs.serviceEnabled || !prefs.autoSyncScreenshots || !prefs.isConfigured()) return@ScreenshotObserver
            val b64 = ClipImageHelper.encodeUriOriginal(applicationContext, uri, allowLargeLan = lanDevices.isNotEmpty())
            if (!b64.isNullOrEmpty()) {
                uploadEnvelope(ClipEnvelope.TYPE_IMAGE, b64, sourceImageUri = uri)
            }
        }

        createNotificationChannels()
        clipboardManager.addPrimaryClipChangedListener(clipListener)
        try {
            connectivityManager.registerDefaultNetworkCallback(networkCallback)
        } catch (_: Exception) {
        }
        try {
            val sf = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
            }
            ContextCompat.registerReceiver(this, screenReceiver, sf, ContextCompat.RECEIVER_NOT_EXPORTED)
        } catch (_: Exception) {
        }
        startWatchdog()
        scheduleKeepaliveAlarm()
    }

    private fun startWatchdog() {
        watchdogJob?.cancel()
        watchdogJob = scope.launch {
            while (isActive) {
                delay(45_000L)
                if (isRunning && prefs.serviceEnabled && prefs.isConfigured()) {
                    syncRootWatcher()
                    isRootWatcherActive = rootWatcher.isActiveWatcher
                    if (!isConnected && reconnectJob?.isActive != true) {
                        connectNow(force = true)
                    } else if (isConnected && queue.size() > 0) {
                        drainOfflineQueue()
                    }
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_KEEPALIVE -> {
                ensureForeground()
                if (isRunning && prefs.serviceEnabled && !prefs.deepFreezeActive && prefs.isConfigured()) {
                    acquireBriefWakeLock(4_000L)
                    scheduleKeepaliveAlarm()
                    if (!isConnected) {
                        connectNow(force = true, silent = true)
                    } else {
                        catchUpMissedClips()
                    }
                    if (prefs.lanTurbo) lanSync.pingNow()
                    return START_STICKY
                } else {
                    cancelKeepalive(this)
                    stopSelf()
                    return START_NOT_STICKY
                }
            }
            ACTION_STOP -> {
                prefs.serviceEnabled = false
                isRunning = false
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_REFRESH_NOTIF -> {
                if (isRunning) {
                    if (prefs.lanTurbo && prefs.isConfigured()) {
                        startLanEngine()
                        lanSync.pingNow()
                    } else {
                        lanSync.stop()
                        lanDevices = emptyList()
                    }
                    val (bat, chg) = getBatteryInfo()
                    supabase.updatePresence(prefs.deviceId, prefs.deviceName, prefs.deviceRole, lanSync.getLocalWifiIpv4(), bat, chg)
                    syncRootWatcher()
                    notificationManager.notify(SERVICE_NOTIF_ID, buildServiceNotification(statusText))
                    broadcastState()
                }
                return START_STICKY
            }
            ACTION_PANIC_WIPE -> {
                val wasRunning = isRunning
                ensureForeground()
                prefs.clearAllClips()
                queue.clear()
                queuedCount = 0
                lastReceivedImageB64 = null
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        clipboardManager.clearPrimaryClip()
                    } else {
                        clipboardManager.setPrimaryClip(ClipData.newPlainText("", ""))
                    }
                } catch (_: Exception) {
                }
                scope.launch {
                    val cloudOk = if (prefs.isConfigured()) {
                        supabase.wipeRoomClips(prefs.supabaseUrl, prefs.supabaseKey, prefs.roomId)
                    } else false
                    broadcastState()
                    mainHandler.post {
                        val msg = when {
                            cloudOk -> "Local & Cloud room wiped!"
                            prefs.isConfigured() -> "Local wiped (enable DELETE policy in Supabase for cloud)"
                            else -> "Local clips wiped!"
                        }
                        Toast.makeText(applicationContext, msg, Toast.LENGTH_LONG).show()
                        if (!wasRunning) {
                            stopSelf()
                        }
                    }
                }
                return if (wasRunning) START_STICKY else START_NOT_STICKY
            }
            ACTION_SEND_TEXT -> {
                prefs.setServicePowerState(enabled = true, frozen = false)
                isRunning = true
                ensureForeground()
                val raw = intent.getStringExtra(EXTRA_TEXT)?.trim()
                val explicitTarget = intent.getStringExtra(EXTRA_TARGET_ID)
                val forceResend = intent.getBooleanExtra(EXTRA_FORCE_RESEND, false)
                if (!raw.isNullOrEmpty()) {
                    uploadEnvelope(ClipEnvelope.TYPE_TEXT, raw, explicitTargetId = explicitTarget, forceResend = forceResend)
                }
                if (!isConnected) connectNow(force = false)
                return START_STICKY
            }
            ACTION_SEND_PULL_CLIP -> {
                val wasRunning = isRunning
                ensureForeground()
                val targetId = intent.getStringExtra(EXTRA_TARGET_ID).orEmpty()
                if (prefs.isConfigured()) {
                    uploadEnvelope(ClipEnvelope.TYPE_CMD_PULL_CLIP, "pull", explicitTargetId = targetId)
                    return START_STICKY
                }
                if (!wasRunning) stopSelf()
                return if (wasRunning) START_STICKY else START_NOT_STICKY
            }
            ACTION_SEND_TYPE_TEXT -> {
                val wasRunning = isRunning
                ensureForeground()
                val raw = intent.getStringExtra(EXTRA_TEXT)?.trim().orEmpty()
                val targetId = intent.getStringExtra(EXTRA_TARGET_ID).orEmpty()
                if (prefs.isConfigured() && raw.isNotEmpty()) {
                    uploadEnvelope(ClipEnvelope.TYPE_CMD_TYPE_TEXT, raw, explicitTargetId = targetId)
                    return START_STICKY
                }
                if (!wasRunning) stopSelf()
                return if (wasRunning) START_STICKY else START_NOT_STICKY
            }
            ACTION_SEND_HANDOFF -> {
                prefs.setServicePowerState(enabled = true, frozen = false)
                isRunning = true
                ensureForeground()
                val raw = intent.getStringExtra(EXTRA_TEXT)?.trim()
                if (!raw.isNullOrEmpty()) {
                    uploadEnvelope(ClipEnvelope.TYPE_HANDOFF, raw)
                }
                if (!isConnected) connectNow(force = false)
                return START_STICKY
            }
            ACTION_SEND_OTP -> {
                prefs.setServicePowerState(enabled = true, frozen = false)
                isRunning = true
                ensureForeground()
                val otp = intent.getStringExtra(EXTRA_TEXT)?.trim()
                if (!otp.isNullOrEmpty()) {
                    uploadEnvelope(ClipEnvelope.TYPE_TEXT, otp, forceGhostSec = 30)
                }
                if (!isConnected) connectNow(force = false)
                return START_STICKY
            }
            ACTION_SEND_NOTE -> {
                prefs.setServicePowerState(enabled = true, frozen = false)
                isRunning = true
                ensureForeground()
                val note = intent.getStringExtra(EXTRA_TEXT).orEmpty()
                prefs.scratchpadText = note
                uploadEnvelope(ClipEnvelope.TYPE_NOTE, note, explicitTargetId = "")
                if (!isConnected) connectNow(force = false)
                return START_STICKY
            }
            ACTION_SEND_RING -> {
                val wasRunning = isRunning
                ensureForeground()
                if (prefs.isConfigured()) {
                    val tid = intent.getStringExtra(EXTRA_TARGET_ID).orEmpty()
                    uploadEnvelope(ClipEnvelope.TYPE_CMD_RING, "ring", explicitTargetId = tid)
                    return START_STICKY
                }
                if (!wasRunning) stopSelf()
                return if (wasRunning) START_STICKY else START_NOT_STICKY
            }
            ACTION_SEND_SNAP -> {
                val wasRunning = isRunning
                ensureForeground()
                if (prefs.isConfigured()) {
                    val tid = intent.getStringExtra(EXTRA_TARGET_ID).orEmpty()
                    uploadEnvelope(ClipEnvelope.TYPE_CMD_SNAP, "snap", explicitTargetId = tid)
                    return START_STICKY
                }
                if (!wasRunning) stopSelf()
                return if (wasRunning) START_STICKY else START_NOT_STICKY
            }
            ACTION_STOP_RING -> {
                stopActiveRing()
                return START_STICKY
            }
            ACTION_SEND_IMAGE -> {
                prefs.setServicePowerState(enabled = true, frozen = false)
                isRunning = true
                ensureForeground()
                val b64 = pendingImageUploadB64
                pendingImageUploadB64 = null
                if (!b64.isNullOrEmpty()) {
                    uploadEnvelope(ClipEnvelope.TYPE_IMAGE, b64)
                }
                if (!isConnected) connectNow(force = false)
                return START_STICKY
            }
            else -> {
                if (!prefs.isConfigured()) {
                    ensureForeground()
                    updateState(false, "Configure API Key & Room")
                    return START_STICKY
                }
                prefs.setServicePowerState(enabled = true, frozen = false)
                isRunning = true
                ensureForeground()
                connectNow(force = false)
                // Re-ping QS tile after boot/start so SystemUI clears any stale Unavailable state
                ClipPowerTileService.requestUpdate(this)
                mainHandler.postDelayed({ ClipPowerTileService.requestUpdate(this) }, 3_000L)
                mainHandler.postDelayed({ ClipPowerTileService.requestUpdate(this) }, 10_000L)
                return START_STICKY
            }
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        if (!prefs.deepFreezeActive && prefs.serviceEnabled && prefs.isConfigured()) {
            try {
                val restartIntent = Intent(applicationContext, ClipSyncService::class.java).apply {
                    action = ACTION_START
                }
                val pi = PendingIntent.getForegroundService(
                    applicationContext,
                    7001,
                    restartIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager
                am.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + 1_200L, pi)
            } catch (_: Exception) {
            }
        }
    }

    private fun ensureForeground() {
        val notif = buildServiceNotification(statusText)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                SERVICE_NOTIF_ID,
                notif,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(SERVICE_NOTIF_ID, notif)
        }
    }

    private fun syncRootWatcher() {
        if (!prefs.receiveOnly && prefs.autoSyncScreenshots && prefs.serviceEnabled && prefs.isConfigured()) {
            screenshotObserver.start()
        } else {
            screenshotObserver.stop()
        }
        if (!prefs.receiveOnly && prefs.autoCapture && prefs.serviceEnabled && prefs.isConfigured()) {
            rootWatcher.start {
                if (!prefs.autoCapture || isRecentlyApplied(2_500L)) return@start
                mainHandler.post {
                    try {
                        val i = Intent(applicationContext, ClipGrabActivity::class.java).apply {
                            addFlags(
                                Intent.FLAG_ACTIVITY_NEW_TASK or
                                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                                    Intent.FLAG_ACTIVITY_NO_ANIMATION
                            )
                            putExtra(ClipGrabActivity.EXTRA_SILENT, true)
                        }
                        startActivity(i)
                    } catch (_: Exception) {
                    }
                }
            }
            isRootWatcherActive = rootWatcher.isActiveWatcher
        } else {
            rootWatcher.stop()
            isRootWatcherActive = false
        }
    }

    private fun getBatteryInfo(): Pair<Int, Boolean> {
        return try {
            val intent = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
            val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
            val pct = if (level >= 0 && scale > 0) (level * 100) / scale else -1
            val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
            pct to charging
        } catch (_: Exception) {
            -1 to false
        }
    }

    private fun startLanEngine() {
        lanSync.startListening(
            roomId = prefs.roomId,
            myDeviceId = prefs.deviceId,
            myDeviceName = prefs.deviceName,
            myRole = prefs.deviceRole,
            batteryInfo = { getBatteryInfo() },
            onPeersChanged = { peers ->
                lanDevices = peers
                if (isRunning) {
                    notificationManager.notify(SERVICE_NOTIF_ID, buildServiceNotification(statusText))
                }
                broadcastState()
            },
            onClip = { handleIncoming(it) }
        )
    }

    private fun connectNow(force: Boolean, silent: Boolean = false) {
        if (!prefs.isConfigured()) {
            updateState(false, "Configure API Key & Room")
            return
        }
        syncRootWatcher()
        if (prefs.lanTurbo) {
            startLanEngine()
        } else {
            lanSync.stop()
            lanDevices = emptyList()
        }
        if (!force && isConnected && lastConnectedRoom == prefs.roomId && lastConnectedKey == prefs.supabaseKey) {
            updateState(true, "Connected • ${prefs.roomId}")
            return
        }
        lastConnectedRoom = prefs.roomId
        lastConnectedKey = prefs.supabaseKey
        scheduleKeepaliveAlarm()
        reconnectJob?.cancel()
        if (!silent) updateState(false, "Connecting...")
        supabase.connectRealtime(
            baseUrl = prefs.supabaseUrl,
            apiKey = prefs.supabaseKey,
            roomId = prefs.roomId,
            myDeviceId = prefs.deviceId,
            myDeviceName = prefs.deviceName,
            myRole = prefs.deviceRole,
            myLanIp = lanSync.getLocalWifiIpv4(),
            myBatteryPct = getBatteryInfo().first,
            myCharging = getBatteryInfo().second,
            onStatus = { connected, detail ->
                if (connected) {
                    reconnectAttempt = 0
                    consecutiveDisconnects = 0
                    drainOfflineQueue()
                    catchUpMissedClips()
                    updateState(true, detail)
                } else if (detail == "Reconnecting...") {
                    consecutiveDisconnects++
                    isConnected = false
                    // Keep notification calm on first fast auto-reconnect; only show Reconnecting if persistent
                    if (consecutiveDisconnects >= 2) {
                        val fallbackText = if (lanDevices.isNotEmpty()) "Wi-Fi Direct • Reconnecting cloud..." else "Reconnecting..."
                        updateState(false, fallbackText)
                    } else {
                        broadcastState()
                    }
                } else {
                    updateState(false, detail)
                }
            },
            onPresence = { devices ->
                onlineDevices = devices
                if (prefs.lanTurbo) {
                    for (d in devices) {
                        if (d.deviceId != prefs.deviceId && d.lanIp.isNotBlank()) {
                            lanSync.registerPresencePeer(d.deviceId, d.name, d.role, d.lanIp, d.batteryPct, d.isCharging)
                        }
                    }
                }
                if (isRunning) {
                    notificationManager.notify(SERVICE_NOTIF_ID, buildServiceNotification(statusText))
                }
                broadcastState()
            },
            onClip = { incoming -> handleIncoming(incoming) },
            onDisconnected = { scheduleReconnect() }
        )
    }

    private fun scheduleReconnect() {
        if (!isRunning || !prefs.serviceEnabled) return
        if (reconnectJob?.isActive == true) return
        reconnectJob = scope.launch {
            val delaySec = when (reconnectAttempt) {
                0 -> 1L
                1 -> 2L
                2 -> 4L
                3 -> 8L
                else -> 15L
            }
            reconnectAttempt++
            delay(delaySec * 1000L)
            if (!isRunning || !prefs.serviceEnabled || isConnected) return@launch
            if (connectivityManager.activeNetwork != null) {
                acquireBriefWakeLock(5_000L)
                connectNow(force = true, silent = consecutiveDisconnects < 2)
            } else {
                // Network not ready yet (e.g. right after reboot); keep retrying until up
                reconnectJob = null
                scheduleReconnect()
            }
        }
    }

    private fun drainOfflineQueue() {
        if (!prefs.isConfigured()) return
        if (!isDrainingQueue.compareAndSet(false, true)) return
        scope.launch {
            try {
                val pending = queue.getAll()
                if (pending.isEmpty()) return@launch
                for (item in pending) {
                val res = supabase.pushClip(
                    baseUrl = prefs.supabaseUrl,
                    apiKey = prefs.supabaseKey,
                    roomId = prefs.roomId,
                    senderId = prefs.deviceId,
                    senderRole = prefs.deviceRole,
                    encryptedPayload = item.encryptedPayload,
                    clipHash = item.clipHash
                )
                if (res.isSuccess) {
                    queue.removeByHash(item.clipHash)
                    queuedCount = queue.size()
                    if (item.ghostSec == 0) {
                        prefs.addHistory(
                            ClipItem(
                                text = item.plainPreview,
                                sourceRole = prefs.deviceRole,
                                timestamp = System.currentTimeMillis(),
                                outgoing = true,
                                type = item.type,
                                senderName = prefs.deviceName
                            )
                        )
                    }
                } else {
                    break
                }
            }
                queuedCount = queue.size()
                broadcastState()
            } finally {
                isDrainingQueue.set(false)
            }
        }
    }

    private fun uploadEnvelope(requestedType: String, rawBody: String, explicitTargetId: String? = null, forceGhostSec: Int = 0, sourceImageUri: Uri? = null, forceResend: Boolean = false) {
        if (!prefs.isConfigured()) return

        val body = if (requestedType != ClipEnvelope.TYPE_IMAGE && requestedType != ClipEnvelope.TYPE_CMD_TYPE_TEXT && prefs.cleanUrls) {
            ClipSmartParser.cleanUrlsInText(rawBody)
        } else {
            rawBody
        }

        // Smart Automation Rules
        var finalType = requestedType
        var ghostSec = when {
            forceGhostSec > 0 -> forceGhostSec
            prefs.ghostMode && requestedType == ClipEnvelope.TYPE_TEXT -> 30
            else -> 0
        }
        if (requestedType == ClipEnvelope.TYPE_TEXT) {
            val smart = ClipSmartParser.analyze(body)
            if (prefs.autoGhostOtp && smart.otp != null) {
                ghostSec = 30
            }
            if (prefs.autoHandoffLinks && smart.url != null && body.trim() == smart.url) {
                finalType = ClipEnvelope.TYPE_HANDOFF
            }
        }

        val isRemoteCmd = finalType == ClipEnvelope.TYPE_CMD_RING ||
            finalType == ClipEnvelope.TYPE_CMD_SNAP ||
            finalType == ClipEnvelope.TYPE_CMD_PULL_CLIP ||
            finalType == ClipEnvelope.TYPE_CMD_TYPE_TEXT
        val rawHash = SyncCrypto.sha256(rawBody)
        val now = System.currentTimeMillis()
        val isUniqueEvent = isRemoteCmd || finalType == ClipEnvelope.TYPE_NOTE || forceResend
        val hash = if (isUniqueEvent) {
            SyncCrypto.sha256("$finalType:$now:${UUID.randomUUID()}")
        } else {
            SyncCrypto.sha256(body)
        }
        if (requestedType != ClipEnvelope.TYPE_IMAGE && !isUniqueEvent &&
            (hash == lastAppliedHash || rawHash == lastAppliedHash) &&
            (now - lastAppliedAt) < 5_000L
        ) {
            return
        }
        if (finalType != ClipEnvelope.TYPE_IMAGE && !isRemoteCmd && finalType != ClipEnvelope.TYPE_NOTE) {
            markLocallyApplied(body)
        }

        val env = ClipEnvelope(
            type = finalType,
            body = body,
            targetDeviceId = explicitTargetId ?: prefs.targetDeviceId,
            ghostSec = ghostSec,
            senderName = prefs.deviceName
        )

        scope.launch {
            val encodedEnv = ClipEnvelope.encode(env)
            val encrypted = SyncCrypto.encrypt(encodedEnv, prefs.secretKey, prefs.roomId)

            // 1. Smart LAN-First Direct TCP (works for BOTH text & screenshots on same Wi-Fi, 0 Supabase SQL used!)
            var lanDelivered = 0
            if (prefs.lanTurbo) {
                for (d in onlineDevices) {
                    if (d.deviceId != prefs.deviceId && d.lanIp.isNotBlank()) {
                        lanSync.registerPresencePeer(d.deviceId, d.name, d.role, d.lanIp, d.batteryPct, d.isCharging)
                    }
                }
                lanDelivered = lanSync.sendDirectOverLan(
                    roomId = prefs.roomId,
                    senderId = prefs.deviceId,
                    senderName = prefs.deviceName,
                    senderRole = prefs.deviceRole,
                    encryptedPayload = encrypted,
                    clipHash = hash,
                    targetDeviceId = explicitTargetId ?: prefs.targetDeviceId,
                    syncMode = prefs.syncMode
                )
            }

            // Check if any intended online peer is on a DIFFERENT network (not reachable on LAN)
            val resolvedTarget = explicitTargetId ?: prefs.targetDeviceId
            val needsCloudForRemotePeer = onlineDevices.any { d ->
                d.deviceId != prefs.deviceId &&
                    !lanSync.hasPeer(d.deviceId) &&
                    (resolvedTarget.isBlank() || resolvedTarget == d.deviceId) &&
                    !(resolvedTarget.isBlank() && prefs.syncMode == Prefs.MODE_HUB && prefs.deviceRole == Prefs.ROLE_SECONDARY && d.role != Prefs.ROLE_PRIMARY)
            }

            if (lanDelivered > 0) {
                prefs.recordLanSync(encrypted.length)
            }

            // Skip Supabase completely when delivered over LAN and no remote cross-network peer needs it!
            if (lanDelivered > 0 && !needsCloudForRemotePeer) {
                if (sourceImageUri != null && prefs.autoDeleteScreenshots) {
                    deleteSourceScreenshot(sourceImageUri)
                }
                if (ghostSec == 0 && finalType != ClipEnvelope.TYPE_NOTE && !isRemoteCmd) {
                    prefs.addHistory(
                        ClipItem(
                            text = if (finalType == ClipEnvelope.TYPE_IMAGE) ClipImageHelper.makeHistoryThumb(body) else body,
                            sourceRole = prefs.deviceRole,
                            timestamp = System.currentTimeMillis(),
                            outgoing = true,
                            type = finalType,
                            senderName = prefs.deviceName
                        )
                    )
                }
                broadcastState()
                return@launch
            }

            // 2. Cloud fallback via Supabase (only when on different networks or no LAN peer ACKed)
            val cloudEncrypted = if (finalType == ClipEnvelope.TYPE_IMAGE && body.length > 620_000) {
                val safeImg = ClipImageHelper.makeCloudSafeBase64(body)
                val cloudEnv = ClipEnvelope.encode(env.copy(body = safeImg))
                SyncCrypto.encrypt(cloudEnv, prefs.secretKey, prefs.roomId)
            } else {
                encrypted
            }
            val result = supabase.pushClip(
                baseUrl = prefs.supabaseUrl,
                apiKey = prefs.supabaseKey,
                roomId = prefs.roomId,
                senderId = prefs.deviceId,
                senderRole = prefs.deviceRole,
                encryptedPayload = cloudEncrypted,
                clipHash = hash
            )
            if (result.isSuccess) {
                prefs.recordCloudSync()
                if (sourceImageUri != null && prefs.autoDeleteScreenshots) {
                    deleteSourceScreenshot(sourceImageUri)
                }
            }
            if (result.isSuccess || lanDelivered > 0) {
                if (ghostSec == 0 && finalType != ClipEnvelope.TYPE_NOTE && !isRemoteCmd) {
                    prefs.addHistory(
                        ClipItem(
                            text = if (finalType == ClipEnvelope.TYPE_IMAGE) ClipImageHelper.makeHistoryThumb(body) else body,
                            sourceRole = prefs.deviceRole,
                            timestamp = System.currentTimeMillis(),
                            outgoing = true,
                            type = finalType,
                            senderName = prefs.deviceName
                        )
                    )
                }
                broadcastState()
                if (result.isSuccess && prefs.autoCleanCloud) {
                    supabase.pruneOldClips(prefs.supabaseUrl, prefs.supabaseKey, prefs.roomId, 24L)
                }
            } else if (finalType != ClipEnvelope.TYPE_IMAGE) {
                queue.enqueue(QueuedClip(encrypted, hash, body, finalType, ghostSec))
                queuedCount = queue.size()
                broadcastState()
            }
        }
    }

    private fun handleIncoming(incoming: IncomingClip) {
        if (incoming.senderId == prefs.deviceId) return

        val now = System.currentTimeMillis()
        // Deduplicate LAN + Cloud double-delivery instantly via clipHash!
        if (incoming.clipHash.isNotBlank() && incoming.clipHash == lastAppliedHash && (now - lastAppliedAt) < 8_000L) {
            return
        }

        val plainRaw = SyncCrypto.decrypt(incoming.encryptedPayload, prefs.secretKey, prefs.roomId)
            ?: return
        val env = ClipEnvelope.decode(plainRaw)
        if (env.type != ClipEnvelope.TYPE_NOTE && env.body.isBlank()) return

        if (env.targetDeviceId.isNotBlank() && env.targetDeviceId != prefs.deviceId) {
            return
        }
        if (env.targetDeviceId.isBlank() &&
            prefs.syncMode == Prefs.MODE_HUB &&
            prefs.deviceRole == Prefs.ROLE_SECONDARY &&
            incoming.senderRole != Prefs.ROLE_PRIMARY
        ) {
            return
        }

        if (!markHashProcessed(incoming.clipHash, now)) {
            return
        }
        acquireBriefWakeLock(6_000L)

        // 1. Live Scratchpad Note sync (silent, no clipboard overwrite!)
        if (env.type == ClipEnvelope.TYPE_NOTE) {
            prefs.scratchpadText = env.body
            broadcastState()
            return
        }

        // 2. Remote Ring ("Find My Other Phone")
        if (env.type == ClipEnvelope.TYPE_CMD_RING) {
            triggerRemoteRing(env.senderName.ifBlank { incoming.senderRole })
            return
        }

        // 3a. Remote Grab Clipboard ("Pull Clip" from this device back to requester)
        if (env.type == ClipEnvelope.TYPE_CMD_PULL_CLIP) {
            mainHandler.post {
                try {
                    val clip = clipboardManager.primaryClip
                    val directText = if (clip != null && clip.itemCount > 0) {
                        clip.getItemAt(0).coerceToText(this)?.toString()?.trim()
                    } else null
                    if (!directText.isNullOrEmpty()) {
                        uploadEnvelope(ClipEnvelope.TYPE_TEXT, directText, explicitTargetId = incoming.senderId)
                    } else {
                        val i = Intent(applicationContext, ClipGrabActivity::class.java).apply {
                            addFlags(
                                Intent.FLAG_ACTIVITY_NEW_TASK or
                                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                                    Intent.FLAG_ACTIVITY_NO_ANIMATION
                            )
                            putExtra(ClipGrabActivity.EXTRA_SILENT, true)
                            putExtra(ClipGrabActivity.EXTRA_TARGET_ID, incoming.senderId)
                        }
                        startActivity(i)
                    }
                } catch (_: Exception) {
                }
            }
            return
        }

        // 3b. Remote Auto-Type ("Send & Type" into active input box via root / Accessibility)
        if (env.type == ClipEnvelope.TYPE_CMD_TYPE_TEXT) {
            val sender = env.senderName.ifBlank { incoming.senderRole }
            scope.launch(Dispatchers.IO) {
                acquireBriefWakeLock(5_000L)
                val ok = RootHelper.injectText(env.body) || ClipAccessibilityService.pasteIntoFocusedNode(env.body)
                mainHandler.post {
                    if (!ok) {
                        try {
                            markLocallyApplied(env.body)
                            clipboardManager.setPrimaryClip(ClipData.newPlainText("clipSYNC", env.body))
                        } catch (_: Exception) {
                        }
                    }
                    Toast.makeText(
                        applicationContext,
                        if (ok) "Typed from $sender" else "Copied from $sender (tap box & paste)",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
            return
        }

        // 3. Remote Screenshot Capture ("Grab Other Phone's Screen" via root screencap)
        if (env.type == ClipEnvelope.TYPE_CMD_SNAP) {
            scope.launch(Dispatchers.IO) {
                acquireBriefWakeLock(8_000L)
                val pngBytes = RootHelper.captureScreenPngBytes()
                if (pngBytes != null) {
                    val b64 = Base64.encodeToString(pngBytes, Base64.NO_WRAP)
                    uploadEnvelope(ClipEnvelope.TYPE_IMAGE, b64, explicitTargetId = incoming.senderId)
                }
            }
            return
        }
        var savedImageUri: Uri? = null
        val historyBody: String
        if (env.type == ClipEnvelope.TYPE_IMAGE) {
            lastReceivedImageB64 = env.body
            lastAppliedHash = incoming.clipHash
            lastAppliedAt = now
            if (prefs.autoSaveImages) {
                savedImageUri = ClipImageHelper.saveBase64ToGalleryUri(applicationContext, env.body)
            }
            historyBody = ClipImageHelper.makeHistoryThumb(env.body)
        } else {
            markLocallyApplied(env.body)
            historyBody = env.body
        }

        if (env.ghostSec == 0 && historyBody.isNotBlank()) {
            prefs.addHistory(
                ClipItem(
                    text = historyBody,
                    sourceRole = incoming.senderRole,
                    timestamp = now,
                    outgoing = false,
                    type = env.type,
                    senderName = env.senderName
                )
            )
        }
        broadcastState()

        mainHandler.post {
            if (env.type != ClipEnvelope.TYPE_IMAGE && prefs.autoCopy) {
                try {
                    clipboardManager.setPrimaryClip(ClipData.newPlainText("clipSYNC", env.body))
                } catch (_: Exception) {
                }
                val km = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
                if (km?.isKeyguardLocked == true) {
                    pendingLockClipboardText = env.body
                }
            }
            if (env.type == ClipEnvelope.TYPE_TEXT && prefs.autoTypeOtp) {
                val otp = ClipSmartParser.extractOtp(env.body)
                if (otp != null) {
                    scope.launch(Dispatchers.IO) {
                        RootHelper.injectText(otp) || ClipAccessibilityService.pasteIntoFocusedNode(otp)
                    }
                }
            }
            val notifId = if (prefs.showNotification) {
                showIncomingNotification(env, incoming.senderRole, savedImageUri)
            } else -1

            if (prefs.showPopup && !prefs.isQuietHoursNow()) {
                ClipOverlayPopup.show(this, env, incoming.senderRole)
            }

            if (env.ghostSec > 0) {
                val expectedText = env.body
                mainHandler.postDelayed({
                    if (notifId != -1) notificationManager.cancel(notifId)
                    ClipOverlayPopup.dismiss(this)
                    try {
                        val current = clipboardManager.primaryClip
                            ?.takeIf { it.itemCount > 0 }
                            ?.getItemAt(0)?.coerceToText(this)?.toString()
                        if (current == expectedText) {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                                clipboardManager.clearPrimaryClip()
                            } else {
                                clipboardManager.setPrimaryClip(ClipData.newPlainText("", ""))
                            }
                        }
                    } catch (_: Exception) {
                    }
                }, env.ghostSec * 1000L)
            }
        }
    }

    private fun showIncomingNotification(env: ClipEnvelope, fromRole: String, savedImageUri: Uri? = null): Int {
        val notifId = ++incomingNotifCounter
        val sender = env.senderName.ifBlank { fromRole }

        if (env.type == ClipEnvelope.TYPE_IMAGE) {
            val bmp = ClipImageHelper.decodeBase64(env.body, maxDim = 900)
            val builder = NotificationCompat.Builder(this, CHANNEL_SCREENSHOTS)
                .setSmallIcon(R.drawable.ic_copy)
                .setPriority(if (prefs.isQuietHoursNow()) NotificationCompat.PRIORITY_LOW else NotificationCompat.PRIORITY_HIGH)
                .setSilent(prefs.isQuietHoursNow())
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setAutoCancel(true)

            if (savedImageUri != null) {
                val openIntent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(savedImageUri, "image/*")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                val openPi = PendingIntent.getActivity(
                    this, notifId * 10 + 5, openIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                builder.setContentTitle("clipSYNC • Screenshot Saved ($sender)")
                    .setContentText("Original quality auto-saved in Pictures/clipSYNC")
                    .setContentIntent(openPi)
                    .addAction(R.drawable.ic_send, "Open", openPi)
            } else {
                val saveIntent = Intent(this, ClipActionReceiver::class.java).apply {
                    action = ClipActionReceiver.ACTION_SAVE_IMAGE
                    putExtra(ClipActionReceiver.EXTRA_NOTIF_ID, notifId)
                }
                val savePi = PendingIntent.getBroadcast(
                    this, notifId * 10 + 4, saveIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                builder.setContentTitle("clipSYNC • Image from $sender")
                    .setContentText("Tap Save to store in Pictures/clipSYNC")
                    .setContentIntent(savePi)
                    .addAction(R.drawable.ic_copy, "Save Image", savePi)
            }

            if (bmp != null) {
                builder.setLargeIcon(bmp)
                builder.setStyle(NotificationCompat.BigPictureStyle().bigPicture(bmp))
            }
            notificationManager.notify(notifId, builder.build())
            return notifId
        }

        val text = env.body
        val smart = ClipSmartParser.analyze(text)
        val channelId = when {
            env.type == ClipEnvelope.TYPE_HANDOFF -> CHANNEL_HANDOFF
            env.ghostSec > 0 || smart.otp != null -> CHANNEL_OTP_GHOST
            else -> CHANNEL_CLIPS
        }

        val copyIntent = Intent(this, ClipActionReceiver::class.java).apply {
            action = ClipActionReceiver.ACTION_COPY_CLIP
            putExtra(ClipActionReceiver.EXTRA_TEXT, text)
            putExtra(ClipActionReceiver.EXTRA_NOTIF_ID, notifId)
        }
        val copyPi = PendingIntent.getBroadcast(
            this, notifId * 10 + 1, copyIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val charCount = text.length
        val wordCount = if (text.isBlank()) 0 else text.trim().split(Regex("\\s+")).size
        val shortStats = "${wordCount}W • ${charCount}C"
        val fullStats = "$wordCount ${if (wordCount == 1) "word" else "words"}, $charCount ${if (charCount == 1) "char" else "chars"}"

        val title = when {
            env.ghostSec > 0 && smart.otp != null -> "OTP ${smart.otp} (Ghost ${env.ghostSec}s)"
            env.ghostSec > 0 -> "Ghost (${env.ghostSec}s) • $sender ($fullStats)"
            env.type == ClipEnvelope.TYPE_HANDOFF -> "Handoff Link • $sender"
            smart.otp != null -> "OTP ${smart.otp} • $sender"
            smart.url != null -> "Link • $sender ($fullStats)"
            else -> "From $sender • $fullStats"
        }

        val preview = text.replace("\n", " ").take(140)
        val builder = NotificationCompat.Builder(this, channelId)
            .setSmallIcon(R.drawable.ic_copy)
            .setContentTitle(title)
            .setSubText(shortStats)
            .setContentText(preview)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text.take(400)))
            .setPriority(if (prefs.isQuietHoursNow()) NotificationCompat.PRIORITY_LOW else NotificationCompat.PRIORITY_HIGH)
            .setSilent(prefs.isQuietHoursNow())
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setAutoCancel(true)

        if (env.type == ClipEnvelope.TYPE_HANDOFF && smart.url != null) {
            val openIntent = Intent(Intent.ACTION_VIEW, Uri.parse(smart.url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val openPi = PendingIntent.getActivity(
                this, notifId * 10 + 2, openIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.setContentIntent(openPi)
            builder.addAction(R.drawable.ic_send, "Open Link", openPi)
            builder.addAction(R.drawable.ic_copy, "Copy", copyPi)
        } else {
            builder.setContentIntent(copyPi)
            builder.addAction(R.drawable.ic_copy, "Copy", copyPi)
            if (smart.otp != null) {
                val otpIntent = Intent(this, ClipActionReceiver::class.java).apply {
                    action = ClipActionReceiver.ACTION_COPY_CLIP
                    putExtra(ClipActionReceiver.EXTRA_TEXT, smart.otp)
                    putExtra(ClipActionReceiver.EXTRA_NOTIF_ID, notifId)
                }
                val otpPi = PendingIntent.getBroadcast(
                    this, notifId * 10 + 3, otpIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                builder.addAction(R.drawable.ic_copy, "Copy OTP", otpPi)
                val typeIntent = Intent(this, ClipActionReceiver::class.java).apply {
                    action = ClipActionReceiver.ACTION_INJECT_TEXT
                    putExtra(ClipActionReceiver.EXTRA_TEXT, smart.otp)
                    putExtra(ClipActionReceiver.EXTRA_NOTIF_ID, notifId)
                }
                val typePi = PendingIntent.getBroadcast(
                    this, notifId * 10 + 6, typeIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                builder.addAction(R.drawable.ic_send, "Type Now", typePi)
            } else if (smart.phone != null) {
                val digits = smart.phone.filter { it.isDigit() }
                val waDigits = if (digits.length == 10) "91$digits" else digits
                val waIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/$waDigits")).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                val waPi = PendingIntent.getActivity(
                    this, notifId * 10 + 8, waIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                builder.addAction(R.drawable.ic_send, "WhatsApp", waPi)
            } else if (smart.email != null) {
                val mailIntent = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:${smart.email}")).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                val mailPi = PendingIntent.getActivity(
                    this, notifId * 10 + 9, mailIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                builder.addAction(R.drawable.ic_send, "Email", mailPi)
            } else if (smart.url != null) {
                val openIntent = Intent(Intent.ACTION_VIEW, Uri.parse(smart.url)).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                val openPi = PendingIntent.getActivity(
                    this, notifId * 10 + 2, openIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                builder.addAction(R.drawable.ic_send, "Open", openPi)
            }
        }

        notificationManager.notify(notifId, builder.build())
        return notifId
    }

    private fun buildServiceNotification(detail: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val openPi = PendingIntent.getActivity(
            this, 0, openIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val sendIntent = Intent(this, ClipGrabActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val sendPi = PendingIntent.getActivity(
            this, 1, sendIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val peerNames = linkedMapOf<String, String>()
        for (d in lanDevices) {
            if (d.deviceId != prefs.deviceId && d.name.isNotBlank()) peerNames[d.deviceId] = d.name
        }
        for (d in onlineDevices) {
            if (d.deviceId != prefs.deviceId && d.name.isNotBlank()) peerNames.putIfAbsent(d.deviceId, d.name)
        }
        val displayDetail = when {
            peerNames.isNotEmpty() && (isConnected || lanDevices.isNotEmpty()) ->
                "Connected • " + peerNames.values.joinToString(", ")
            isConnected -> "Connected • ${prefs.roomId}"
            else -> detail
        }
        val qSuffix = if (queuedCount > 0) " • $queuedCount queued" else ""
        return NotificationCompat.Builder(this, CHANNEL_BG_STATUS)
            .setSmallIcon(R.drawable.ic_sync)
            .setContentTitle("clipSYNC • ${prefs.deviceName}")
            .setContentText(displayDetail + qSuffix)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openPi)
            .addAction(R.drawable.ic_send, "Send Clip", sendPi)
            .build()
    }

    private fun updateState(connected: Boolean, detail: String) {
        isConnected = connected
        statusText = detail
        if (isRunning) {
            notificationManager.notify(SERVICE_NOTIF_ID, buildServiceNotification(detail))
        }
        broadcastState()
    }

    private fun broadcastState() {
        sendBroadcast(Intent(ACTION_STATE_CHANGED).setPackage(packageName))
        ClipPowerTileService.requestUpdate(this)
    }

    private fun createNotificationChannels() {
        // Delete legacy channels so Android Settings shows only the 4 clean separate channels
        notificationManager.deleteNotificationChannel("clipsync_service")
        notificationManager.deleteNotificationChannel("clipsync_incoming")

        val bgCh = NotificationChannel(
            CHANNEL_BG_STATUS,
            "Background Sync Status",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Silent ongoing connection status (safe to disable without blocking clips)"
            setShowBadge(false)
        }

        val clipsCh = NotificationChannel(
            CHANNEL_CLIPS,
            "Incoming Text Clips",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Heads-up alerts with 1-tap Copy for synced text clips"
        }

        val shotCh = NotificationChannel(
            CHANNEL_SCREENSHOTS,
            "Screenshots & Images",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Auto-saved original quality screenshots and synced images"
        }

        val otpCh = NotificationChannel(
            CHANNEL_OTP_GHOST,
            "OTP & Ghost Alerts",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Priority alerts for Zero-Touch OTP codes and 30s Ghost clips"
        }

        val handoffCh = NotificationChannel(
            CHANNEL_HANDOFF,
            "Remote Link Handoff",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Direct 1-tap browser links sent from another device or PC"
        }

        val ringCh = NotificationChannel(
            CHANNEL_RING,
            "Find Phone / Ring Alerts",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Remote ring alerts triggered from another linked device"
        }

        notificationManager.createNotificationChannels(listOf(bgCh, clipsCh, shotCh, otpCh, handoffCh, ringCh))
    }

    private fun triggerRemoteRing(fromName: String) {
        acquireBriefWakeLock(8_000L)
        mainHandler.post {
            stopActiveRing()
            try {
                val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                    ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
                val rt = RingtoneManager.getRingtone(applicationContext, uri)
                activeRingtone = rt
                rt?.play()
            } catch (_: Exception) {
            }
            try {
                @Suppress("DEPRECATION")
                val vib = getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                vib?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 500, 250, 500, 250, 500), -1))
            } catch (_: Exception) {
            }
            val notifId = ++incomingNotifCounter
            val stopIntent = Intent(this, ClipActionReceiver::class.java).apply {
                action = ClipActionReceiver.ACTION_STOP_RING
                putExtra(ClipActionReceiver.EXTRA_NOTIF_ID, notifId)
            }
            val stopPi = PendingIntent.getBroadcast(
                this, notifId * 10 + 7, stopIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val notif = NotificationCompat.Builder(this, CHANNEL_RING)
                .setSmallIcon(R.drawable.ic_sync)
                .setContentTitle("clipSYNC • Find Phone Ring!")
                .setContentText("Ringing from $fromName (tap Stop)")
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(stopPi)
                .addAction(R.drawable.ic_sync, "Stop Ring", stopPi)
                .build()
            notificationManager.notify(notifId, notif)
            mainHandler.postDelayed({ stopActiveRing() }, 6_000L)
        }
    }

    private fun stopActiveRing() {
        try {
            activeRingtone?.stop()
        } catch (_: Exception) {
        }
        activeRingtone = null
    }

    private fun isSensitive(desc: ClipDescription?): Boolean {
        val extras = desc?.extras ?: return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            extras.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE, false)
        } else {
            extras.getBoolean("android.content.extra.IS_SENSITIVE", false)
        }
    }

    private fun deleteSourceScreenshot(uri: Uri) {
        try {
            val rows = contentResolver.delete(uri, null, null)
            if (rows > 0) return
        } catch (_: Exception) {
        }
        // Fallback for Android 11-17 Scoped Storage on SystemUI screenshots using root
        try {
            val proj = arrayOf(MediaStore.Images.Media.DATA)
            contentResolver.query(uri, proj, null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val path = c.getString(0)
                    if (!path.isNullOrBlank()) {
                        RootHelper.deleteFileAsRoot(path)
                    }
                }
            }
        } catch (_: Exception) {
        }
    }

    override fun onDestroy() {
        isRunning = false
        isConnected = false
        statusText = "Stopped"
        onlineDevices = emptyList()
        lanDevices = emptyList()
        mainHandler.removeCallbacksAndMessages(null)
        cancelKeepaliveAlarm()
        reconnectJob?.cancel()
        watchdogJob?.cancel()
        rootWatcher.stop()
        screenshotObserver.stop()
        try { unregisterReceiver(screenReceiver) } catch (_: Exception) {}
        isRootWatcherActive = false
        lanSync.stop()
        supabase.disconnect()
        scope.cancel()
        clipboardManager.removePrimaryClipChangedListener(clipListener)
        try {
            connectivityManager.unregisterNetworkCallback(networkCallback)
        } catch (_: Exception) {
        }
        stopActiveRing()
        ClipOverlayPopup.dismiss(this)
        try { stopForeground(STOP_FOREGROUND_REMOVE) } catch (_: Exception) {}
        broadcastState()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
