package com.example.modules.voice

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.view.Gravity
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.example.MainActivity
import com.example.NexioApplication
import com.example.R
import com.example.core.permissions.NexioPermissionHelper
import com.example.ui.components.OrbView
import com.example.ui.theme.NexioTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Foreground Service (`foregroundServiceType="microphone"`) hosting the floating NEXIO Orb overlay
 * via [WindowManager] and owning the Live session lifecycle so voice continues seamlessly
 * when the main app window is closed or backgrounded.
 */
class OrbOverlayService : Service() {

    private var windowManager: WindowManager? = null
    private var orbComposeView: ComposeView? = null
    private var dismissComposeView: ComposeView? = null
    private var orbParams: WindowManager.LayoutParams? = null
    private var dismissParams: WindowManager.LayoutParams? = null
    private var snapAnimator: ValueAnimator? = null

    private val overlayLifecycleOwner = OrbOverlayLifecycleOwner()
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var sizeObserverJob: Job? = null

    private var isDragging by mutableStateOf(false)
    private var isHoveringDismiss by mutableStateOf(false)
    private var orbWakeSignal by mutableStateOf(0L)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        overlayLifecycleOwner.performRestore()
        overlayLifecycleOwner.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        overlayLifecycleOwner.handleLifecycleEvent(Lifecycle.Event.ON_START)
        overlayLifecycleOwner.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)

        val app = application as? NexioApplication
        app?.orbController?.markServiceRunning(true)
        app?.voiceModule?.setOverlayServiceOwnsLive(true)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopOrbAndService(disablePref = true)
            return START_NOT_STICKY
        }

        val app = application as? NexioApplication
        if (!NexioPermissionHelper.isOverlayGranted(this)) {
            app?.orbController?.setOrbEnabled(false, "Allow Display Over Other Apps to show the floating Orb.")
            stopSelf()
            return START_NOT_STICKY
        }

        val hasMic = NexioPermissionHelper.isMicrophoneGranted(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && !hasMic) {
            app?.orbController?.setOrbEnabled(false, "Allow Microphone permission before starting the floating Orb.")
            stopSelf()
            return START_NOT_STICKY
        }

        ensureChannel()
        val notification = buildNotification()
        val foregroundStarted = runCatching {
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
        }.getOrElse {
            app?.orbController?.setOrbEnabled(false, "Microphone permission required for background Orb.")
            false
        }

        if (!foregroundStarted) {
            stopSelf()
            return START_NOT_STICKY
        }

        if (orbComposeView == null) {
            attachOverlayViews()
        }
        return START_STICKY
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachOverlayViews() {
        val wm = getSystemService(WINDOW_SERVICE) as? WindowManager ?: return
        windowManager = wm
        val app = application as? NexioApplication ?: return
        val density = resources.displayMetrics.density
        val initialSizeDp = app.orbController.state.value.orbSizeDp
        val initialPx = (initialSizeDp * density).roundToInt()

        val layoutType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val screenWidth = resources.displayMetrics.widthPixels
        val screenHeight = resources.displayMetrics.heightPixels
        val edgeMarginPx = (10 * density).roundToInt()

        val orbLp = WindowManager.LayoutParams(
            initialPx,
            initialPx,
            layoutType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (screenWidth - initialPx - edgeMarginPx).coerceAtLeast(edgeMarginPx)
            y = (screenHeight * 0.32f).roundToInt()
        }
        orbParams = orbLp

        val dismissSizePx = (64 * density).roundToInt()
        val dismissLp = WindowManager.LayoutParams(
            dismissSizePx,
            dismissSizePx,
            layoutType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = (36 * density).roundToInt()
        }
        dismissParams = dismissLp

        val dismissView = ComposeView(this).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
            overlayLifecycleOwner.attachToView(this)
            setContent {
                val themeState by app.themeController.state.collectAsState()
                NexioTheme(
                    themeMode = themeState.mode,
                    accentPreset = themeState.accent,
                ) {
                    if (isDragging) {
                        DismissTargetBadge(highlighted = isHoveringDismiss)
                    }
                }
            }
        }
        dismissComposeView = dismissView

        val orbView = ComposeView(this).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
            overlayLifecycleOwner.attachToView(this)
            setContent {
                val themeState by app.themeController.state.collectAsState()
                val voiceState by app.voiceModule.state.collectAsState()
                val orbState by app.orbController.state.collectAsState()

                NexioTheme(
                    themeMode = themeState.mode,
                    accentPreset = themeState.accent,
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(Unit) {
                                detectTapGestures(
                                    onTap = {
                                        orbWakeSignal++
                                        toggleLiveFromOrb(app)
                                    },
                                    onDoubleTap = {
                                        orbWakeSignal++
                                        openMainApp()
                                    },
                                    onLongPress = {
                                        stopOrbAndService(disablePref = true)
                                    },
                                )
                            }
                            .pointerInput(Unit) {
                                detectDragGestures(
                                    onDragStart = {
                                        snapAnimator?.cancel()
                                        orbWakeSignal++
                                        isDragging = true
                                    },
                                    onDrag = { change, dragAmount ->
                                        change.consume()
                                        val lp = orbParams ?: return@detectDragGestures
                                        val w = resources.displayMetrics.widthPixels
                                        val h = resources.displayMetrics.heightPixels
                                        lp.x = (lp.x + dragAmount.x.roundToInt())
                                            .coerceIn(0, (w - lp.width).coerceAtLeast(0))
                                        lp.y = (lp.y + dragAmount.y.roundToInt())
                                            .coerceIn(0, (h - lp.height).coerceAtLeast(0))
                                        runCatching { wm.updateViewLayout(this@apply, lp) }
                                        isHoveringDismiss = isInDismissZone(lp, w, h)
                                    },
                                    onDragEnd = {
                                        val lp = orbParams
                                        val w = resources.displayMetrics.widthPixels
                                        val h = resources.displayMetrics.heightPixels
                                        val shouldDismiss = lp != null && isInDismissZone(lp, w, h)
                                        isDragging = false
                                        isHoveringDismiss = false
                                        if (shouldDismiss) {
                                            stopOrbAndService(disablePref = true)
                                        } else if (lp != null) {
                                            snapToNearestEdge(this@apply, lp, w, edgeMarginPx)
                                        }
                                    },
                                    onDragCancel = {
                                        isDragging = false
                                        isHoveringDismiss = false
                                        val lp = orbParams ?: return@detectDragGestures
                                        val w = resources.displayMetrics.widthPixels
                                        snapToNearestEdge(this@apply, lp, w, edgeMarginPx)
                                    },
                                )
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        OrbView(
                            phase = voiceState.sessionPhase,
                            inputAmplitude = voiceState.inputAmplitude,
                            outputAmplitude = voiceState.outputAmplitude,
                            size = orbState.orbSizeDp.dp,
                            pauseAfterIdleTimeoutMs = 45_000L,
                            wakeSignal = orbWakeSignal,
                        )
                    }
                }
            }
        }
        orbComposeView = orbView

        runCatching {
            wm.addView(dismissView, dismissLp)
            wm.addView(orbView, orbLp)
        }.onFailure {
            stopOrbAndService(disablePref = true)
            return
        }

        sizeObserverJob?.cancel()
        sizeObserverJob = serviceScope.launch {
            app.orbController.state.collect { orbState ->
                val lp = orbParams ?: return@collect
                val view = orbComposeView ?: return@collect
                val targetPx = (orbState.orbSizeDp * resources.displayMetrics.density).roundToInt()
                if (lp.width != targetPx || lp.height != targetPx) {
                    val w = resources.displayMetrics.widthPixels
                    val h = resources.displayMetrics.heightPixels
                    lp.width = targetPx
                    lp.height = targetPx
                    lp.x = lp.x.coerceIn(0, (w - targetPx).coerceAtLeast(0))
                    lp.y = lp.y.coerceIn(0, (h - targetPx).coerceAtLeast(0))
                    runCatching { wm.updateViewLayout(view, lp) }
                }
            }
        }
    }

    private fun toggleLiveFromOrb(app: NexioApplication) {
        val voiceState = app.voiceModule.state.value
        if (voiceState.liveSessionActive) {
            app.voiceModule.stopLiveSession()
        } else {
            val hasMic = NexioPermissionHelper.isMicrophoneGranted(this)
            app.voiceModule.updateMicPermission(hasMic)
            if (hasMic) {
                app.voiceModule.startLiveSession()
            } else {
                openMainApp()
            }
        }
    }

    private fun openMainApp() {
        val launchIntent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        runCatching { startActivity(launchIntent) }
    }

    private fun isInDismissZone(
        lp: WindowManager.LayoutParams,
        screenWidth: Int,
        screenHeight: Int,
    ): Boolean {
        val centerX = lp.x + lp.width / 2f
        val centerY = lp.y + lp.height / 2f
        val nearHorizontalCenter = abs(centerX - screenWidth / 2f) < screenWidth * 0.16f
        val nearBottom = centerY > screenHeight * 0.78f
        return nearHorizontalCenter && nearBottom
    }

    private fun snapToNearestEdge(
        view: ComposeView,
        lp: WindowManager.LayoutParams,
        screenWidth: Int,
        marginPx: Int,
    ) {
        val centerX = lp.x + lp.width / 2
        val targetX = if (centerX < screenWidth / 2) {
            marginPx
        } else {
            (screenWidth - lp.width - marginPx).coerceAtLeast(marginPx)
        }
        snapAnimator?.cancel()
        snapAnimator = ValueAnimator.ofInt(lp.x, targetX).apply {
            duration = 200L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                lp.x = anim.animatedValue as Int
                runCatching { windowManager?.updateViewLayout(view, lp) }
            }
            start()
        }
    }

    private fun stopOrbAndService(disablePref: Boolean) {
        val app = application as? NexioApplication
        if (disablePref) {
            app?.orbController?.setOrbEnabled(false)
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        isRunning = false
        snapAnimator?.cancel()
        snapAnimator = null
        sizeObserverJob?.cancel()
        sizeObserverJob = null

        val wm = windowManager
        orbComposeView?.let { view ->
            runCatching { wm?.removeViewImmediate(view) }
        }
        dismissComposeView?.let { view ->
            runCatching { wm?.removeViewImmediate(view) }
        }
        orbComposeView = null
        dismissComposeView = null
        windowManager = null

        val app = application as? NexioApplication
        app?.orbController?.markServiceRunning(false)
        app?.voiceModule?.setOverlayServiceOwnsLive(false)

        overlayLifecycleOwner.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        overlayLifecycleOwner.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        overlayLifecycleOwner.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        overlayLifecycleOwner.clearViewModelStore()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val mgr = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "NEXIO Floating Orb",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Keeps NEXIO Floating Orb and Live voice active."
        }
        mgr.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            101,
            Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = PendingIntent.getService(
            this,
            102,
            Intent(this, OrbOverlayService::class.java).apply {
                action = ACTION_STOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("NEXIO Orb Active")
            .setContentText("Tap orb to talk · Double-tap to open NEXIO")
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(
                R.mipmap.ic_launcher,
                "Stop",
                stopIntent,
            )
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "nexio_floating_orb"
        private const val NOTIFICATION_ID = 4208
        private const val ACTION_STOP = "com.example.action.STOP_ORB_OVERLAY"

        @Volatile
        var isRunning: Boolean = false
            private set

        fun start(context: Context): Result<Unit> = runCatching {
            val intent = Intent(context, OrbOverlayService::class.java)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            runCatching {
                context.stopService(Intent(context, OrbOverlayService::class.java))
            }
        }
    }
}

@Composable
private fun DismissTargetBadge(highlighted: Boolean) {
    val bg = if (highlighted) {
        MaterialTheme.colorScheme.error.copy(alpha = 0.88f)
    } else {
        Color(0xCC0D1730)
    }
    val border = if (highlighted) {
        MaterialTheme.colorScheme.error
    } else {
        Color.White.copy(alpha = 0.45f)
    }
    Box(
        modifier = Modifier
            .size(56.dp)
            .clip(CircleShape)
            .background(bg)
            .border(1.5.dp, border, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Rounded.Close,
            contentDescription = "Drop here to close orb",
            tint = Color.White,
            modifier = Modifier.size(26.dp),
        )
    }
}

private class OrbOverlayLifecycleOwner :
    LifecycleOwner,
    SavedStateRegistryOwner,
    ViewModelStoreOwner {

    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedStateController = SavedStateRegistryController.create(this)
    private val store = ViewModelStore()

    override val lifecycle: Lifecycle
        get() = lifecycleRegistry

    override val savedStateRegistry: SavedStateRegistry
        get() = savedStateController.savedStateRegistry

    override val viewModelStore: ViewModelStore
        get() = store

    fun performRestore() {
        savedStateController.performRestore(null)
    }

    fun handleLifecycleEvent(event: Lifecycle.Event) {
        lifecycleRegistry.handleLifecycleEvent(event)
    }

    fun attachToView(view: ComposeView) {
        view.setViewTreeLifecycleOwner(this)
        view.setViewTreeSavedStateRegistryOwner(this)
        view.setViewTreeViewModelStoreOwner(this)
    }

    fun clearViewModelStore() {
        store.clear()
    }
}
