package com.aethermesh.app.util

import android.content.Context
import android.util.Log
import androidx.compose.runtime.Immutable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

@Immutable
data class ErrorLogEntry(
    val timestampMs: Long,
    val level: String,
    val tag: String,
    val message: String
) {
    fun formattedLine(): String {
        val ts = TIME_FMT.format(Instant.ofEpochMilli(timestampMs).atZone(ZoneId.systemDefault()))
        return "[$ts] $level/$tag: $message"
    }

    companion object {
        private val TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss", Locale.US)
    }
}

/**
 * Privacy-safe offline ring-buffer error and crash logger.
 * Coalesces rapid duplicate warnings and debounces disk writes to avoid I/O churn.
 */
object ErrorLogStore {
    private const val FILE_NAME = "aether_error_log.json"
    private const val MAX_ENTRIES = 80
    private const val DUPLICATE_WINDOW_MS = 10_000L
    private const val PERSIST_DEBOUNCE_MS = 750L

    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val fileLock = Any()
    private val recentEventTimestamps = ConcurrentHashMap<String, Long>()

    @Volatile
    private var logFile: File? = null

    @Volatile
    private var crashHandlerInstalled = false

    @Volatile
    private var persistJob: Job? = null

    private val _entries = MutableStateFlow<List<ErrorLogEntry>>(emptyList())
    val entries: StateFlow<List<ErrorLogEntry>> = _entries.asStateFlow()

    fun init(context: Context) {
        val appCtx = context.applicationContext ?: context
        val target = File(appCtx.filesDir, FILE_NAME)
        if (logFile == null) {
            logFile = target
            ioScope.launch {
                val loaded = loadFromDisk(target)
                if (loaded.isNotEmpty()) {
                    _entries.update { current ->
                        (loaded + current).distinctBy { "${it.timestampMs}:${it.tag}:${it.message}" }.takeLast(MAX_ENTRIES)
                    }
                }
            }
        }
        installCrashHandler(appCtx)
    }

    private fun installCrashHandler(context: Context) {
        if (crashHandlerInstalled) return
        synchronized(fileLock) {
            if (crashHandlerInstalled) return
            val previous = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                runCatching {
                    val topFrame = throwable.stackTrace.firstOrNull()?.let { "${it.className.substringAfterLast('.')}:${it.lineNumber}" }.orEmpty()
                    val summary = "${throwable::class.java.simpleName} on ${thread.name}: ${throwable.message ?: "no-msg"} ($topFrame)"
                    recordSync(context, "CRASH", "Uncaught", summary)
                }
                previous?.uncaughtException(thread, throwable)
            }
            crashHandlerInstalled = true
        }
    }

    fun recordError(tag: String, message: String, throwable: Throwable? = null) {
        record("ERROR", tag, formatWithThrowable(message, throwable))
    }

    fun recordWarn(tag: String, message: String, throwable: Throwable? = null) {
        record("WARN", tag, formatWithThrowable(message, throwable))
    }

    fun record(level: String, tag: String, message: String) {
        val cleanLevel = level.take(8)
        val cleanTag = sanitize(tag, 32)
        val cleanMsg = sanitize(message, 260)
        val now = System.currentTimeMillis()
        if (cleanLevel != "CRASH") {
            val dedupKey = "$cleanLevel|$cleanTag|$cleanMsg"
            val lastSeen = recentEventTimestamps[dedupKey]
            if (lastSeen != null && (now - lastSeen) < DUPLICATE_WINDOW_MS) {
                return
            }
            recentEventTimestamps[dedupKey] = now
            if (recentEventTimestamps.size > 64) {
                recentEventTimestamps.entries.removeIf { (now - it.value) > DUPLICATE_WINDOW_MS }
            }
        }
        val entry = ErrorLogEntry(
            timestampMs = now,
            level = cleanLevel,
            tag = cleanTag,
            message = cleanMsg
        )
        _entries.update { current -> (current + entry).takeLast(MAX_ENTRIES) }
        schedulePersist()
    }

    private fun schedulePersist() {
        val target = logFile ?: return
        persistJob?.cancel()
        persistJob = ioScope.launch {
            delay(PERSIST_DEBOUNCE_MS)
            persistToDisk(target, _entries.value)
        }
    }

    private fun recordSync(context: Context, level: String, tag: String, message: String) {
        val entry = ErrorLogEntry(
            timestampMs = System.currentTimeMillis(),
            level = level.take(8),
            tag = sanitize(tag, 32),
            message = sanitize(message, 260)
        )
        _entries.update { current -> (current + entry).takeLast(MAX_ENTRIES) }
        val target = logFile ?: File(context.filesDir, FILE_NAME)
        persistToDisk(target, _entries.value)
    }

    fun clear() {
        persistJob?.cancel()
        recentEventTimestamps.clear()
        _entries.value = emptyList()
        val target = logFile ?: return
        ioScope.launch {
            synchronized(fileLock) {
                runCatching { if (target.exists()) target.delete() }
            }
        }
    }

    fun exportText(): String {
        val list = _entries.value
        if (list.isEmpty()) return ""
        return list.joinToString("\n") { it.formattedLine() }
    }

    private fun formatWithThrowable(message: String, throwable: Throwable?): String {
        return if (throwable == null) {
            message
        } else {
            val detail = "${throwable::class.java.simpleName}: ${throwable.message.orEmpty()}"
            "$message | $detail"
        }
    }

    internal fun sanitize(raw: String, maxLen: Int): String {
        val clean = raw
            .replace(Regex("[\\r\\n\\t]+"), " ")
            .replace(Regex("(?i)(pass(?:phrase)?|token|key|bearer)\\s*[:=]\\s*\\S+"), "$1=[REDACTED]")
            .trim()
        return clean.take(maxLen)
    }

    private fun loadFromDisk(file: File): List<ErrorLogEntry> {
        synchronized(fileLock) {
            if (!file.exists()) return emptyList()
            return runCatching {
                val arr = JSONArray(file.readText(Charsets.UTF_8))
                buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        add(
                            ErrorLogEntry(
                                timestampMs = o.optLong("ts", 0L),
                                level = o.optString("lvl", "WARN"),
                                tag = o.optString("tag", "App"),
                                message = o.optString("msg", "")
                            )
                        )
                    }
                }.takeLast(MAX_ENTRIES)
            }.getOrElse { err ->
                Log.w("ErrorLogStore", "Failed reading log: ${err.message}")
                emptyList()
            }
        }
    }

    private fun persistToDisk(file: File, snapshot: List<ErrorLogEntry>) {
        synchronized(fileLock) {
            runCatching {
                val arr = JSONArray()
                snapshot.takeLast(MAX_ENTRIES).forEach { e ->
                    arr.put(
                        JSONObject().apply {
                            put("ts", e.timestampMs)
                            put("lvl", e.level)
                            put("tag", e.tag)
                            put("msg", e.message)
                        }
                    )
                }
                file.writeText(arr.toString(), Charsets.UTF_8)
            }.onFailure { err ->
                Log.w("ErrorLogStore", "Failed writing log: ${err.message}")
            }
        }
    }
}
