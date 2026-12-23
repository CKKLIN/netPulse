package com.netpulse.app

import android.content.Context
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

/**
 * In-memory + file-backed ring-buffer logger for diagnosing VPN, floating ball, and media issues.
 */
object AppLogger {
    private const val MAX_LINES = 500
    private const val MAX_FILE_BYTES = 256 * 1024L
    private val lock = Any()
    private val buffer = ArrayDeque<String>(MAX_LINES)
    private val timeFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    @Volatile
    private var logFile: File? = null

    fun init(context: Context) {
        val file = File(context.applicationContext.filesDir, "netpulse_diag.log")
        logFile = file
        if (file.exists() && file.length() > MAX_FILE_BYTES) {
            runCatching { file.writeText("") }
        }
    }

    fun i(tag: String, msg: String) {
        Log.i("NetPulse/$tag", msg)
        append("I", tag, msg)
    }

    fun w(tag: String, msg: String) {
        Log.w("NetPulse/$tag", msg)
        append("W", tag, msg)
    }

    fun e(tag: String, msg: String, err: Throwable? = null) {
        Log.e("NetPulse/$tag", msg, err)
        val detail = if (err != null) "$msg | ${err.javaClass.simpleName}: ${err.message}" else msg
        append("E", tag, detail)
    }

    private fun append(level: String, tag: String, msg: String) {
        val ts = synchronized(timeFormat) { timeFormat.format(Date()) }
        val line = "[$ts] [$level/$tag] $msg"
        synchronized(lock) {
            if (buffer.size >= MAX_LINES) {
                buffer.removeFirst()
            }
            buffer.addLast(line)
            logFile?.let { file ->
                runCatching {
                    file.appendText("$line\n")
                }
            }
        }
    }

    fun snapshot(): List<String> = synchronized(lock) { buffer.toList() }

    fun dumpText(): String = synchronized(lock) { buffer.joinToString("\n") }

    fun clear() {
        synchronized(lock) {
            buffer.clear()
            logFile?.let { runCatching { it.writeText("") } }
        }
    }
}
