package com.incxy.xiaoji

import android.content.Context
import android.os.Looper
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.ZonedDateTime

class QuietHoursTest {
    @Test fun overnightBoundaries() {
        val hours = QuietHours()
        for (minute in 0..1439) {
            assertEquals(minute >= 1320 || minute < 420, hours.contains(minute))
        }
        assertTrue(hours.active(ZonedDateTime.parse("2026-12-17T22:00:00+08:00")))
        assertFalse(hours.active(ZonedDateTime.parse("2026-12-18T07:00:00+08:00")))
    }

    @Test fun daytimeAndAllDay() {
        assertTrue(QuietHours(600,720).contains(600))
        assertFalse(QuietHours(600,720).contains(720))
        assertTrue((0..1439).all { QuietHours(420,420).contains(it) })
    }

    @Test fun invalidClockOrSettingsFailSilent() {
        assertTrue(QuietHours(-1,0).contains(900))
        assertTrue(QuietHours().active(ZonedDateTime.parse("1970-01-01T12:00:00Z")))
    }

    @Test fun noMorningReplay() {
        val old = TurnAudio(false)
        assertTrue(old.allowed(false))
        assertFalse(old.allowed(true))
        assertFalse(old.allowed(false))
        assertFalse(TurnAudio(true).allowed(false))
        assertTrue(TurnAudio(false).allowed(false))
    }

    @Test fun explicitSpeechOnlyAtTheBeginning() {
        assertEquals(VoiceInstruction("天气如何", true), VoiceInstruction.parse("请朗读，天气如何"))
        assertEquals(VoiceInstruction("天气如何", silent = true), VoiceInstruction.parse("先别念，天气如何"))
        assertFalse(VoiceInstruction.parse("记一下，请朗读这首诗").readAnswer)
        assertFalse(VoiceInstruction.parse("不要朗读").readAnswer)
        assertFalse(VoiceInstruction.parse("下一个问题").readAnswer)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class QuietOutputTest {
    @Test fun settingsPersistAndMonitorChanges() {
        val ctx: Context = RuntimeEnvironment.getApplication()
        val settings = Settings(ctx)
        val now = ZonedDateTime.now()
        val next = (now.hour * 60 + now.minute + 60) % 1440
        settings.quietHours = QuietHours(next, (next+5) % 1440)
        val observed = mutableListOf<Boolean>()
        val monitor = QuietMonitor(ctx, settings) { observed.add(it) }
        monitor.start()
        settings.quietHours = QuietHours(0,0)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf(false,true), observed)
        assertTrue(Settings(ctx).quietNow())
        monitor.close()
    }

    @Test fun mutedSingleAndStreamCompleteWithoutStartingEngine() {
        val ctx: Context = RuntimeEnvironment.getApplication()
        val speaker = Speaker(ctx)
        var completed = 0
        var firstAudio = false
        speaker.speak("静音验证", { false }) { completed++ }
        speaker.beginStream({ false }) { firstAudio = true }
        speaker.streamAppend("不播放。")
        speaker.streamEnd { completed++ }
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(2, completed)
        assertFalse(firstAudio)
        assertEquals("未初始化",speaker.statusText)
        speaker.release()
    }
}
