package com.example.modules.automation

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.math.max
import kotlin.math.roundToInt

enum class AccessibilityStatus(val label: String) {
    ENABLED("Enabled"),
    PERMISSION_REQUIRED("Permission Required"),
    PAUSED("Paused"),
}

enum class ScrollDirection(val label: String) {
    UP("Scroll Up"),
    DOWN("Scroll Down"),
    LEFT("Scroll Left"),
    RIGHT("Scroll Right"),
}

enum class NavigationAction(val label: String, val globalActionId: Int) {
    BACK("Back", AccessibilityService.GLOBAL_ACTION_BACK),
    HOME("Home", AccessibilityService.GLOBAL_ACTION_HOME),
    RECENTS("Recents", AccessibilityService.GLOBAL_ACTION_RECENTS),
}

data class CapturedUiNode(
    val index: Int,
    val text: String,
    val contentDescription: String,
    val className: String,
    val clickable: Boolean,
    val scrollable: Boolean,
    val boundsCenterX: Int,
    val boundsCenterY: Int,
    val isSensitivePassword: Boolean = false,
)

data class ScreenSnapshot(
    val packageName: String,
    val nodes: List<CapturedUiNode>,
    val redactionCount: Int,
    val summaryText: String,
    val timestampMillis: Long = System.currentTimeMillis(),
)

sealed interface UiActionRequest {
    data class ClickNode(val queryText: String) : UiActionRequest
    data class TapCoordinate(val x: Float, val y: Float) : UiActionRequest
    data class Scroll(val direction: ScrollDirection) : UiActionRequest
    data class Navigate(val action: NavigationAction) : UiActionRequest
    data class TypeText(val text: String) : UiActionRequest
}

data class PendingUiAction(
    val id: String = UUID.randomUUID().toString(),
    val request: UiActionRequest,
    val title: String,
    val description: String,
)

/**
 * Pure-JVM helpers for node redaction, structured context formatting, node matching,
 * and normalized scroll gesture coordinates.
 */
object AccessibilityNodeParser {

    private val SENSITIVE_KEYWORDS = listOf(
        "password",
        "passcode",
        "pin code",
        "one-time password",
        "otp",
        "cvv",
        "security code",
        "card number",
        "ssn",
    )

    fun isSensitiveField(isPassword: Boolean, hintOrLabel: String): Boolean {
        if (isPassword) return true
        val normalized = hintOrLabel.lowercase()
        return SENSITIVE_KEYWORDS.any { normalized.contains(it) }
    }

    fun formatStructuredContext(
        packageName: String,
        nodes: List<CapturedUiNode>,
        redactionCount: Int,
        maxChars: Int = 1800,
    ): String {
        val sb = StringBuilder()
        sb.appendLine("App: ${packageName.ifBlank { "unknown" }} | Elements: ${nodes.size} | Redacted: $redactionCount")
        for (node in nodes) {
            val rawLabel = when {
                node.isSensitivePassword -> "[REDACTED SECURE FIELD]"
                node.text.isNotBlank() -> node.text
                node.contentDescription.isNotBlank() -> node.contentDescription
                else -> continue
            }
            val flags = buildList {
                if (node.clickable) add("tap")
                if (node.scrollable) add("scroll")
            }.joinToString(",")
            val line = if (flags.isNotEmpty()) {
                "- $rawLabel [$flags]"
            } else {
                "- $rawLabel"
            }
            if (sb.length + line.length + 1 > maxChars) {
                sb.append("…")
                break
            }
            sb.appendLine(line)
        }
        return sb.toString().trim()
    }

    fun findBestMatchingNode(nodes: List<CapturedUiNode>, query: String): CapturedUiNode? {
        val needle = query.trim().lowercase()
        if (needle.isEmpty()) return null
        val eligible = nodes.filter { !it.isSensitivePassword }
        return eligible.firstOrNull {
            it.clickable && (it.text.equals(needle, ignoreCase = true) ||
                it.contentDescription.equals(needle, ignoreCase = true))
        } ?: eligible.firstOrNull {
            it.clickable && (it.text.contains(needle, ignoreCase = true) ||
                it.contentDescription.contains(needle, ignoreCase = true))
        } ?: eligible.firstOrNull {
            it.text.contains(needle, ignoreCase = true) ||
                it.contentDescription.contains(needle, ignoreCase = true)
        }
    }

