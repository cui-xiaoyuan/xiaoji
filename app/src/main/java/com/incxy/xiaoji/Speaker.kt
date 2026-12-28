package com.incxy.xiaoji

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import java.util.Locale

/**
 * 系统 TTS 播报。只负责出声 + 播完回调，状态切换由 Service 处理。
 *
 * 支持流式分句：AI 边生成文字，这里边按句合成、按队列连续播放，
 * 第一句先出声，不用等整段回答生成完。
 *
 * 注意：targetSdk 30+ 必须在 Manifest 里声明
 * <queries><intent><action android:name="android.intent.action.TTS_SERVICE"/></intent></queries>，
 * 否则 PackageManager 看不到任何语音引擎，TextToSpeech 会一直初始化失败（表现为完全不出声）。
 */
class Speaker(context: Context) {

    companion object {
        private const val TAG = "Speaker"
        private const val READY_WAIT_MS = 1500L
        private const val STREAM_HARD_SPLIT = 42
        private const val STREAM_SOFT_SPLIT = 16
        private val STOP_CHARS = charArrayOf('。', '！', '？', '!', '?', '；', ';', '\n')
        private val SOFT_CHARS = charArrayOf('，', ',', '、')
    }

    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var ready = false
    private var starting = false
    private var rate = 1.0f
    private var enginePkg: String? = null
    private var status = "未初始化"
    private data class Pending(val text: String, val allowed: () -> Boolean, val done: (() -> Unit)?)
    private var pending: Pending? = null
    private var streamAllowed: () -> Boolean = { false }
    @Volatile private var released = false
    private var pendingTimeout: Runnable? = null
    private var currentDone: (() -> Unit)? = null
    private var currentId = ""
    private var seq = 0

    // 流式播报状态
    private var streamOwner = 0L
    private val spokenChunks = java.util.concurrent.ConcurrentHashMap<String,String>()
    @Volatile var audible = ""
        private set
    private var streamActive = false
    private var streamHasQueued = false
    private var streamSkipped = false
    private var streamLastId: String? = null
    private var streamOnDone: (() -> Unit)? = null
    private var streamFirstAudio: (() -> Unit)? = null
    private val streamDoneIds = HashSet<String>()
    private val streamBuffer = StringBuilder()
    private val streamFullText = StringBuilder()

    /** 初始化状态变化时回调（ready, 描述） */
    var onStatus: ((Boolean, String) -> Unit)? = null

    val isReady: Boolean get() = ready
    val statusText: String get() = status

    fun init(speechRate: Float) {
        rate = speechRate
        if (Looper.myLooper() == Looper.getMainLooper()) startInit() else main.post { startInit() }
    }

    private fun startInit() {
        if (starting || ready) return
        starting = true
        val candidates = engineCandidates()
        Log.i(TAG, "开始初始化 TTS，候选引擎=$candidates")
        tryEngine(candidates, 0)
    }

    /** 系统默认引擎排最前，其余从已安装的 TTS 服务里挨个尝试 */
    private fun engineCandidates(): List<String?> {
        val default = runCatching {
            Settings.Secure.getString(appContext.contentResolver, "tts_default_synth")
        }.getOrNull()
        val pkgs = runCatching {
            appContext.packageManager.queryIntentServices(
                Intent("android.intent.action.TTS_SERVICE"), 0
            ).mapNotNull { it.serviceInfo?.packageName }
        }.getOrDefault(emptyList()).distinct()

        val list = ArrayList<String?>()
        if (!default.isNullOrBlank()) {
            list.add(default)
        }
        pkgs.filter { it != default }.forEach { list.add(it) }
        if (list.isEmpty()) list.add(null)
        return list
    }

