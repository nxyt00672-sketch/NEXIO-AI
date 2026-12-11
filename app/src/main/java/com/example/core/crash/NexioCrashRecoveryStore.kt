package com.example.core.crash

import android.content.Context
import android.os.Build
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Local-only global crash recorder for NEXIO AI.
 * - Captures uncaught exceptions synchronously to `filesDir/nexio_last_crash.txt` (never uploaded).
 * - Redacts any API keys or bearer tokens before saving.
 * - Loads and clears the previous crash off the main thread on next launch so the UI can show
 *   a small "NEXIO recovered" card with a "Copy log" button.
 */
class NexioCrashRecoveryStore(
    private val crashFile: File,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)

    private val _recoveredCrashLog = MutableStateFlow<String?>(null)
    val recoveredCrashLog: StateFlow<String?> = _recoveredCrashLog.asStateFlow()

    @Volatile
    private var handlerInstalled = false

    fun installGlobalHandler() {
        if (handlerInstalled) return
        handlerInstalled = true
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                recordCrashSync(thread.name, throwable)
            } catch (_: Throwable) {
                // Never throw inside uncaught exception handler
            } finally {
                previousHandler?.uncaughtException(thread, throwable)
            }
        }
    }

    internal fun recordCrashSync(threadName: String, throwable: Throwable) {
        val formatted = formatCrashReport(threadName, throwable)
        crashFile.parentFile?.mkdirs()
        crashFile.writeText(formatted, Charsets.UTF_8)
    }

    fun loadLastCrashAsync() {
        scope.launch {
            val loaded = runCatching {
                if (!crashFile.exists()) return@runCatching null
                val content = crashFile.readText(Charsets.UTF_8).trim()
                runCatching { crashFile.delete() }
                content.takeIf { it.isNotEmpty() }
            }.getOrNull()
            if (loaded != null) {
                _recoveredCrashLog.value = sanitizeLog(loaded)
            }
        }
    }

    fun dismissRecoveredCrash() {
        _recoveredCrashLog.value = null
    }

    companion object {
        private const val CRASH_FILE_NAME = "nexio_last_crash.txt"
        private const val MAX_LOG_CHARS = 12_000

        private val GEMINI_KEY_REGEX = Regex("""AIza[0-9A-Za-z_-]{10,}""")
        private val HEADER_KEY_REGEX = Regex("""(?i)(x-goog-api-key|authorization|api[-_]?key)\s*[:=]\s*([^\s,;]+)""")
        private val BEARER_TOKEN_REGEX = Regex("""(?i)\b(Bearer\s+|ya29\.)[0-9A-Za-z._-]+""")

        fun create(context: Context): NexioCrashRecoveryStore {
            val file = File(context.applicationContext.filesDir, CRASH_FILE_NAME)
            return NexioCrashRecoveryStore(crashFile = file)
        }

        fun sanitizeLog(raw: String): String {
            return raw
                .replace(GEMINI_KEY_REGEX, "[REDACTED_API_KEY]")
                .replace(HEADER_KEY_REGEX) { match -> "${match.groupValues[1]}=[REDACTED]" }
                .replace(BEARER_TOKEN_REGEX, "[REDACTED_TOKEN]")
                .take(MAX_LOG_CHARS)
        }

        internal fun formatCrashReport(threadName: String, throwable: Throwable): String {
            val timestamp = runCatching {
                SimpleDateFormat("yyyy-MM-dd HH:mm:ss z", Locale.US).format(Date())
            }.getOrDefault("unknown-time")
            val stackWriter = StringWriter()
            throwable.printStackTrace(PrintWriter(stackWriter))
            val sdkInt = runCatching { Build.VERSION.SDK_INT }.getOrDefault(0)
            val header = buildString {
                appendLine("NEXIO AI Crash Report (local only)")
                appendLine("Time: $timestamp")
                appendLine("Android API: $sdkInt")
                appendLine("Thread: $threadName")
                appendLine("---")
            }
            return sanitizeLog(header + stackWriter.toString())
        }
    }
}