    /**
     * Returns [startX, startY, endX, endY] swipe coordinates for the requested scroll direction.
     * Note: Scroll DOWN swipes content upward (finger moves bottom -> top) to reveal lower items.
     */
    fun buildScrollCoordinates(
        direction: ScrollDirection,
        widthPx: Int,
        heightPx: Int,
    ): FloatArray {
        val w = widthPx.coerceAtLeast(200).toFloat()
        val h = heightPx.coerceAtLeast(300).toFloat()
        val midX = w * 0.5f
        val midY = h * 0.5f
        return when (direction) {
            ScrollDirection.DOWN -> floatArrayOf(midX, h * 0.72f, midX, h * 0.28f)
            ScrollDirection.UP -> floatArrayOf(midX, h * 0.28f, midX, h * 0.72f)
            ScrollDirection.RIGHT -> floatArrayOf(w * 0.80f, midY, w * 0.20f, midY)
            ScrollDirection.LEFT -> floatArrayOf(w * 0.20f, midY, w * 0.80f, midY)
        }
    }
}

/**
 * Process-safe bridge between [NexioAccessibilityService] and [AutomationModule].
 * Supports emergency stop & isolated error handling without touching Gemini connections.
 */
object AccessibilityBridge {
    @Volatile
    private var activeService: NexioAccessibilityService? = null
    private val pausedByStop = AtomicBoolean(false)

    internal fun attach(service: NexioAccessibilityService) {
        activeService = service
        pausedByStop.set(false)
    }

    internal fun detach(service: NexioAccessibilityService) {
        if (activeService === service) {
            activeService = null
        }
    }

    fun isServiceConnected(): Boolean = activeService != null

    fun isPaused(): Boolean = pausedByStop.get()

    fun currentStatus(systemSettingEnabled: Boolean = false): AccessibilityStatus {
        val connected = activeService != null || systemSettingEnabled
        return when {
            !connected -> AccessibilityStatus.PERMISSION_REQUIRED
            pausedByStop.get() -> AccessibilityStatus.PAUSED
            else -> AccessibilityStatus.ENABLED
        }
    }

    fun emergencyStop() {
        pausedByStop.set(true)
    }

    fun resumeActions() {
        pausedByStop.set(false)
    }

    fun captureOnDemandSnapshot(): Result<ScreenSnapshot> {
        val service = activeService
            ?: return Result.failure(
                IllegalStateException("NEXIO Accessibility Service is not enabled. Enable it in Android Accessibility Settings."),
            )
        if (pausedByStop.get()) {
            return Result.failure(
                IllegalStateException("Accessibility actions are paused. Tap Resume before reading the screen."),
            )
        }
        return service.captureOnDemandSnapshotInternal()
    }

    fun executeApprovedAction(
        request: UiActionRequest,
        onResult: (Boolean, String) -> Unit,
    ) {
        val service = activeService
        if (service == null) {
            onResult(false, "Accessibility permission required. Enable NEXIO Screen Assistant in Settings.")
            return
        }
        if (pausedByStop.get()) {
            onResult(false, "Emergency stop active — action blocked until resumed.")
            return
        }
        service.executeApprovedActionInternal(request, onResult)
    }

    suspend fun executeApprovedActionSuspend(request: UiActionRequest): Pair<Boolean, String> =
        suspendCancellableCoroutine { cont ->
            executeApprovedAction(request) { ok, msg ->
                if (cont.isActive) {
                    cont.resume(ok to msg)
                }
            }
        }

    fun captureScreenJpeg(
        maxDimensionPx: Int = 768,
        quality: Int = 72,
        onResult: (Result<ByteArray>) -> Unit,
    ) {
        val service = activeService
        if (service == null) {
            onResult(Result.failure(IllegalStateException("NEXIO Accessibility Service is not enabled.")))
            return
        }
        if (pausedByStop.get()) {
            onResult(Result.failure(IllegalStateException("Emergency stop active — screen capture paused.")))
            return
        }
        service.captureScreenJpegInternal(
            maxDimensionPx = maxDimensionPx,
            quality = quality,
            onResult = onResult,
        )
    }