    private fun tryEngine(list: List<String?>, index: Int) {
        if (index >= list.size) {
            starting = false
            ready = false
            status = "没有可用的中文语音引擎"
            Log.e(TAG, "所有 TTS 引擎都不可用")
            publishStatus()
            flushPending()
            return
        }

        val pkg = list[index]
        Log.i(TAG, "尝试 TTS 引擎：${pkg ?: "系统默认"}")
        var failed = false
        var local: TextToSpeech? = null

        val listener = TextToSpeech.OnInitListener { code ->
            main.post {
                if (released) {
                    runCatching { local?.shutdown() }
                    return@post
                }
                if (failed) return@post
                val engine = local
                if (code == TextToSpeech.SUCCESS && engine != null && configure(engine, pkg ?: "系统默认")) {
                    tts = engine
                    enginePkg = pkg
                    ready = true
                    starting = false
                    status = "就绪（${pkg ?: "系统默认"}）"
                    Log.i(TAG, "TTS 初始化成功：$status")
                    publishStatus()
                    flushPending()
                } else {
                    Log.w(TAG, "TTS 引擎 ${pkg ?: "系统默认"} 不可用，status=$code")
                    failed = true
                    runCatching { engine?.shutdown() }
                    tryEngine(list, index + 1)
                }
            }
        }

        local = runCatching {
            if (pkg == null) TextToSpeech(appContext, listener)
            else TextToSpeech(appContext, listener, pkg)
        }.getOrNull()

        if (local == null) {
            Log.w(TAG, "TTS 引擎 ${pkg ?: "系统默认"} 创建失败")
            tryEngine(list, index + 1)
        }
    }

    private fun configure(engine: TextToSpeech, pkg: String): Boolean {
        // 小米等国产 ROM 的语音引擎会按 USAGE_ASSISTANT 把音频播到「语音助手」音量通道，
        // 该通道常被单独设为 0（与媒体音量无关），表现为引擎初始化成功、合成成功但完全没声音。
        // 这里改走 USAGE_MEDIA，跟提示音共用媒体音量，保证能听见。
        runCatching {
            engine.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
        }

        var result = runCatching { engine.setLanguage(Locale.CHINA) }
            .getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
        if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
            result = runCatching { engine.setLanguage(Locale.CHINESE) }
                .getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
        }
        val ok = result != TextToSpeech.LANG_MISSING_DATA &&
            result != TextToSpeech.LANG_NOT_SUPPORTED
        Log.i(TAG, "setLanguage($pkg) 结果=$result 可用=$ok")
        if (!ok) return false

