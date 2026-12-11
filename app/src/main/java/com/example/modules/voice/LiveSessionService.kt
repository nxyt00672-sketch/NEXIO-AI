package com.example.modules.voice

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.NexioApplication
import com.example.R
import com.example.core.permissions.NexioPermissionHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Foreground Service (`foregroundServiceType="microphone"`) that owns the active Gemini Live
 * voice session so audio streaming, barge-in, and voice phone actions remain alive when the
 * screen locks or the user switches apps.
 *
 * Holds a `PARTIAL_WAKE_LOCK` strictly while a Live session is active and releases it
 * immediately when stopped or destroyed.
 */
class LiveSessionService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var stateObserverJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as? NexioApplication
        when (intent?.action) {
            ACTION_STOP -> {
                app?.voiceModule?.stopLiveSession()
                releaseWakeLock()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_TOGGLE_MUTE -> {
                app?.voiceModule?.toggleMute()
                val voiceState = app?.voiceModule?.state?.value
                if (voiceState != null && voiceState.liveSessionActive) {
                    notifyUpdate(voiceState)
                } else {
                    releaseWakeLock()
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
                return START_NOT_STICKY
            }
        }

        val hasMic = NexioPermissionHelper.isMicrophoneGranted(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && !hasMic) {
            stopSelf()
            return START_NOT_STICKY
        }

        val initialState = app?.voiceModule?.state?.value ?: VoiceUiState()
        val startedForeground = runCatching {
            val notification = buildNotification(initialState)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && hasMic) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            true
        }.getOrDefault(false)

        if (!startedForeground) {
            stopSelf()
            return START_NOT_STICKY
        }

        acquireWakeLock()
        observeVoiceState(app)
        return START_NOT_STICKY
    }

    private fun observeVoiceState(app: NexioApplication?) {
        val module = app?.voiceModule ?: return
        stateObserverJob?.cancel()
        stateObserverJob = serviceScope.launch {
            module.state.collect { voiceState ->
                if (!voiceState.liveSessionActive) {
                    releaseWakeLock()
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                } else {
                    acquireWakeLock()
                    notifyUpdate(voiceState)
                }
            }
        }
    }

    private fun notifyUpdate(state: VoiceUiState) {
        val mgr = getSystemService(NotificationManager::class.java) ?: return
        runCatching { mgr.notify(NOTIFICATION_ID, buildNotification(state)) }
    }

    private fun buildNotification(state: VoiceUiState): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            REQ_OPEN,
            Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val muteIntent = PendingIntent.getService(
            this,
            REQ_MUTE,
            Intent(this, LiveSessionService::class.java).apply {
                action = ACTION_TOGGLE_MUTE
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = PendingIntent.getService(
            this,
            REQ_STOP,
            Intent(this, LiveSessionService::class.java).apply {
                action = ACTION_STOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val title = when {
            state.isMuted -> "NEXIO Live · Muted"
            state.sessionPhase == LiveSessionPhase.RECONNECTING -> "NEXIO Live · Reconnecting"
            state.sessionPhase == LiveSessionPhase.SPEAKING -> "NEXIO Live · Speaking"
            state.sessionPhase == LiveSessionPhase.CONNECTING -> "NEXIO Live · Connecting"
            else -> "NEXIO Live · Listening"
        }
        val body = buildString {
            append(
                if (state.isMuted) {
                    "Microphone muted · Speaker active"
                } else if (state.backgroundLiveEnabled) {
                    "Active in background · Tap to open NEXIO"
                } else {
                    "Live conversation active"
                },
            )
            if (state.screenLookActive) {
                append(" · Screen Look on")
            }
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(body)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(
                R.mipmap.ic_launcher,
                if (state.isMuted) "Unmute" else "Mute",
                muteIntent,
            )
            .addAction(
                R.mipmap.ic_launcher,
                "Stop",
                stopIntent,
            )
            .build()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val mgr = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "NEXIO Live Voice",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Keeps NEXIO real-time voice active while multitasking or screen off."
        }
        mgr.createNotificationChannel(channel)
    }

    @SuppressLint("WakelockTimeout")
    private fun acquireWakeLock() {
        val existing = wakeLock
        if (existing != null && existing.isHeld) return
        val pm = getSystemService(POWER_SERVICE) as? PowerManager ?: return
        wakeLock = runCatching {
            pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG).apply {
                setReferenceCounted(false)
                // Cap single session lease at 60 minutes for thermal & battery safety
                acquire(60 * 60 * 1000L)
            }
        }.getOrNull()
    }

    private fun releaseWakeLock() {
        val lock = wakeLock ?: return
        wakeLock = null
        runCatching {
            if (lock.isHeld) lock.release()
        }
    }

    override fun onDestroy() {
        isRunning = false
        stateObserverJob?.cancel()
        stateObserverJob = null
        releaseWakeLock()
        val app = application as? NexioApplication
        if (app != null && !OrbOverlayService.isRunning && app.voiceModule.state.value.liveSessionActive) {
            app.voiceModule.stopLiveSession()
        }
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "nexio_live_session"
        private const val NOTIFICATION_ID = 4215
        private const val WAKE_LOCK_TAG = "nexio:LiveSessionWakeLock"
        private const val ACTION_STOP = "com.example.action.STOP_LIVE_SESSION"
        private const val ACTION_TOGGLE_MUTE = "com.example.action.TOGGLE_MUTE_LIVE_SESSION"
        private const val REQ_OPEN = 201
        private const val REQ_MUTE = 202
        private const val REQ_STOP = 203

        @Volatile
        var isRunning: Boolean = false
            private set

        fun start(context: Context): Result<Unit> = runCatching {
            val intent = Intent(context, LiveSessionService::class.java)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            runCatching {
                context.stopService(Intent(context, LiveSessionService::class.java))
            }
        }

        fun toggleMute(context: Context) {
            runCatching {
                val intent = Intent(context, LiveSessionService::class.java).apply {
                    action = ACTION_TOGGLE_MUTE
                }
                context.startService(intent)
            }
        }
    }
}
