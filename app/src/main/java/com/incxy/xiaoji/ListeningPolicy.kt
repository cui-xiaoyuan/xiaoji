package com.incxy.xiaoji

/** Timing decisions shared by hands-free recording and the offline tests. */
internal object ListeningPolicy {
    const val chunkMs = 20
    const val retryMs = 120L
    const val pendingPauseMs = 800L

    // During cooldown suppress triggers, but keep decoding the beginning of a retry.
    inline fun detect(now: Long, cooldownUntil: Long, decode: () -> String?): String? =
        decode()?.takeIf { now >= cooldownUntil }

    private val incomplete = Regex(
        "(?:记一下|记录一下|帮我记|帮我记录|记一笔|然后|还有|那个|嗯|呃|今天|昨天|体重|腰围|是|等于|第[0-9一二两三四五六七八九十]+组|[0-9零一二两三四五六七八九十]点)$"
    )
    private val complete = Regex("(?:[0-9零一二两三四五六七八九十百](?:公斤|斤|千克|厘米|毫升|次|分钟)|记好了|练完了|结束训练|我是谁)$")

    // Additional quiet time after the detector has released the last speech frame.
    fun endPauseMs(transcript: String?, voiceMs: Long, segments: Int): Long {
        val text = transcript.orEmpty().filter { it.isLetterOrDigit() }
        return when {
            text.isEmpty() -> pendingPauseMs
            incomplete.containsMatchIn(text) -> 1800L
            WakeDialogue.nameOnly(text) -> 380L
            EventRecall.explicit(text) -> 1250L
            segments > 1 || voiceMs >= 3000 -> 900L
            complete.containsMatchIn(text) -> 420L
            else -> 700L
        }
    }
}

internal class SpeechOnset {
    private var floor = 0.000004f
    private var until = 0L

    // Bridge the VAD start-up delay. Never use energy alone to accept speech.
    fun hold(samples: FloatArray, now: Long): Boolean {
        var power = 0f
        for (sample in samples) power += sample * sample
        power /= samples.size.coerceAtLeast(1)
        if (power > maxOf(0.000016f, floor * 6f)) until = now + 280
        floor += (power - floor) * 0.08f
        return now < until
    }
}

internal object WakeVerifier {
    private const val SAMPLE_RATE = VoiceEngine.SAMPLE_RATE

    /** Only the verification copy is trimmed. The complete command stays in the recorder. */
    fun verify(audio: FloatArray, recognize: (FloatArray) -> String, observed: (String) -> Unit = {}): String? {
        val start = (audio.size - SAMPLE_RATE * 1850 / 1000).coerceAtLeast(0)
        val padded = audio.copyOf(audio.size + SAMPLE_RATE / 5)
        val recent = recognize(if (start == 0) padded else padded.copyOfRange(start, padded.size))
        observed(recent)
        if (WakeDialogue.verified(recent)) return recent
        if (start > 0) {
            val full = recognize(padded).also(observed)
            if (WakeDialogue.verified(full)) return full
        }
        // A partial word following the wake can distort the last syllable in fast speech.
        if (audio.size < SAMPLE_RATE * 800 / 1000) return null
        val end = audio.size - SAMPLE_RATE * 160 / 1000
        val shorter = FloatArray(end - start + SAMPLE_RATE / 5)
        audio.copyInto(shorter, 0, start, end)
        return recognize(shorter).also(observed).takeIf(WakeDialogue::verified)
    }
}