        engine.setSpeechRate(rate)
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                if (utteranceId!=null) spokenChunks[utteranceId]?.let { audible=it }
            }
            override fun onDone(utteranceId: String?) = finish(utteranceId)
            override fun onError(utteranceId: String?) = finish(utteranceId)
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?, errorCode: Int) {
                Log.w(TAG, "播报失败 errorCode=$errorCode")
                finish(utteranceId)
            }
        })
        return true
    }

    private fun publishStatus() {
        val ok = ready
        val text = status
        main.post { onStatus?.invoke(ok, text) }
    }

    fun setRate(newRate: Float) {
        rate = newRate
        main.post { runCatching { tts?.setSpeechRate(newRate) } }
    }

    /**
     * 播报一段话。onDone 一定会回调（播完、失败、或引擎不可用都会回调，不会卡住流程）。
     */
    fun speak(text: String, allowed: () -> Boolean, onDone: (() -> Unit)? = null) {
        main.post {
            if (released || !allowed() || text.isBlank()) {
                onDone?.invoke()
                return@post
            }
            resetStreamLocked()
            if (!ready) {
                status = if (starting) "语音引擎正在初始化" else "语音引擎不可用"
                Log.w(TAG, "TTS 未就绪，等待初始化：$status")
                queuePending(text, allowed, onDone)
                startInit()
                return@post
            }
            speakNow(sanitizeForSpeech(text), allowed, onDone)
        }
    }

    // ---------- 流式播报 ----------

    /** 开始一段流式回答；onFirstAudio 在第一句真正开始合成时回调 */
    fun beginStream(allowed: () -> Boolean, owner:Long=0, onFirstAudio: (() -> Unit)? = null) {
        main.post {
            if (released || !allowed()) return@post
            resetStreamLocked()
            streamOwner = owner
            streamActive = true
            streamAllowed = allowed
            streamFirstAudio = onFirstAudio
        }
    }

    /** 追加一段文字，内部按标点自动切句并排队播放 */
    fun streamAppend(text: String, owner:Long=0) {
        main.post {
            if (streamOwner!=owner) return@post
            if (released || !streamActive || !streamAllowed()) return@post
            if (text.isBlank()) return@post
            streamFullText.append(text)
            streamBuffer.append(text)
            flushSentencesLocked(force = false)
        }
    }

    /** 流结束：把剩下的半句播掉，最后一句播完后回调 onDone */
    fun streamEnd(owner:Long=0, onDone: () -> Unit) {
        main.post {
            if (streamOwner!=owner) { onDone(); return@post }
            if (released || !streamActive || !streamAllowed()) {
                resetStreamLocked()
                onDone()
                return@post
            }
            val allowed = streamAllowed
            flushSentencesLocked(force = true)

            if (!streamHasQueued) {
                // 引擎没就绪或没有可用分句：退回整段播报
                val fallback = streamFullText.toString()
                resetStreamLocked()
                if (fallback.isBlank()) onDone() else speak(fallback, allowed, onDone)
                return@post
            }
            if (streamSkipped) {
                // 中途才就绪时，前面的句子没念到，整段重念一遍，保证内容完整
                val fallback = streamFullText.toString()
                resetStreamLocked()
                if (fallback.isBlank()) onDone() else speak(fallback, allowed, onDone)
                return@post
            }

            val lastId = streamLastId
            if (lastId == null || lastId in streamDoneIds) {
                resetStreamLocked()
                onDone()
            } else {
                streamOnDone = onDone
            }
        }
    }

    /** 用户打断：停止播报并清空回调，避免旧回答继续出声或触发旧流程 */
    fun stop() {
        if (Looper.myLooper()==Looper.getMainLooper()) clearAudio(false)
        else main.post { clearAudio(false) }
    }

    // Quiet hours interrupt audio only. Complete waiting callbacks so the service can return to idle.
    fun silence() = clearAudio(true)

    private fun clearAudio(complete: Boolean) {
        val callbacks = listOfNotNull(currentDone, streamOnDone, pending?.done)
        pendingTimeout?.let { main.removeCallbacks(it) }
        pendingTimeout = null
        pending = null
        currentDone = null
        currentId = ""
        resetStreamLocked()
        spokenChunks.clear()
        audible=""
        runCatching { tts?.stop() }
        if (complete) callbacks.forEach { it() }
    }

    private fun resetStreamLocked() {
        streamActive = false
        streamAllowed = { false }
        streamHasQueued = false
        streamSkipped = false
        streamLastId = null
        streamOnDone = null
        streamFirstAudio = null
        streamDoneIds.clear()
        streamBuffer.setLength(0)
        streamFullText.setLength(0)
    }

    private fun flushSentencesLocked(force: Boolean) {
        val text = streamBuffer.toString()
        var start = 0
        for (i in text.indices) {
            val c = text[i]
            val length = i - start + 1
            val split = c in STOP_CHARS ||
                (c in SOFT_CHARS && length >= STREAM_SOFT_SPLIT) ||
                length >= STREAM_HARD_SPLIT
            if (split) {
                val chunk = text.substring(start, i + 1).trim()
                if (chunk.isNotEmpty()) enqueueStreamChunk(chunk)
                start = i + 1
            }
        }
        val rest = text.substring(start)
        streamBuffer.setLength(0)
        streamBuffer.append(rest)
        if (force && rest.isNotBlank()) {
            enqueueStreamChunk(rest.trim())
            streamBuffer.setLength(0)
        }
    }

    private fun enqueueStreamChunk(chunk: String) {
        if (!ready) {
            // 引擎不可用时留着全文，streamEnd 再整段兜底
            streamSkipped = true
            return
        }
        val clean = sanitizeForSpeech(chunk)
        if (clean.isBlank()) return

        val id = "xiaoji-s-${seq++}"
        val mode = TextToSpeech.QUEUE_ADD
        if (released || !streamAllowed()) return
        spokenChunks[id] = clean
        val result = tts?.speak(clean, mode, null, id) ?: TextToSpeech.ERROR
        if (result == TextToSpeech.SUCCESS) {
            streamLastId = id
            if (!streamHasQueued) {
                streamHasQueued = true
                val cb = streamFirstAudio
                streamFirstAudio = null
                cb?.invoke()
            }
        } else {
            Log.w(TAG, "流式分句合成失败：$result")
        }
    }

    /** 去掉 Markdown 标记和多余符号，避免 TTS 把 "**" "#" 念出来 */
    private fun sanitizeForSpeech(text: String): String {
        var t = text
        t = t.replace(Regex("\\[([^\\]]+)]\\([^)]*\\)"), "$1")
        t = t.replace(Regex("```[\\s\\S]*?```"), " ")
        t = t.replace(Regex("[`*#_>]"), "")
        t = t.replace(Regex("\\s+"), " ")
        return t.trim()
    }

    // ---------- 内部播放 ----------

    private fun queuePending(text: String, allowed: () -> Boolean, onDone: (() -> Unit)?) {
        pending = Pending(text, allowed, onDone)
        pendingTimeout?.let { main.removeCallbacks(it) }
        val timeout = Runnable {
            pendingTimeout = null
            val p = pending ?: return@Runnable
            pending = null
            pendingTimeout = null
            if (ready) speakNow(p.text, p.allowed, p.done) else {
                Log.w(TAG, "等待 TTS 初始化超时，跳过播报")
                p.done?.invoke()
            }
        }
        pendingTimeout = timeout
        main.postDelayed(timeout, READY_WAIT_MS)
    }

    private fun flushPending() {
        pendingTimeout?.let { main.removeCallbacks(it) }
        pendingTimeout = null
        val p = pending ?: return
        pending = null
        if (ready) speakNow(p.text, p.allowed, p.done) else p.done?.invoke()
    }

    private fun speakNow(text: String, allowed: () -> Boolean, onDone: (() -> Unit)?) {
        val engine = tts
        if (engine == null || !ready || released || !allowed()) {
            onDone?.invoke()
            return
        }
        val id = "xiaoji-${seq++}"
        currentId = id
        currentDone = onDone
        engine.setSpeechRate(rate)
        spokenChunks.clear()
        spokenChunks[id] = text
        val result = engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, id)
        Log.i(TAG, "speak($id) 返回=$result")
        if (result != TextToSpeech.SUCCESS) {
            Log.w(TAG, "speak 返回失败：$result")
            finish(id)
        }
    }

    private fun finish(utteranceId: String?) {
        if (utteranceId == null || released) return
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post { finish(utteranceId) }
            return
        }
        if (spokenChunks.remove(utteranceId)==audible) audible=""
        if (streamActive && utteranceId.startsWith("xiaoji-s-")) {
            streamDoneIds.add(utteranceId)
            if (utteranceId == streamLastId) {
                val cb = streamOnDone
                if (cb != null) {
                    resetStreamLocked()
                    cb.invoke()
                }
            }
            return
        }
        if (utteranceId != currentId) return
        currentDone?.let { cb ->
            currentDone = null
            main.post { cb.invoke() }
        }
    }

    fun release() {
        released = true
        currentDone = null
        pending = null
        pendingTimeout?.let { main.removeCallbacks(it) }
        pendingTimeout = null
        main.post {
            resetStreamLocked()
            spokenChunks.clear()
        audible=""
        runCatching { tts?.stop() }
            runCatching { tts?.shutdown() }
            tts = null
            ready = false
            starting = false
        }
    }
}
