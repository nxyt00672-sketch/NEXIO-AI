package com.example.modules.voice

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.R

/**
 * Holds user-approved MediaProjection consent tokens strictly in memory for the current session.
 * Never persisted to disk and cleared immediately when revoked or stopped.
 */
object MediaCaptureConsentHolder {
    @Volatile
    var resultCode: Int = Activity.RESULT_CANCELED
        private set

    @Volatile
    var consentData: Intent? = null
        private set

    @Volatile
    var activeProjection: MediaProjection? = null
        internal set

    fun hasConsent(): Boolean = resultCode == Activity.RESULT_OK && consentData != null

    fun setConsent(code: Int, data: Intent?) {
        resultCode = code
        consentData = data
    }

    fun clear() {
        runCatching { activeProjection?.stop() }
        activeProjection = null
        resultCode = Activity.RESULT_CANCELED
        consentData = null
    }
}

/**
 * Policy-compliant foreground service (`foregroundServiceType="mediaProjection"`) required on
 * Android 14+ whenever the user enables Premium Video / System-Audio listening via MediaProjection.
 */
class NexioMediaCaptureService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopProjectionAndSelf()
            return START_NOT_STICKY
        }

        ensureChannel()
        val notification = buildNotification()
        val fgStarted = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION,
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            true
        }.getOrDefault(false)

        if (!fgStarted) {
            MediaCaptureConsentHolder.clear()
            stopSelf()
            return START_NOT_STICKY
        }

        val consentIntent = MediaCaptureConsentHolder.consentData
        val consentCode = MediaCaptureConsentHolder.resultCode
        if (consentCode == Activity.RESULT_OK && consentIntent != null) {
            runCatching {
                val mgr = getSystemService(MediaProjectionManager::class.java)
                MediaCaptureConsentHolder.activeProjection =
                    mgr?.getMediaProjection(consentCode, consentIntent)
            }.onFailure {
                MediaCaptureConsentHolder.clear()
                stopProjectionAndSelf()
                return START_NOT_STICKY
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        runCatching { MediaCaptureConsentHolder.activeProjection?.stop() }
        MediaCaptureConsentHolder.activeProjection = null
        super.onDestroy()
    }

    private fun stopProjectionAndSelf() {
        runCatching { MediaCaptureConsentHolder.activeProjection?.stop() }
        MediaCaptureConsentHolder.activeProjection = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val mgr = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "NEXIO Live System Audio",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Active only while listening to video or system audio in Live mode."
        }
        mgr.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("NEXIO Live Listening")
            .setContentText("Listening to video / system audio (Tap Stop in app to end)")
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

    companion object {
        private const val CHANNEL_ID = "nexio_live_media_capture"
        private const val NOTIFICATION_ID = 4207
        private const val ACTION_STOP = "com.example.action.STOP_MEDIA_CAPTURE"

        fun start(context: Context): Result<Unit> = runCatching {
            val intent = Intent(context, NexioMediaCaptureService::class.java)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            runCatching {
                val stopIntent = Intent(context, NexioMediaCaptureService::class.java).apply {
                    action = ACTION_STOP
                }
                context.stopService(stopIntent)
            }
            runCatching { MediaCaptureConsentHolder.activeProjection?.stop() }
            MediaCaptureConsentHolder.activeProjection = null
        }
    }
}
