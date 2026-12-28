package com.incxy.xiaoji

import android.content.Context
import android.util.Log
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.SpeechSegment
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import java.io.File

/**
 * 三个离线模型的封装：唤醒（KWS）、端点检测（VAD）、语音识别（SenseVoice）。
 *
 * 三把独立的锁：识别在后台线程跑（VAD 分段流水 / 尾段预识别）时，
 * 不能把音频线程的 VAD 和唤醒检测堵住，否则会丢音频、加大延迟。
 */
class VoiceEngine(private val context: Context) {

    companion object {
        private const val TAG = "VoiceEngine"
        const val SAMPLE_RATE = 16000
    }

    /** 一次 VAD 喂入的结果：是否有人声 + 这一帧里已经结束的语音段 */
    data class VadFrame(val hasVoice: Boolean, val segments: List<SpeechSegment>)

    private val kwsLock = Any()
    private val vadLock = Any()
    private val asrLock = Any()

    private var kws: KeywordSpotter? = null
    private var kwsStream: OnlineStream? = null
    private var isolateWakeTurns = true
    private var vad: Vad? = null
    private var asr: OfflineRecognizer? = null

    fun loadKws(threshold: Float, adaptive: Boolean = true) {
        synchronized(kwsLock) {
            releaseKwsLocked()
            val dir = AppPaths.kwsDir(context)
            val missing = AppPaths.missingKwsFiles(context)
            if (missing.isNotEmpty()) throw IllegalStateException("唤醒模型缺失：${missing.joinToString()}")

            val keywords = if (adaptive) {
                // Keep the original model directory intact across upgrades.
                File(context.cacheDir,"wake-variants.txt").apply {
                    writeText(listOf(
                        "d à f éi y ú @大肥鱼",
                        "d à f ēi y ú @大飞鱼",
                        "d à f éi y ǔ @大肥雨",
                        "d à f ēi y ǔ @大飞雨",
                        "d à f éi y ù @大肥玉",
                        "d á f éi y ú @达肥鱼"
                    ).joinToString("\n",postfix = "\n"))
                }
            } else File(dir,"keywords.txt")

            val config = KeywordSpotterConfig(
                featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
                modelConfig = OnlineModelConfig(
                    transducer = OnlineTransducerModelConfig(
                        encoder = File(dir, "encoder-epoch-12-avg-2-chunk-16-left-64.int8.onnx").absolutePath,
                        decoder = File(dir, "decoder-epoch-12-avg-2-chunk-16-left-64.onnx").absolutePath,
                        joiner = File(dir, "joiner-epoch-12-avg-2-chunk-16-left-64.int8.onnx").absolutePath
                    ),
                    tokens = File(dir, "tokens.txt").absolutePath,
                    modelType = "zipformer2",
                    numThreads = 4,
                    provider = "cpu",
                    debug = false
                ),
                keywordsFile = keywords.absolutePath,
                keywordsScore = if (adaptive) 1.85f else 1.5f,
                keywordsThreshold = if (adaptive && threshold == .15f) .12f else threshold,
                // 尾随空帧越少，唤醒判定越快；误唤醒由唤醒复核兜底
                numTrailingBlanks = if (adaptive && threshold <= .15f) 0 else 1,
                maxActivePaths = if (adaptive) 6 else 4
            )
            kws = KeywordSpotter(config = config)
            isolateWakeTurns = adaptive
            kwsStream = kws?.createStream("")
            Log.i(TAG, "KWS 加载完成，阈值=${config.keywordsThreshold}")
        }
    }

    private fun releaseKwsLocked() {
        kwsStream?.release()
        kwsStream = null
        kws?.release()
        kws = null
    }

    /** 唤醒后清空唤醒流，避免残留音频再次触发 */
    fun resetKws() {
        synchronized(kwsLock) {
            val k = kws ?: return
            val s = kwsStream ?: return
            if (isolateWakeTurns) {
                // A decoder reset may retain the preceding turn's feature frames.
                // Start a clean stream without reloading the model.
                kwsStream = k.createStream("")
                s.release()
            } else k.reset(s)
        }
    }

