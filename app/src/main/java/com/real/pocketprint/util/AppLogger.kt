package com.real.pocketprint.util

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

object AppLogger {
    private const val MAX_LINES = 200
    private val logsList = mutableListOf<String>()
    private val _logsFlow = MutableStateFlow<List<String>>(emptyList())
    val logsFlow = _logsFlow.asStateFlow()

    @Synchronized
    fun log(tag: String, message: String) {
        val time = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())
        val entry = "[$time] $tag: $message"
        logsList.add(entry)
        if (logsList.size > MAX_LINES) {
            logsList.removeAt(0)
        }
        _logsFlow.value = logsList.toList()
    }

    @Synchronized
    fun clear() {
        logsList.clear()
        _logsFlow.value = emptyList()
    }
}