    suspend fun captureScreenJpegSuspend(
        maxDimensionPx: Int = 768,
        quality: Int = 72,
    ): Result<ByteArray> = suspendCancellableCoroutine { cont ->
        captureScreenJpeg(maxDimensionPx, quality) { res ->
            if (cont.isActive) {
                cont.resume(res)
            }
        }
    }
}

/**
 * Permission-gated on-demand Android Accessibility Service for NEXIO AI.
 * Performs ZERO background UI polling; inspects `rootInActiveWindow` only on explicit user demand
 * or user-confirmed action execution, filtering sensitive password fields automatically.
 */
class NexioAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        AccessibilityBridge.attach(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Deliberately lightweight: no continuous tree scraping in the background to save battery/thermal budget.
    }

    override fun onInterrupt() {
        AccessibilityBridge.emergencyStop()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        AccessibilityBridge.detach(this)
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        AccessibilityBridge.detach(this)
        super.onDestroy()
    }

    internal fun captureOnDemandSnapshotInternal(): Result<ScreenSnapshot> = runCatching {
        val root = rootInActiveWindow
            ?: error("No active window available right now. Open a screen and try again.")
        val pkgName = root.packageName?.toString().orEmpty()
        val captured = ArrayList<CapturedUiNode>(MAX_CAPTURED_NODES)
        var redactions = 0

        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > MAX_TREE_DEPTH || captured.size >= MAX_CAPTURED_NODES) return
            val labelHint = buildString {
                node.contentDescription?.let { append(it).append(' ') }
                node.viewIdResourceName?.let { append(it) }
            }
            val sensitive = AccessibilityNodeParser.isSensitiveField(node.isPassword, labelHint)
            if (sensitive) {
                redactions++
            }
            val rawText = if (sensitive) "" else node.text?.toString()?.trim().orEmpty()
            val rawDesc = if (sensitive) "" else node.contentDescription?.toString()?.trim().orEmpty()
            val rect = Rect()
            node.getBoundsInScreen(rect)

            if (sensitive || rawText.isNotEmpty() || rawDesc.isNotEmpty() || node.isClickable || node.isScrollable) {
                if (sensitive || rawText.isNotEmpty() || rawDesc.isNotEmpty()) {
                    captured.add(
                        CapturedUiNode(
                            index = captured.size,
                            text = rawText,
                            contentDescription = rawDesc,
                            className = node.className?.toString().orEmpty(),
                            clickable = node.isClickable,
                            scrollable = node.isScrollable,
                            boundsCenterX = rect.centerX(),
                            boundsCenterY = rect.centerY(),
                            isSensitivePassword = sensitive,
                        ),
                    )
                }
            }

            val count = node.childCount
            for (i in 0 until count) {
                if (captured.size >= MAX_CAPTURED_NODES) break
                val child = runCatching { node.getChild(i) }.getOrNull()
                if (child != null) {
                    walk(child, depth + 1)
                }
            }
        }

        walk(root, 0)
        val summary = AccessibilityNodeParser.formatStructuredContext(
            packageName = pkgName,
            nodes = captured,
            redactionCount = redactions,
        )
        ScreenSnapshot(
            packageName = pkgName,
            nodes = captured,
            redactionCount = redactions,
            summaryText = summary,
        )
    }

    internal fun executeApprovedActionInternal(
        request: UiActionRequest,
        onResult: (Boolean, String) -> Unit,
    ) {
        runCatching {
            when (request) {
                is UiActionRequest.Navigate -> {
                    val ok = performGlobalAction(request.action.globalActionId)
                    onResult(
                        ok,
                        if (ok) "Executed ${request.action.label}." else "Unable to run ${request.action.label}.",
                    )
                }

                is UiActionRequest.TapCoordinate -> {
                    dispatchTapStroke(request.x, request.y) { ok ->
                        onResult(
                            ok,
                            if (ok) "Tapped (${request.x.toInt()}, ${request.y.toInt()})." else "Tap gesture was cancelled.",
                        )
                    }
                }

                is UiActionRequest.Scroll -> {
                    val metrics = resources.displayMetrics
                    val coords = AccessibilityNodeParser.buildScrollCoordinates(
                        direction = request.direction,
                        widthPx = metrics.widthPixels,
                        heightPx = metrics.heightPixels,
                    )
                    dispatchSwipeStroke(coords[0], coords[1], coords[2], coords[3]) { ok ->
                        onResult(
                            ok,
                            if (ok) "Executed ${request.direction.label}." else "${request.direction.label} was cancelled.",
                        )
                    }
                }

                is UiActionRequest.ClickNode -> {
                    val root = rootInActiveWindow
                    if (root == null) {
                        onResult(false, "No active window available to inspect for \"${request.queryText}\".")
                        return@runCatching
                    }
                    val targetNode = findLiveNodeMatching(root, request.queryText.trim(), 0)
                    if (targetNode == null) {
                        onResult(false, "No matching non-sensitive element found for \"${request.queryText}\".")
                        return@runCatching
                    }
                    var clickableNode: AccessibilityNodeInfo? = targetNode
                    while (clickableNode != null && !clickableNode.isClickable) {
                        clickableNode = runCatching { clickableNode.parent }.getOrNull()
                    }
                    val performedDirect = clickableNode?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
                    if (performedDirect) {
                        onResult(true, "Clicked \"${request.queryText}\".")
                    } else {
                        val rect = Rect()
                        targetNode.getBoundsInScreen(rect)
                        if (rect.width() > 0 && rect.height() > 0) {
                            dispatchTapStroke(rect.centerX().toFloat(), rect.centerY().toFloat()) { ok ->
                                onResult(
                                    ok,
                                    if (ok) "Tapped \"${request.queryText}\"." else "Tap on \"${request.queryText}\" was cancelled.",
                                )
                            }
                        } else {
                            onResult(false, "Target \"${request.queryText}\" is not currently clickable.")
                        }
                    }
                }

                is UiActionRequest.TypeText -> {
                    val textToType = request.text
                    if (textToType.isEmpty()) {
                        onResult(false, "Nothing to type.")
                        return@runCatching
                    }
                    val root = rootInActiveWindow
                    if (root == null) {
                        onResult(false, "No active window available to type text.")
                        return@runCatching
                    }
                    val editable = findEditableNonSensitiveNode(root)
                    if (editable == null) {
                        onResult(false, "No non-sensitive editable text field found on screen.")
                        return@runCatching
                    }
                    val labelHint = "${editable.contentDescription ?: ""} ${editable.viewIdResourceName ?: ""} ${safeHintText(editable)}"
                    if (AccessibilityNodeParser.isSensitiveField(editable.isPassword, labelHint)) {
                        onResult(false, "Refused typing into a password or sensitive field for safety.")
                        return@runCatching
                    }
                    editable.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                    val args = Bundle().apply {
                        putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, textToType)
                    }
                    val typed = editable.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                    onResult(
                        typed,
                        if (typed) "Typed text into active field." else "Field did not accept accessibility text input.",
                    )
                }
            }
        }.onFailure { err ->
            onResult(false, err.message ?: "Accessibility action failed safely.")
        }
    }

    internal fun captureScreenJpegInternal(
        maxDimensionPx: Int = 768,
        quality: Int = 72,
        onResult: (Result<ByteArray>) -> Unit,
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            onResult(Result.failure(UnsupportedOperationException("Screen Look screenshots require Android 11 or newer.")))
            return
        }
        runCatching {
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                mainExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        val buffer = screenshot.hardwareBuffer
                        val colorSpace = screenshot.colorSpace
                        var hwBitmap: Bitmap? = null
                        var softBitmap: Bitmap? = null
                        var scaledBitmap: Bitmap? = null
                        try {
                            hwBitmap = Bitmap.wrapHardwareBuffer(buffer, colorSpace)
                            if (hwBitmap == null) {
                                onResult(Result.failure(IllegalStateException("Empty hardware screenshot.")))
                                return
                            }
                            softBitmap = hwBitmap.copy(Bitmap.Config.ARGB_8888, false)
                            if (softBitmap == null) {
                                onResult(Result.failure(IllegalStateException("Unable to copy screenshot bitmap.")))
                                return
                            }
                            val maxEdge = max(softBitmap.width, softBitmap.height)
                            val targetBitmap = if (maxEdge > maxDimensionPx && maxEdge > 0) {
                                val scale = maxDimensionPx.toFloat() / maxEdge.toFloat()
                                val targetW = (softBitmap.width * scale).roundToInt().coerceAtLeast(1)
                                val targetH = (softBitmap.height * scale).roundToInt().coerceAtLeast(1)
                                Bitmap.createScaledBitmap(softBitmap, targetW, targetH, true).also {
                                    scaledBitmap = it
                                }
                            } else {
                                softBitmap
                            }
                            val baos = ByteArrayOutputStream()
                            targetBitmap.compress(Bitmap.CompressFormat.JPEG, quality.coerceIn(40, 90), baos)
                            onResult(Result.success(baos.toByteArray()))
                        } catch (t: Throwable) {
                            onResult(Result.failure(t))
                        } finally {
                            runCatching { buffer.close() }
                            runCatching { scaledBitmap?.takeIf { it !== softBitmap }?.recycle() }
                            runCatching { softBitmap?.recycle() }
                            runCatching { hwBitmap?.recycle() }
                        }
                    }

                    override fun onFailure(errorCode: Int) {
                        onResult(Result.failure(IllegalStateException("Accessibility screenshot error ($errorCode).")))
                    }
                },
            )
        }.onFailure { err ->
            onResult(Result.failure(err))
        }
    }

    private fun findEditableNonSensitiveNode(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val focused = runCatching { root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }.getOrNull()
        if (focused != null && focused.isEditable && !focused.isPassword) {
            return focused
        }
        fun walk(node: AccessibilityNodeInfo?, depth: Int): AccessibilityNodeInfo? {
            if (node == null || depth > MAX_TREE_DEPTH) return null
            val hint = "${node.contentDescription ?: ""} ${node.viewIdResourceName ?: ""} ${safeHintText(node)}"
            if (node.isEditable && !AccessibilityNodeParser.isSensitiveField(node.isPassword, hint)) {
                return node
            }
            for (i in 0 until node.childCount) {
                val child = runCatching { node.getChild(i) }.getOrNull()
                val found = walk(child, depth + 1)
                if (found != null) return found
            }
            return null
        }
        return walk(root, 0)
    }

    private fun safeHintText(node: AccessibilityNodeInfo): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            node.hintText?.toString().orEmpty()
        } else {
            ""
        }

    private fun findLiveNodeMatching(
        node: AccessibilityNodeInfo?,
        query: String,
        depth: Int,
    ): AccessibilityNodeInfo? {
        if (node == null || depth > MAX_TREE_DEPTH || query.isEmpty()) return null
        val labelHint = "${node.contentDescription ?: ""} ${node.viewIdResourceName ?: ""}"
        if (!AccessibilityNodeParser.isSensitiveField(node.isPassword, labelHint)) {
            val txt = node.text?.toString()?.trim().orEmpty()
            val desc = node.contentDescription?.toString()?.trim().orEmpty()
            if (txt.contains(query, ignoreCase = true) || desc.contains(query, ignoreCase = true)) {
                return node
            }
        }
        for (i in 0 until node.childCount) {
            val child = runCatching { node.getChild(i) }.getOrNull()
            val found = findLiveNodeMatching(child, query, depth + 1)
            if (found != null) return found
        }
        return null
    }

    private fun dispatchTapStroke(x: Float, y: Float, onComplete: (Boolean) -> Unit) {
        val safeX = x.coerceAtLeast(1f)
        val safeY = y.coerceAtLeast(1f)
        val path = Path().apply { moveTo(safeX, safeY) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 70L))
            .build()
        val accepted = dispatchGesture(
            gesture,
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    onComplete(true)
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    onComplete(false)
                }
            },
            null,
        )
        if (!accepted) {
            onComplete(false)
        }
    }

    private fun dispatchSwipeStroke(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        onComplete: (Boolean) -> Unit,
    ) {
        val path = Path().apply {
            moveTo(startX.coerceAtLeast(1f), startY.coerceAtLeast(1f))
            lineTo(endX.coerceAtLeast(1f), endY.coerceAtLeast(1f))
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 260L))
            .build()
        val accepted = dispatchGesture(
            gesture,
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    onComplete(true)
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    onComplete(false)
                }
            },
            null,
        )
        if (!accepted) {
            onComplete(false)
        }
    }

    private companion object {
        const val MAX_TREE_DEPTH = 16
        const val MAX_CAPTURED_NODES = 80
    }
}