    /**
     * 喂一段音频给唤醒模型。
     * @return 命中的唤醒词；未命中返回 null
     */
    fun feedForWake(samples: FloatArray): String? {
        synchronized(kwsLock) {
            val k = kws ?: return null
            val s = kwsStream ?: return null
            s.acceptWaveform(samples, sampleRate = SAMPLE_RATE)
            while (k.isReady(s)) {
                k.decode(s)
                val keyword = k.getResult(s).keyword
                if (keyword.isNotBlank()) {
                    k.reset(s)
                    return keyword
                }
            }
            return null
        }
    }

    fun loadVad() {
        synchronized(vadLock) {
            releaseVadLocked()
            val file = AppPaths.vadFile(context)
            if (!file.isFile) throw IllegalStateException("VAD 模型缺失：${file.name}")
            val config = VadModelConfig(
                sileroVadModelConfig = SileroVadModelConfig(
                    model = file.absolutePath,
                    threshold = 0.5f,
                    minSilenceDuration = 0.22f,
                    minSpeechDuration = 0.2f,
                    windowSize = 512,
                    maxSpeechDuration = 20.0f
                ),
                sampleRate = SAMPLE_RATE,
                numThreads = 1,
                provider = "cpu",
                debug = false
            )
            vad = Vad(config = config)
            Log.i(TAG, "VAD 加载完成")
        }
    }

    private fun releaseVadLocked() {
        vad?.release()
        vad = null
    }

    fun resetVad() {
        synchronized(vadLock) { vad?.reset() }
    }

    /**
     * 喂一段音频给 VAD，返回这一帧是否有人声，以及已经按静音切分好的语音段。
     * 语音段用于边听边识别：用户说话中间有停顿时，前面的段可以先送去识别。
     */
    fun feedVad(samples: FloatArray): VadFrame {
        synchronized(vadLock) {
            val v = vad ?: return VadFrame(false, emptyList())
            v.acceptWaveform(samples)
            val hasVoice = v.isSpeechDetected()
            val segments = ArrayList<SpeechSegment>()
            while (!v.empty()) {
                segments.add(v.front())
                v.pop()
            }
            return VadFrame(hasVoice, segments)
        }
    }

    /** Retry a wider window only when the initial transcript missed the first syllable. */
    internal fun verifyWake(audio: FloatArray, observed:(String)->Unit = {}): String? {
        val start = (audio.size - SAMPLE_RATE * 1850 / 1000).coerceAtLeast(0)
        val padded = audio.copyOf(audio.size + SAMPLE_RATE / 5)
        val recent = recognize(if (start == 0) padded else padded.copyOfRange(start, padded.size))
        observed(recent)
        if (WakeDialogue.verified(recent)) return recent
        if (start == 0) return null
        return recognize(padded).also(observed).takeIf(WakeDialogue::verified)
    }

    fun loadAsr() {
        synchronized(asrLock) {
            releaseAsrLocked()
            val dir = AppPaths.asrDir(context)
            val missing = AppPaths.missingAsrFiles(context)
            if (missing.isNotEmpty()) throw IllegalStateException("识别模型缺失：${missing.joinToString()}")

            val config = OfflineRecognizerConfig(
                featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
                modelConfig = OfflineModelConfig(
                    senseVoice = OfflineSenseVoiceModelConfig(
                        model = File(dir, "model.int8.onnx").absolutePath,
                        language = "zh",
                        useInverseTextNormalization = true
                    ),
                    tokens = File(dir, "tokens.txt").absolutePath,
                    numThreads = 4,
                    provider = "cpu",
                    debug = false
                )
            )
            asr = OfflineRecognizer(config = config)
            Log.i(TAG, "SenseVoice 加载完成")
        }
    }

    private fun releaseAsrLocked() {
        asr?.release()
        asr = null
    }

    fun recognize(samples: FloatArray): String {
        synchronized(asrLock) {
            val engine = asr ?: throw IllegalStateException("识别模型未加载")
            val stream = engine.createStream()
            return try {
                stream.acceptWaveform(samples, sampleRate = SAMPLE_RATE)
                engine.decode(stream)
                engine.getResult(stream).text.trim()
            } finally {
                stream.release()
            }
        }
    }

    fun release() {
        synchronized(kwsLock) { releaseKwsLocked() }
        synchronized(vadLock) { releaseVadLocked() }
        synchronized(asrLock) { releaseAsrLocked() }
    }
}
