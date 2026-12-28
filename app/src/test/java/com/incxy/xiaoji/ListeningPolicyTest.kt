package com.incxy.xiaoji

import org.junit.Assert.*
import org.junit.Test

class ListeningPolicyTest {
    @Test fun resumedSpeechDelaysCueAndEndpointWithoutHangingInNoise() {
        val guard = SpeechOnset()
        fun feed(ms: Long, volume: Float) = guard.hold(FloatArray(320) { volume }, ms)
        for (ms in 0L..320L step 20) assertFalse(feed(ms, 0.001f))
        assertTrue(feed(340, 0.025f))
        assertTrue(feed(400, 0.001f))
        assertTrue(feed(540, 0.001f))
        assertFalse(feed(700, 0.001f))
        for (ms in 720L..1800L step 20) feed(ms, 0.04f)
        assertFalse(feed(1820, 0.04f))
    }

    @Test fun waitsForMissingDetailsButEndsCompleteMeasurementsQuickly() {
        fun pause(text: String?) = ListeningPolicy.endPauseMs(text, 900, 1)
        for (t in listOf("大肥鱼，帮我记一下。", "今天体重是", "然后，", "第一组", "六十五点")) {
            assertTrue(t, pause(t) >= 1200)
        }
        assertTrue(pause("今天体重六十五公斤。") <= 450)
        assertTrue(pause(null) >= 700)
        assertTrue(ListeningPolicy.endPauseMs("今天做了训练", 4100, 2) >= 850)
    }

    @Test fun fastLinkedWakeRetriesWithoutThePartialCommand() {
        // The same synthetic clip decodes differently when the next word is cut mid-syllable.
        val clip = FloatArray(17920)
        val result = WakeVerifier.verify(clip, { audio ->
            if (audio.size == 18560) "大肥鱼帮我。" else "大肥驴帮我进。"
        })
        assertEquals("大肥鱼帮我。", result)
        assertNull(WakeVerifier.verify(clip, { "大飞机" }))
        var calls = 0
        assertNotNull(WakeVerifier.verify(clip, { calls++; "大肥鱼" }))
        assertEquals(1, calls)
    }

    @Test fun repeatedWakeKeepsFirstSyllable() {
        val heard = mutableListOf<Int>()
        for (ms in 0..220 step ListeningPolicy.chunkMs) {
            val result = ListeningPolicy.detect(ms.toLong(), ListeningPolicy.retryMs) {
                heard.add(ms)
                if (ms == 0 || ms == 220) "大肥鱼" else null
            }
            if (ms < 120) assertNull(result)
            if (ms == 220) assertEquals("大肥鱼", result)
        }
        assertEquals((0..220 step 20).toList(), heard)
    }
}
