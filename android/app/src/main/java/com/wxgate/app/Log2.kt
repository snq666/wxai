package com.wxgate.app

import android.util.Log
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 内存里的滚动日志：界面下方实时显示，出问题时能直接看到发生了什么。
 */
object Log2 {

    private const val TAG = "WxGate"
    private const val MAX = 400
    private val lines = ArrayDeque<String>()
    private val fmt = SimpleDateFormat("HH:mm:ss", Locale.US)
    private val listeners = mutableListOf<() -> Unit>()

    fun add(message: String) = add("app", message)

    fun add(tag: String, message: String) {
        val line = "${fmt.format(Date())} [$tag] $message"
        synchronized(lines) {
            lines.addLast(line)
            while (lines.size > MAX) lines.removeFirst()
        }
        Log.d(TAG, line)
        val snapshot = synchronized(listeners) { listeners.toList() }
        snapshot.forEach { it() }
    }

    fun dump(): String = synchronized(lines) { lines.joinToString("\n") }

    fun onChanged(listener: () -> Unit) {
        synchronized(listeners) { listeners.add(listener) }
    }

    fun removeListener(listener: () -> Unit) {
        synchronized(listeners) { listeners.remove(listener) }
    }

    fun clear() {
        synchronized(lines) { lines.clear() }
    }
}