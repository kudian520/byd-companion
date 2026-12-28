package com.bydcompanion.app

import android.util.Log

/** 极简环形日志，供界面查看与排错。 */
object AppLog {
    private const val MAX = 400
    private val buf = ArrayDeque<String>()

    @Synchronized
    fun add(s: String) {
        val line = s.replace('\n', ' ').take(400)
        synchronized(buf) {
            if (buf.size >= MAX) buf.removeFirst()
            buf.addLast(line)
        }
        Log.i("BydChargeProbe", line)
    }

    @Synchronized
    fun text(): String = synchronized(buf) { buf.joinToString("\n") }

    @Synchronized
    fun clear() = synchronized(buf) { buf.clear() }
}
