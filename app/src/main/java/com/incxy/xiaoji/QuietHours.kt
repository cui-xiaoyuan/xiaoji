package com.incxy.xiaoji

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import java.time.ZonedDateTime
import java.util.Locale

/** Local wall time, start inclusive, end exclusive. Equal endpoints mean all day. */
data class QuietHours(val start: Int = 22 * 60, val end: Int = 7 * 60) {
    fun contains(minute: Int): Boolean = when {
        start !in 0..1439 || end !in 0..1439 || minute !in 0..1439 -> true
        start < end -> minute in start until end
        else -> minute >= start || minute < end
    }

    fun active(now: ZonedDateTime = ZonedDateTime.now()): Boolean =
        now.year !in 2026..2099 || contains(now.hour * 60 + now.minute)

    companion object {
        fun label(minute: Int) = String.format(Locale.ROOT, "%02d:%02d", minute / 60, minute % 60)
    }
}

/** One request owns the exception. A muted stream cannot restart when quiet hours end. */
internal class TurnAudio(initiallyQuiet: Boolean) {
    @Volatile private var muted = initiallyQuiet
    fun mute() { muted = true }
    fun allowed(quiet: Boolean): Boolean {
        if (quiet) mute()
        return !muted
    }
}

internal data class VoiceInstruction(val text: String, val readAnswer: Boolean = false, val silent: Boolean = false) {
    companion object {
        private val prefix = Regex("^(请朗读|请念出来|先别念|不要朗读)[，,。！!：:、\\s]*")
        fun parse(input: String): VoiceInstruction {
            val match = prefix.find(input) ?: return VoiceInstruction(input)
            val read = match.groupValues[1].startsWith("请")
            return VoiceInstruction(input.substring(match.value.length).trim(), read, !read)
        }
    }
}

/** A minute boundary timer works while the service holds its CPU wake lock.
 * System broadcasts also cover wall-clock changes and time zone switches. */
internal class QuietMonitor(
    private val context: Context, private val settings: Settings,
    private val changed: (Boolean) -> Unit
) : BroadcastReceiver(), SharedPreferences.OnSharedPreferenceChangeListener, AutoCloseable {
    private val handler = Handler(Looper.getMainLooper())
    private var last: Boolean? = null
    private var closed = false
    private val checkTime = object : Runnable {
        override fun run() {
            if (closed) return
            handler.removeCallbacks(this)
            val quiet = settings.quietNow()
            if (last != quiet) {
                last = quiet
                changed(quiet)
            }
            handler.postDelayed(this, 60_000L - Math.floorMod(System.currentTimeMillis(),60_000L))
        }
    }

    fun start() {
        ContextCompat.registerReceiver(context, this, IntentFilter().apply {
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
            addAction(Intent.ACTION_SCREEN_ON)
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
        settings.listenQuiet(this, true)
        checkTime.run()
    }

    override fun onReceive(context: Context, intent: Intent) = checkTime.run()
    override fun onSharedPreferenceChanged(prefs: SharedPreferences, key: String?) {
        if (key == null || key.startsWith("quiet_")) checkTime.run()
    }
    override fun close() {
        closed = true
        handler.removeCallbacks(checkTime)
        settings.listenQuiet(this, false)
        context.unregisterReceiver(this)
    }
}
