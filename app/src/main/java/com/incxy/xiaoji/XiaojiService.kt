package com.incxy.xiaoji

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.audiofx.AcousticEchoCanceler
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.ToneGenerator
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.widget.Toast
import androidx.core.app.NotificationCompat
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.sqrt

/**
 * 常驻语音服务：
 * 录音线程一直跑，待命时把音频喂给唤醒模型；唤醒后立刻开始收音（复核放到后台），
 * 聆听时一边 VAD 分段、一边把已说完的段送识别，说完后只补最后一段。
 * 回答走 AI 流式输出，边生成边分句播报，播报中还能被唤醒词打断。
 */
class XiaojiService : Service() {

    companion object {
        private const val TAG = "XiaojiService"
        const val ACTION_START = "com.incxy.xiaoji.action.START"
        const val ACTION_STOP = "com.incxy.xiaoji.action.STOP"
        const val ACTION_TEST_WAKE = "com.incxy.xiaoji.action.TEST_WAKE"
        const val ACTION_INTERRUPT = "com.incxy.xiaoji.action.INTERRUPT"
        const val ACTION_TEST_SPEAK = "com.incxy.xiaoji.action.TEST_SPEAK"

        private const val CHANNEL_MAIN = "xiaoji_silent_status"
        private const val NOTIF_ID = 1001
        private const val ALERT_NOTIF_ID = 1002

        private const val SPECULATIVE_SILENCE_MS = 220L // 刚一停顿就先把尾段送去识别
        private const val LISTEN_TIMEOUT_MS = 8000L   // 唤醒后一直没开口算超时
        private const val MAX_UTTERANCE_MS = 25_000L
        private const val MIN_UTTERANCE_SAMPLES = 8000 // 0.5 秒

        private const val WAKE_BUFFER_SECONDS = 2.7f   // 待命时在内存保留最近 2.7 秒
        private const val WAKE_VERIFY_MS = 2700L       // 保留慢速唤醒的首音节
        private const val WAKE_REJECT_COOLDOWN_MS = ListeningPolicy.retryMs
        private const val WAKE_PREROLL_MS = 1000L       // 唤醒检测有延迟，回头补一小段
        private const val INTERJECT_PREROLL_MS = 250L  // 打断播报时短一点，避开 TTS 尾音
        private const val MIN_VOICE_MS = 150L          // 至少听到一点人声才允许端点，防 TTS 尾音误判
        private const val IDLE_COOLDOWN_MS = 400L

        private val SENTENCE_STOP = charArrayOf('。', '！', '？', '!', '?', '；', ';', '\n')
        private val SENTENCE_SOFT = charArrayOf('，', ',', '、')

        fun start(context: Context) {
            val intent = Intent(context, XiaojiService::class.java).setAction(ACTION_START)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, XiaojiService::class.java))
        }
    }

    private enum class Mode { IDLE, LISTENING, THINKING, SPEAKING }

    /** 一轮对话的上下文与耗时打点 */
    private val dialogue=RecentDialogue()
    private val appVersion by lazy { packageManager.getPackageInfo(packageName,0).versionName }
    private fun trace(kind:String, group:String?=null)=WakeTrace(kind,group) { log,first ->
        WakeHistory.write(applicationContext,log,first)
    }
    private class Turn(val id: Long, val audio: TurnAudio) {
        @Volatile var confirmed = false
        @Volatile var heardQuestion = false
        var wakePrefix: FloatArray? = null
        @Volatile var acknowledged = false
        @Volatile var manual = false
        var onset = SpeechOnset()
        var readAnswer = false
        var followUp = false
        var group:String?=null
        @Volatile var trace:WakeTrace?=null
        val requests = TurnRequests()
        val inspecting = AtomicBoolean(false)
        var monitorStarted = false
        var voicedSince = 0L
        var nextInspection = 0L
        var interruption = ""
        var readOnly = false
        @Volatile var publicQuestion = false
        var webTopic:String? = null
        var preRollSize = 0
        var rule:Pair<String,String>? = null
        var input=""
        var history = emptyList<Pair<String,String>>()
        var lookup: Lookup? = null
        var finding: Finding? = null
        var editPrompt: Pair<VoiceRecord,Edit>? = null
        var reminderPrompt: MissingTime? = null
        val createdAt = SystemClock.elapsedRealtime()
        @Volatile var cancelled = false
        var endpointAt = 0L
        var asrDoneAt = 0L
        var searchDoneAt = 0L
        var firstTokenAt = 0L
        var firstAudioAt = 0L
        val segLock = Any()
        val segTexts = ArrayList<Pair<Long, String>>()
        @Volatile var pauseMs = ListeningPolicy.pendingPauseMs
        var segFailures = 0
        var lastSegEnd = 0L
        @Volatile var specJob: SpecJob? = null
        @Volatile var specArmed = true
    }

    private class SpecJob(val endSample: Long, val future: Future<String?>)

    private lateinit var settings: Settings
    private val overlay by lazy { WakeOverlay(this) }
    private lateinit var quietMonitor: QuietMonitor
    private lateinit var engine: VoiceEngine
    private lateinit var speaker: Speaker
    private lateinit var store: RecordStore
    private lateinit var vectors: VectorIndex
    private lateinit var notifManager: NotificationManager
    private val main = Handler(Looper.getMainLooper())

    // 分段识别和尾段识别都排在这一条队列上；网络检索、轮次收尾走 io 线程池
    private val asrExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "xiaoji-asr")
    }
    private val ioExecutor = Executors.newCachedThreadPool { r ->
        Thread(r, "xiaoji-io")
    }

    private var tone: ToneGenerator? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var echo:AcousticEchoCanceler? = null
    private var audioRecord: AudioRecord? = null
    private var recordThread: Thread? = null
    private var initThread: Thread? = null

    @Volatile private var running = false
    @Volatile private var initialized = false
    @Volatile private var initStarted = false
    @Volatile private var mode = Mode.IDLE
    @Volatile private var asrReady = false

    // 当前轮次
    private val turnSeq = AtomicLong(0)
    @Volatile private var currentTurn: Turn? = null

    // 聆听状态
    private val collected = ArrayList<FloatArray>()
    @Volatile private var collectedSamples = 0
    @Volatile private var listenStartAt = 0L
    @Volatile private var lastVoiceAt = 0L
    @Volatile private var speechStarted = false
    @Volatile private var freshVoice = false
    @Volatile private var voiceMs = 0L
    @Volatile private var listeningStarted = false
    @Volatile private var mutedUntil = 0L

    // 待命时的滚动缓冲，用于唤醒后补录和复核
    private val wakeBuf = ArrayDeque<FloatArray>()
    private var wakeBufSamples = 0
    private val wakeBufLock = Any()
    @Volatile private var kwsCooldownUntil = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        settings = Settings(this)
        appVersion
        LocalMemory.refresh(this)
        engine = VoiceEngine(this)
        store = RecordStore(this)
        vectors = VectorIndex(this)
        speaker = Speaker(this)
        notifManager = getSystemService(NotificationManager::class.java)
        createChannels()
        speaker.onStatus = { ok, text ->
            Log.i(TAG, "语音引擎状态：$ok $text")
            AssistantBus.update { it.copy(ttsReady = ok, ttsStatus = text) }
        }
        speaker.init(settings.ttsRate)
        tone = runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 80) }.getOrNull()
        running = true
        quietMonitor = QuietMonitor(this,settings) { quiet ->
            if (quiet) {
                currentTurn?.audio?.mute()
                runCatching { tone?.stopTone() }
                speaker.silence()
                runCatching { notifManager.cancel(ALERT_NOTIF_ID) }
            }
        }
        quietMonitor.start()
        Reminders.onDue = reminderListener
        settings.serviceRunning = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_INTERRUPT -> {
                currentTurn?.let { if (mode==Mode.THINKING || mode==Mode.SPEAKING) stopAnswer(it,"点击停止") }
                return START_STICKY
            }
            ACTION_TEST_WAKE -> {
                main.post {
                    if (running && initialized && mode == Mode.IDLE) {
                        beginTurn("点击说话", interject = false, manual = true)
                    }
                }
            }
            ACTION_TEST_SPEAK -> {
                if (running) {
                    main.post { testSpeak() }
                }
            }
        }

        val notifText = if (initialized) {
            AssistantBus.state.value.hint
        } else {
            "正在启动…"
        }
        startForeground(NOTIF_ID, buildNotification(if (settings.quietNow()) "语音助手运行中" else notifText))

        val needInit = !initialized
        if (needInit) {
            AssistantBus.update {
                it.copy(phase = Phase.LOADING, hint = "正在加载模型…", error = null)
            }
        }

        val powerManager = getSystemService(PowerManager::class.java)
        if (wakeLock == null || !wakeLock!!.isHeld) {
            wakeLock = powerManager.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK, "xiaoji:engine"
            ).apply { setReferenceCounted(false); acquire() }
        }

        if (needInit) {
            initThread = Thread { initEngine() }.also { it.start() }
        }
        return START_STICKY
    }

    private fun initEngine() {
        if (initStarted || initialized) return
        initStarted = true
        try {
            if (AppPaths.missingKwsFiles(this).isNotEmpty()) {
                fail("唤醒模型未安装：请把模型放到 ${AppPaths.kwsDir(this)}")
                return
            }
            if (AppPaths.missingVadFiles(this).isNotEmpty()) {
                fail("VAD 模型未安装：请把模型放到 ${AppPaths.modelsDir(this)}/vad/")
                return
            }

            engine.loadKws(settings.wakeThreshold)
            engine.loadVad()
            startMic()
            initialized = true

            AssistantBus.update {
                if (it.phase == Phase.LOADING) {
                    it.copy(phase = Phase.IDLE, hint = "说「大肥鱼」唤醒", error = null)
                } else {
                    it
                }
            }
            if (AssistantBus.state.value.phase == Phase.IDLE) {
                updateNotification("待命中 · 说「大肥鱼」唤醒")
            }

            // 识别模型比较大，后台加载，不挡待命
            if (!asrReady) {
                Thread {
                    runCatching {
                        engine.loadAsr()
                        asrReady = true
                        Log.i(TAG, "识别模型加载完成")
                    }.onFailure {
                        Log.e(TAG, "识别模型加载失败", it)
                    }
                }.start()
            }

            // 记忆库同步 + 向量进程预热 + 内存向量索引，后台慢慢建
            Thread {
                runCatching {
                    runCatching { store.flushOutbox() }
                    runCatching { store.refresh() }
                        .onFailure { Log.w(TAG, "记忆库未连接，保留暂存记录") }
                    main.post(retryPending)
                    vectors.open()
                    EmbedClient.warmUp(this)
                    backfillVectors()
                    Log.i(TAG, "向量索引就绪，共 ${vectors.size()} 条")
                }.onFailure { Log.e(TAG, "记忆库/向量初始化失败", it) }
            }.start()
        } catch (t: Throwable) {
            fail("启动失败：${t.message}")
        }
    }

    private fun fail(message: String) {
        Log.e(TAG, message)
        AssistantBus.update { it.copy(phase = Phase.ERROR, hint = "出错", error = message) }
        updateNotification("出错：$message")
        running = false
    }

    private fun startMic() {
        if (audioRecord != null) return
        val minBuf = AudioRecord.getMinBufferSize(
            VoiceEngine.SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        val rec = AudioRecord(
            MediaRecorder.AudioSource.MIC,
            VoiceEngine.SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            maxOf(minBuf * 2, 6400)
        )
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            throw IllegalStateException("麦克风初始化失败，请检查录音权限")
        }
        echo = runCatching {
            if (AcousticEchoCanceler.isAvailable()) AcousticEchoCanceler.create(rec.audioSessionId) else null
        }.getOrNull()
        val enabled = runCatching { echo?.enabled = true; echo?.enabled == true }.getOrDefault(false)
        AssistantBus.update { it.copy(echo=if (enabled) "系统回声消除已启用" else "系统回声消除不可用，使用文字比对") }
        rec.startRecording()
        audioRecord = rec

        recordThread = Thread {
            // Keep microphone reads short even while waiting for a repeated wake.
            val buffer = ShortArray(VoiceEngine.SAMPLE_RATE * ListeningPolicy.chunkMs / 1000)
            while (running) {
                val read = audioRecord?.read(buffer, 0, buffer.size) ?: 0
                if (read > 0) {
                    val samples = FloatArray(read) { buffer[it] / 32768.0f }
                    runCatching { onAudioChunk(samples) }
                        .onFailure { Log.e(TAG, "音频处理出错", it) }
                }
            }
        }.also { it.start() }
    }

    private fun stopMic() {
        val rec = audioRecord
        audioRecord = null
        runCatching { echo?.release() }
        echo = null
        runCatching { rec?.stop() }
        runCatching { rec?.release() }
        recordThread?.interrupt()
        recordThread = null
    }

    private fun onAudioChunk(samples: FloatArray) {
        val state = mode
        if (state == Mode.LISTENING) return handleListening(samples)
        pushWakeAudio(samples)
        val old = currentTurn
        if (old != null && settings.bargeIn && settings.followUp && asrReady && old.input.isNotBlank() &&
            (state==Mode.SPEAKING || AssistantBus.state.value.phase==Phase.SPEAKING || old.publicQuestion)) {
            inspectPlayback(old,samples)
        }
        val keyword = ListeningPolicy.detect(SystemClock.elapsedRealtime(), kwsCooldownUntil) {
            engine.feedForWake(samples)
        } ?: return
        if (mode == state && old === currentTurn) {
            if (old!=null && WakeDialogue.verified(speaker.audible)) return
            beginTurn(keyword, interject = state != Mode.IDLE)
        }
    }

    private fun stopAnswer(turn:Turn, reason:String) {
        if (!isCurrent(turn) || currentTurn !== turn) return
        turn.trace?.step(reason)
        speaker.stop()
        turn.requests.cancel()
        goIdle(turn)
        turn.cancelled = true
        AssistantBus.update { it.copy(hint="已停止", continuing=false) }
    }

    // Use the local detector and a bounded rolling decode. Playback samples never go to cloud ASR.
    private fun inspectPlayback(turn:Turn,samples:FloatArray) {
        if (!turn.monitorStarted) {
            engine.resetVad()
            clearWakeAudio()
            turn.monitorStarted = true
        }
        val frame = engine.feedVad(samples)
        val now = SystemClock.elapsedRealtime()
        if (frame.hasVoice && turn.voicedSince==0L) turn.voicedSince = now
        val ended = frame.segments.isNotEmpty()
        val start = turn.voicedSince
        if (ended) turn.voicedSince = 0
        if (!ended && (!frame.hasVoice || now < turn.nextInspection || now-start < 180)) return
        if (!turn.inspecting.compareAndSet(false,true)) return
        turn.nextInspection = now+440
        val window = if (start==0L) 1100L else (now-start+410).coerceIn(650L,2300L)
        val clip = wakeTail(window)
        val playing = speaker.audible
        asrExecutor.execute {
            try {
                if (!isCurrent(turn)) return@execute
                val text = runCatching { engine.recognize(clip.copyOf(clip.size+2400)) }.getOrNull() ?: return@execute
                val kind = Interrupt.detect(text, playing.ifBlank { AssistantBus.state.value.reply+"我查一下" }) ?: return@execute
                main.post {
                    if (currentTurn !== turn || !isCurrent(turn) || !settings.bargeIn || !settings.followUp) return@post
                    if (kind == Interrupt.Stop) stopAnswer(turn,"语音停止")
                    else takeOver(turn,kind,text,window+(SystemClock.elapsedRealtime()-now))
                }
            } finally { turn.inspecting.set(false) }
        }
    }

    private fun takeOver(old:Turn, kind:Interrupt, heard:String, window:Long) {
        val partial = AssistantBus.state.value.reply
        old.cancelled = true
        speaker.stop()
        old.requests.cancel()
        old.trace?.step("用户插话",reply=partial)
        val next = Turn(turnSeq.incrementAndGet(),TurnAudio(settings.quietNow()))
        next.followUp = true
        next.acknowledged = true
        next.confirmed = true
        next.group = old.trace?.group
        next.readOnly = true
        next.trace = trace("播报中插话",next.group)
        next.lookup = old.lookup
        next.finding = old.finding
        next.webTopic = old.webTopic
        next.history = if (old.publicQuestion && old.history.lastOrNull()?.first != old.input)
            (old.history+(old.input to partial)).takeLast(3) else old.history
        currentTurn = next
        val question = kind==Interrupt.Question
        val prefix = wakeTail(if (question) window else 220L)
        AssistantBus.update { it.copy(phase=Phase.LISTENING, hint="我在听", reply="", userText="",
            continuing=true, source="", recordId=null, timing="") }
        startListening(next,prefix)
        if (question) {
            next.interruption = Interrupt.strip(heard)
            speechStarted = true
            freshVoice = true
            voiceMs = MIN_VOICE_MS
        }
        overlay.show()
        updateNotification("可以直接追问")
    }

    /**
     * 唤醒即进入聆听，不等复核；复核在后台跑，不通过就静默取消，
     * 用户感知的「叫醒 → 能说话」从 1 秒多降到 0.2 秒左右。
     */
    private fun beginTurn(keyword: String, interject: Boolean, manual: Boolean = false) {
        if (interject) {
            currentTurn?.trace?.step("被下一次唤醒打断",reply=AssistantBus.state.value.reply)
            currentTurn?.cancelled = true
            currentTurn?.requests?.cancel()
            speaker.stop()
            Log.i(TAG, "打断上一轮：$keyword")
        }

        val turn = Turn(turnSeq.incrementAndGet(), TurnAudio(settings.quietNow()))
        turn.manual = manual
        turn.trace=trace(if(manual) "点击说话" else if(interject) "打断唤醒" else "语音唤醒")
        turn.trace?.step("小记 "+appVersion+" · "+keyword+
            if(settings.quietNow()) " · 安静时段" else "")
        currentTurn = turn

        val now = SystemClock.elapsedRealtime()
        AssistantBus.update {
            it.copy(
                phase = Phase.LISTENING,
                hint = "我在听，请说",
                userText = "",
                reply = "",
                recordId = null,
                level = 0f,
                error = null,
                continuing = false, source = "",
                wakeAt = now,
                timing = ""
            )
        }

        val preRoll = if (manual) FloatArray(0) else wakeTail(if (interject) INTERJECT_PREROLL_MS else WAKE_PREROLL_MS)
        val verifyAudio = if (!manual && settings.wakeVerify && asrReady) wakeTail(WAKE_VERIFY_MS) else null
        if (!interject && verifyAudio != null && verifyAudio.size > preRoll.size) {
            turn.wakePrefix = verifyAudio.copyOf(verifyAudio.size - preRoll.size)
        }
        startListening(turn, preRoll)
        if (verifyAudio != null && verifyAudio.isNotEmpty()) {
            verifyWakeAsync(turn, verifyAudio)
        } else {
            confirmWake(turn)
        }
    }

    private fun confirmWake(turn: Turn) {
        if (!isCurrent(turn) || currentTurn !== turn) return
        turn.trace?.step("进入聆听")
        turn.confirmed = true
        overlay.show()
        updateNotification("大肥鱼在听")
    }

    // A brief non-speech cue keeps the microphone live even when the user talks over it.
    private fun acknowledge(turn: Turn) {
        if (!isCurrent(turn) || currentTurn !== turn || turn.acknowledged || turn.manual) return
        turn.trace?.step("等待唤醒后的指令")
        turn.acknowledged = true
        if (mode == Mode.THINKING) {
            // Only a completed, wake-only transcript needs a fresh buffer.
            turn.wakePrefix = null
            startListening(turn, FloatArray(0))
        }
        AssistantBus.update { it.copy(phase = Phase.LISTENING, hint = "我在，等你说", level = 0f) }
        main.post {
            if (mode == Mode.LISTENING && canPlay(turn)) {
                runCatching { tone?.startTone(ToneGenerator.TONE_PROP_BEEP, 55) }
            }
        }
    }

    private fun startListening(turn: Turn, preRoll: FloatArray) {
        if (!isCurrent(turn)) return
        listeningStarted = true
        clearWakeAudio()

        synchronized(collected) {
            collected.clear()
            if (preRoll.isNotEmpty()) collected.add(preRoll)
        }
        turn.preRollSize = preRoll.size
        collectedSamples = preRoll.size
        synchronized(turn.segLock) {
            turn.segTexts.clear()
            turn.pauseMs = ListeningPolicy.pendingPauseMs
            turn.segFailures = 0
            turn.lastSegEnd = 0L
        }
        turn.onset = SpeechOnset()
        turn.specJob = null
        turn.specArmed = true
        speechStarted = false
        freshVoice = false
        voiceMs = 0L
        lastVoiceAt = SystemClock.elapsedRealtime()

        engine.resetVad()
        engine.resetKws()
        mutedUntil = 0L

        // 唤醒词所在的那一小段先过一遍 VAD，音频偏移和 collected 对齐
        var offset = 0
        while (offset < preRoll.size) {
            val size = minOf(512, preRoll.size - offset)
            val frame = engine.feedVad(preRoll.copyOfRange(offset, offset + size))
            handleSegments(turn, frame, allowSubmit = false)
            if (frame.hasVoice) speechStarted = true
            offset += size
        }

        val now = SystemClock.elapsedRealtime()
        listenStartAt = now
        lastVoiceAt = now
        mode = Mode.LISTENING
    }

    private fun handleListening(samples: FloatArray) {
        val turn = currentTurn ?: return
        if (!isCurrent(turn)) return
        if (!turn.confirmed && SystemClock.elapsedRealtime() - turn.createdAt > 4000L) {
            main.post { if (isCurrent(turn) && !turn.confirmed) abortUnverified(turn) }
            return
        }
        val frame = engine.feedVad(samples)
        handleSegments(turn, frame, allowSubmit = true)

        val now = SystemClock.elapsedRealtime()
        if (frame.hasVoice) {
            speechStarted = true
            freshVoice = true
            lastVoiceAt = now
            voiceMs += samples.size * 1000L / VoiceEngine.SAMPLE_RATE
            turn.pauseMs = ListeningPolicy.pendingPauseMs
            turn.specArmed = true
        }

        if (now < mutedUntil) return

        synchronized(collected) {
            if (collectedSamples < MAX_UTTERANCE_MS * VoiceEngine.SAMPLE_RATE / 1000) {
                collected.add(samples)
                collectedSamples += samples.size
            }
        }
        updateLevel(samples)
        val rising = turn.onset.hold(samples, now)
        val silenceMs = now - lastVoiceAt
        if (WakeDialogue.shouldAcknowledge(turn.manual, turn.confirmed, turn.acknowledged,
                turn.heardQuestion || voiceMs >= MIN_VOICE_MS || freshVoice && silenceMs < 280 ||
                    rising && now - listenStartAt < 700,
                now - listenStartAt)) {
            acknowledge(turn)
        }

        // 刚停顿的一瞬间先把尾段送去识别，端点判定结束时大概率已经出结果
        if (freshVoice && speechStarted && !frame.hasVoice) {
            val silence = now - lastVoiceAt
            if (silence >= SPECULATIVE_SILENCE_MS && turn.specArmed && asrReady) {
                turn.specArmed = false
                submitSpeculative(turn)
            }
        }

        if (!turn.confirmed) return
        val pause = turn.pauseMs
        val shouldEnd = when {
            (turn.heardQuestion || freshVoice && voiceMs >= MIN_VOICE_MS) &&
                silenceMs >= pause && (!rising || silenceMs >= pause + 300) -> true
            voiceMs < MIN_VOICE_MS && now - listenStartAt > LISTEN_TIMEOUT_MS &&
                !frame.hasVoice && (!rising || now - listenStartAt > LISTEN_TIMEOUT_MS + 300) -> true
            collectedSamples >= MAX_UTTERANCE_MS * VoiceEngine.SAMPLE_RATE / 1000 -> true
            else -> false
        }
        if (shouldEnd) {
            val captured = takeCollected()
            val hadSpeech = freshVoice || turn.heardQuestion
            mode = Mode.THINKING
            turn.endpointAt = now
            main.post { finishListening(turn, captured, hadSpeech) }
        }
    }

    /** 收集 VAD 切出来的整段语音，按到来的顺序送去后台识别 */
    private fun handleSegments(turn: Turn, frame: VoiceEngine.VadFrame, allowSubmit: Boolean) {
        if (frame.segments.isEmpty()) return
        for (segment in frame.segments) {
            val start = segment.start
            val end = start + segment.samples.size
            synchronized(turn.segLock) {
                if (end > turn.lastSegEnd) turn.lastSegEnd = end
            }
            // 唤醒词预录段不送识别，避免半截「大肥鱼」混进正文
            if (!allowSubmit) continue
            if (!asrReady) {
                synchronized(turn.segLock) { turn.segFailures++ }
                continue
            }
            val samples = segment.samples.copyOf()
            val voiced = voiceMs
            asrExecutor.execute {
                val text = runCatching { engine.recognize(samples) }.getOrNull()
                synchronized(turn.segLock) {
                    if (text.isNullOrBlank()) {
                        turn.segFailures++
                    } else {
                        turn.segTexts.add(start to text)
                        if (isCurrent(turn) && turn.lastSegEnd == end && voiceMs == voiced) {
                            turn.pauseMs = ListeningPolicy.endPauseMs(text, voiced, turn.segTexts.size)
                        }
                    }
                }
            }
        }
    }

    private fun submitSpeculative(turn: Turn) {
        val start = synchronized(turn.segLock) { turn.lastSegEnd }
        val end = collectedSamples.toLong()
        if (end <= start) return
        val tail = samplesBetween(start, end)
        if (tail.size < MIN_UTTERANCE_SAMPLES / 2) return
        val future = asrExecutor.submit(Callable<String?> {
            runCatching { engine.recognize(tail) }.getOrNull()
        })
        turn.specJob = SpecJob(end, future)
    }

    private fun verifyWakeAsync(turn: Turn, audio: FloatArray) {
        ioExecutor.execute {
            val pass = runCatching {
                val transcript = engine.verifyWake(audio) { heard -> turn.trace?.step("唤醒复核听到「$heard」") }
                    ?: return@runCatching false
                turn.heardQuestion = WakeDialogue.asksOwner(WakeDialogue.strip(transcript))
                true
            }.getOrDefault(false)
            Log.i(TAG, "唤醒复核：通过=$pass")
            main.post {
                if (!isCurrent(turn) || mode != Mode.LISTENING) return@post
                if (pass) confirmWake(turn) else abortUnverified(turn)
            }
        }
    }

    private fun abortUnverified(turn: Turn) {
        if (!isCurrent(turn)) return
        turn.trace?.step("唤醒复核未通过或超时，未执行")
        turn.cancelled = true
        if (currentTurn === turn) currentTurn = null
        mode = Mode.IDLE
        listeningStarted = false
        synchronized(collected) {
            collected.clear()
            collectedSamples = 0
        }
        clearWakeAudio()
        engine.resetVad()
        engine.resetKws()
        kwsCooldownUntil = SystemClock.elapsedRealtime() + WAKE_REJECT_COOLDOWN_MS
        AssistantBus.update {
            it.copy(
                phase = Phase.IDLE,
                hint = "说「大肥鱼」唤醒",
                level = 0f,
                userText = "",
                timing = ""
            )
        }
        updateNotification("待命中 · 说「大肥鱼」唤醒")
    }

    private fun finishListening(turn: Turn, samples: FloatArray, hadSpeech: Boolean) {
        if (!isCurrent(turn)) return
        listeningStarted = false

        if (turn.followUp && (!hadSpeech || voiceMs < MIN_VOICE_MS)) {
            goIdle(turn)
            return
        }
        if (turn.followUp && turn.trace==null) turn.trace=trace("连续追问",turn.group)
        turn.trace?.step("收音结束 · 有声片段 ${voiceMs}ms")
        if (turn.acknowledged && (!hadSpeech || voiceMs < MIN_VOICE_MS)) {
            turn.trace?.step("等待超时或说话太短，未处理")
            dropSilently(turn)
            return
        }
        if (samples.isEmpty() || samples.size < MIN_UTTERANCE_SAMPLES || !hadSpeech) {
            turn.trace?.step("声音不足",reply="没听清，请再说一次。")
            AssistantBus.update { it.copy(phase = Phase.SPEAKING, hint = "没听清",
                reply = if (canPlay(turn)) "" else "没听清，请再说一次。", level = 0f) }
            updateNotification("没听清，再说一次吧")
            say(turn, "没听清", ok = false) { goIdle(turn) }
            return
        }

        AssistantBus.update { it.copy(phase = Phase.THINKING, hint = "正在识别…", level = 0f,
            continuing = false, userText = "", reply = "", source = "", recordId=null) }
        updateNotification("正在识别…")

        ioExecutor.execute {
            val text = if (turn.interruption.isEmpty()) buildTranscript(turn, samples)
                else runCatching { Interrupt.strip(engine.recognize(samples)) }.getOrNull()
                    ?.takeIf { it.isNotBlank() } ?: turn.interruption
            turn.trace?.step("完成本地语音识别",raw=text)
            if (!isCurrent(turn)) return@execute

            turn.asrDoneAt = SystemClock.elapsedRealtime()
            publishTiming(turn)

            val prefix = turn.wakePrefix
            turn.wakePrefix = null
            val first = if (prefix != null && samples.size <= VoiceEngine.SAMPLE_RATE * 4) {
                WakeDialogue.resolveShort(text) {
                    runCatching { engine.recognize(prefix + samples) }.getOrDefault("").also { turn.trace?.step("短句复核「$it」") }
                }
            } else WakeDialogue.strip(text)
            if (!isCurrent(turn)) return@execute
            val cleaned = if (turn.heardQuestion && WakeDialogue.nameOnly(first)) "我是谁" else first
            if (!turn.manual && !turn.acknowledged && WakeDialogue.nameOnly(cleaned)) {
                main.post { acknowledge(turn) }
                return@execute
            }
            if (Recall.stop(cleaned) || Recall.clean(cleaned) in Interrupt.stop) {
                dialogue.clear()
                turn.trace?.step("主动结束对话",input=cleaned)
                main.post { dropSilently(turn) }
                return@execute
            }
            if (cleaned.isBlank() || isMeaningless(cleaned)) {
                // 只说了唤醒词，或识别出来的只是没有信息量的词：不记录、不播报，直接回待命
                turn.trace?.step("空指令或仅有语气词，已忽略",input=cleaned)
                main.post { dropSilently(turn) }
                return@execute
            }

            if (!turn.readOnly && learnTerm(turn,cleaned)) return@execute
            val corrected = reviewSpeech(turn,cleaned,samples)
            if (!isCurrent(turn)) return@execute
            val instruction = VoiceInstruction.parse(corrected)
            turn.input=instruction.text
            turn.trace?.step("移除唤醒词和播报指令"+when {
                instruction.silent -> " · 静音"
                instruction.readAnswer -> " · 朗读"
                else -> ""
            },input=instruction.text)
            if (instruction.silent) turn.audio.mute()
            if (instruction.text.isBlank()) {
                turn.trace?.step("只有播报指令",reply=if (instruction.silent) "好的，先不念。" else "请在「请朗读」后说出问题。")
                AssistantBus.update { it.copy(userText = cleaned,
                    reply = if (instruction.silent) "好的，先不念。" else "请在「请朗读」后说出问题。") }
                main.post { goIdle(turn) }
                return@execute
            }
            turn.readAnswer = instruction.readAnswer
            AssistantBus.update { it.copy(userText = instruction.text) }
            try {
                handleUserText(turn, instruction.text)
            } catch (e:Exception) {
                turn.trace?.step("处理异常 · "+e.javaClass.simpleName,reply="处理失败，请核对历史。")
                if (isCurrent(turn)) main.post {
                    if (isCurrent(turn)) {
                        AssistantBus.update { it.copy(reply="处理失败，请核对历史。") }
                        goIdle(turn)
                    }
                }
            }
        }
    }

    /**
     * 组合识别结果：聆听期间已经识别好的分段 + 结尾还没闭合的那一段。
     */
    private fun buildTranscript(turn: Turn, samples: FloatArray): String {
        // 等分段队列跑完（同一队列上排一个空任务，前面的分段一定先完成）
        runCatching { asrExecutor.submit(Callable { null as String? }).get(6, TimeUnit.SECONDS) }

        val texts: List<Pair<Long, String>>
        val failures: Int
        val lastEnd: Long
        synchronized(turn.segLock) {
            texts = turn.segTexts.sortedBy { it.first }
            failures = turn.segFailures
            lastEnd = turn.lastSegEnd
        }

        if (!asrReady || failures > 0 || (texts.isEmpty() && lastEnd > 0) ||
            lastEnd > samples.size.toLong()
        ) {
            turn.trace?.step("改用整段识别 · 分段失败 $failures 次")
            return runCatching { engine.recognize(samples) }.onFailure {
                turn.trace?.step("整段识别失败 · "+it.javaClass.simpleName)
            }.getOrDefault("")
        }

        val tailStart = lastEnd.toInt().coerceIn(0, samples.size)
        val tailText = if (tailStart < samples.size) {
            val spec = turn.specJob
            val specText = if (spec != null && spec.endSample == samples.size.toLong()) {
                runCatching { spec.future.get(3, TimeUnit.SECONDS) }.getOrNull()
            } else {
                null
            }
            if (!specText.isNullOrBlank()) {
                specText
            } else {
                runCatching {
                    engine.recognize(samples.copyOfRange(tailStart, samples.size))
                }.onFailure { turn.trace?.step("末段识别失败 · "+it.javaClass.simpleName) }.getOrDefault("")
            }
        } else {
            ""
        }

        return texts.joinToString("") { it.second } + tailText
    }

    // 唤醒词近音写法、记录类指令词、口头语：识别结果里只有这些词时说明是误触或误识别
    private val meaninglessParts = Regex(
        "大?[肥飞菲非][鱼余渔于]|有鱼|大鱼|鱼|" +
            "记录一下|帮我记录|记录|记一下|记一记|帮我记|存一下|备忘|提醒我|小记|" +
            "那个|这个|然后|就是|喂|嗯|啊|哦|呃|额|唉|呀|吧|呢|啦|哈|好的|你好|哈喽"
    )

    /**
     * 记录内容是否没有信息量（只有唤醒词、记录指令或语气词）。
     * 只过滤明显的误识别：把噪声词剔掉后还剩内容就按正常记录处理，宁可漏判也不误删。
     */
    private fun isMeaningless(text: String): Boolean {
        val normalized = Regex("[^\\u4e00-\\u9fa5a-zA-Z0-9]").replace(text, "")
        if (normalized.isEmpty()) return true
        return meaninglessParts.replace(normalized, "").isEmpty()
    }

    /**
     * 混合检索：向量语义命中 + 关键词命中，一起交给 AI 当上下文。
     * 向量进程没准备好时立刻跳过，不做 5 秒等待。
     */
    private fun findRelated(text: String): List<VoiceRecord> {
        val keywordHits = store.search(text, 4)
        if (!vectors.ready) return keywordHits

        val queryVec = EmbedClient.embed(this, text, true, nonBlocking = true) ?: return keywordHits
        val vectorHits = vectors.search(queryVec, 5)
        if (vectorHits.isEmpty()) return keywordHits

        val byKey = store.all().associateBy { RecordStore.keyOf(it) }
        val semantic = vectorHits.mapNotNull { byKey[it.first] }
        return (semantic + keywordHits)
            .distinctBy { RecordStore.keyOf(it) }
            .take(5)
    }

    private fun indexRecord(record: VoiceRecord) {
        if (!vectors.ready) return
        val content = record.content
        ioExecutor.execute {
            runCatching {
                val vec = EmbedClient.embed(this, content, false) ?: return@execute
                vectors.put(RecordStore.keyOf(record), vec)
                Log.i(TAG, "向量已生成：维度=${vec.size}，索引共 ${vectors.size()} 条")
            }
        }
    }

    private fun backfillVectors() {
        for (record in store.all()) {
            val key = RecordStore.keyOf(record)
            if (vectors.has(key)) continue
            val vec = EmbedClient.embed(this, record.content, false) ?: continue
            vectors.put(key, vec)
        }
    }

    // The next turn has a fresh VAD, timeout and audio policy. Only ordinary AI
    // exchanges go into history. Retrieved personal information never enters it.
    private fun afterAnswer(turn: Turn) {
        main.postDelayed({
            if (!isCurrent(turn) || currentTurn !== turn) return@postDelayed
            if (!settings.followUp || !initialized) {
                goIdle(turn)
                return@postDelayed
            }
            val next = Turn(turnSeq.incrementAndGet(),TurnAudio(settings.quietNow()))
            next.followUp = true
            next.group = turn.trace?.group
            next.acknowledged = true
            next.confirmed = true
            next.rule = turn.rule
            next.history = turn.history
            next.webTopic = turn.webTopic
            next.lookup = turn.lookup
            next.finding = turn.finding
            next.editPrompt = turn.editPrompt
            next.reminderPrompt = turn.reminderPrompt
            currentTurn = next
            AssistantBus.update { it.copy(phase=Phase.LISTENING, hint="可以直接追问", continuing=true, level=0f,
                recordId=null) }
            startListening(next,FloatArray(0))
            updateNotification("可以直接追问")
        },180)
    }

    private fun localAnswer(turn: Turn, finding: Finding, retain: Boolean = true, spokenAnswer: String = finding.answer) {
        if (!isCurrent(turn)) return
        turn.trace?.step(listOf("本地处理",finding.source,
            finding.items.joinToString("；") { it.label+" "+it.ref+" "+it.text.take(100) })
            .filter { it.isNotBlank() }.joinToString(" · "),reply=finding.answer)
        if (retain) {
            turn.finding = finding
            if (settings.followUp && settings.localMemory) dialogue.answered(SystemClock.elapsedRealtime(),turn.input,finding.answer,turn.lookup)
        }
        turn.webTopic = null
        turn.history = emptyList()
        AssistantBus.update { it.copy(phase=Phase.SPEAKING,hint="回答",reply=finding.answer,source=finding.source) }
        if (turn.readAnswer) {
            speaker.speak(finding.answer, { running && currentTurn === turn && isCurrent(turn) }) { afterAnswer(turn) }
        } else say(turn,spokenAnswer) { afterAnswer(turn) }
    }

    private fun learnTerm(turn:Turn,text:String):Boolean {
        val pending = turn.rule
        turn.rule = null
        if (pending!=null) {
            val ok = Recall.clean(text) in setOf("确认","确认学习","是的","确定")
            val reply = when {
                !ok -> "已取消学习。"
                settings.saveTerms(settings.terms()+pending) -> "已记住这个读法。"
                else -> "词库保存失败，请检查设置。"
            }
            localAnswer(turn,Finding(reply,""),retain=false)
            return true
        }
        val match = Regex("^(?:我)?(?:刚才)?说的是[， ]?(.{2,32}?)[，,。 ]*不是[， ]?(.{2,24}?)[。！？.]*$").matchEntire(text) ?: return false
        val from = match.groupValues[2].trim()
        val to = Terms.correct(match.groupValues[1].trim())
        val reply = if (settings.followUp && Terms.rule(from,to)) {
            turn.rule = from to to
            "把“$from”纠正为“$to”吗？请说确认学习。"
        } else "请在设置的个人词库里填写听到的词和正确的英文名。"
        localAnswer(turn,Finding(reply,""),retain=false)
        return true
    }

    private fun reviewSpeech(turn:Turn, text:String, samples:FloatArray):String {
        val learned = settings.terms()
        val local = Terms.correct(text,learned)
        if (local != text) turn.trace?.step("本地词库纠正",input=local)
        if (turn.readOnly || turn.interruption.isNotEmpty() || !Terms.review(text,settings.hybrid) || turn.lookup!=null || turn.editPrompt!=null ||
            turn.reminderPrompt!=null || turn.preRollSize>=samples.size || !hasNetwork() ||
            settings.baseUrl!="https://api.deepseek.com" || settings.apiKey.isBlank() ||
            !isCurrent(turn) || RecordStore.activeTask.value!=null) return local
        AssistantBus.update { it.copy(hint="正在复核发音…") }
        val start = SystemClock.elapsedRealtime()
        val cloud = runCatching {
            CloudSpeech.recognize(settings.apiKey,samples,turn.preRollSize,turn.requests)
        }.getOrElse {
            turn.trace?.step("语音复核 · "+networkFailure(it)+"，沿用本地结果")
            return local
        }
        val candidate = Terms.correct(WakeDialogue.strip(cloud),learned)
        val accepted = Terms.compatible(local,candidate)
        turn.trace?.step("云端语音复核 ${SystemClock.elapsedRealtime()-start}ms · "+
            if (accepted) "采用复核结果" else "沿用本地结果")
        return if (accepted) candidate else local
    }

    private fun failure(turn:Turn, reason:String) {
        if (!isCurrent(turn)) return
        turn.trace?.step(reason, reply=reason)
        speaker.stop()
        localAnswer(turn, Finding(reason,""), retain=false)
    }

    private fun handleUserText(turn: Turn, text: String) {
        if (!isCurrent(turn)) return
        val actions = Conversation.allowActions(turn.readOnly,text,turn.webTopic!=null)
        if (!actions && (EventRecall.explicit(text) || Tasks.mayBeTask(text) ||
            ReminderParser.parse(text)!=null || Journal.command(text)!=null && !text.startsWith("改成"))) {
            localAnswer(turn,Finding("插话时没有改动记录。请重新唤醒后再说这条指令。",""),retain=false)
            return
        }
        if (actions && turn.editPrompt == null) {
            val reminder = ReminderParser.parse(text,pending=turn.reminderPrompt)
            turn.reminderPrompt = null
            if (reminder != null) {
                turn.trace?.step("提醒或待办")
                val reply = Reminders.run(this,reminder) { isCurrent(turn) }
                if (settings.followUp) turn.reminderPrompt = reply.pending
                turn.lookup = null
                val response = if (!settings.followUp && reply.pending != null)
                    "还没设置。请把时间和内容一起说一遍。" else reply.message
                localAnswer(turn, Finding(response, ""))
                return
            }
            val task = store.taskInput(text) { isCurrent(turn) }
            if (task != null) {
                turn.trace?.step("连续任务")
                task.queued?.let { record ->
                    indexRecord(record)
                    ioExecutor.execute { runCatching { store.flushOutbox() } }
                }
                turn.lookup = null
                val feedback=task.queued?.let { Insights.feedback(it,settings) }.orEmpty()
                val answer=task.message+feedback
                localAnswer(turn, Finding(answer, ""),spokenAnswer=if(settings.speakContent) answer else task.message)
                return
            }
        }
        val prompt=turn.editPrompt
        turn.editPrompt=null
        val pending=prompt?.first
        val edit=if (!actions) null else when {
            prompt==null -> Journal.command(text)
            prompt.second.mode=="undo" -> if (Recall.clean(text) in setOf("确认","确认撤销","确定撤销","是的确认撤销"))
                prompt.second else null
            else -> Journal.continuation(prompt.second,text)
        }
        if (pending!=null || edit!=null) {
            turn.trace?.step("修改笔记 · "+edit?.mode)
            val target=pending ?: store.recentTarget()
            val response=when {
                edit==null -> "已取消，没有修改。"
                edit.mode=="clarify" -> "请说更正或补充的具体内容，也可以在全部记录里选中一条。"
                target==null -> "没有找到刚才操作的记录，请到全部记录里选择。"
                pending!=null && store.recentTarget()!=pending -> "目标记录已变化，没有修改。"
                target.version<1 -> "这条记录还没同步，稍后再改。"
                edit.mode=="undo" && !target.canUndo -> "这条记录没有可撤销的手机操作。"
                pending==null && edit.text.isBlank() -> {
                    if (!settings.followUp) "请到全部记录里编辑，或打开连续对话。"
                    else {
                        turn.editPrompt=target to edit
                        when(edit.mode) {
                            "supplement" -> "你想补充什么？"
                            "replace" -> "刚才的记录要改成什么？"
                            else -> if (target.version==1) "要撤销刚才新增的记录吗？请说确认撤销。"
                                else "要撤销最近一次修改吗？请说确认撤销。"
                        }
                    }
                }
                else -> {
                    val result=store.revise(target,edit)
                    if (result.saved && !result.removed) store.recentTarget()?.let { indexRecord(it) }
                    result.message
                }
            }
            turn.lookup=null
            localAnswer(turn,Finding(response,""))
            return
        }
        val explicit=actions && EventRecall.explicit(text)
        val at=SystemClock.elapsedRealtime()
        val remember=settings.followUp && settings.localMemory
        if (!remember) dialogue.clear()
        if (!explicit && remember) dialogue.quote(at,text)?.let {
            turn.trace?.step("复述刚才的对话")
            localAnswer(turn,it,retain=false)
            return
        }
        val previous=turn.lookup ?: if(remember) dialogue.previous(at,text) else null
        val route = Conversation.route(text, settings.webSearch)
        val plan=if (explicit) null else Conversation.lookup(text,previous)
        if (!explicit && !settings.webSearch && Conversation.route(text,true)==WebRoute.Search && plan==null)
            return failure(turn,"联网搜索已关闭，请在设置中开启。")
        val measured = InsightParser.note(text,java.time.LocalDate.now(Recall.zone))?.let {
            it.values.isNotEmpty() || it.fact!=null
        } == true
        if (actions && (explicit || (!Recall.asks(text) && route==WebRoute.Off)) && (explicit || plan?.topic !in setOf("event","insight","portrait")) &&
            (measured || Journal.structured(text)) && (!turn.followUp || explicit)) {
            turn.trace?.step("结构化记事")
            appendRecordNow(turn,text,text,"已记录")
            return
        }
        if (!explicit && Recall.source(text) && plan?.topic!="event" && (turn.finding!=null || previous==null)) {
            val last=turn.finding
            val answer=last?.explain() ?: "上一轮没有可以核实的记忆来源。"
            localAnswer(turn,Finding(answer,last?.source.orEmpty()),retain=false)
            return
        }
        if (!explicit && WakeDialogue.asksOwner(text)) {
            val name = if (settings.localMemory) LocalMemory.owner() else null
            val answer = WakeDialogue.identityAnswer { name ?: MemoryClient(this).ownerName() }
            turn.lookup=Lookup("profile",keyword="姓名")
            localAnswer(turn,Finding(answer,if (answer.startsWith("你是")) "个人档案 · 基本信息 · 姓名" else ""))
            return
        }
        if (plan != null) {
            turn.lookup=plan
            turn.trace?.step("查记忆 · ${plan.topic} · 关键词「${plan.keyword}」 · ${plan.dates ?: "不限日期"}"+
                (if(previous!=null) " · 承接上文" else ""),lookup=plan)
            if (settings.localMemory && !LocalMemory.available) LocalMemory.refresh(this)
            val result=when {
                !settings.localMemory -> Finding("本地记忆已关闭，可在设置中开启。","")
                else -> (if(remember) dialogue.mention(at,plan) else null) ?: RecordStore.recall(plan)
            }
            localAnswer(turn,result)
            return
        }
        if (route != WebRoute.Search && turn.lookup!=null && turn.lookup?.topic!="event" && !explicit && !Regex("天气|下雨|新闻|气温|实时|股票|股价|汇率").containsMatchIn(text)) {
            localAnswer(turn,Finding("请说清想查的时间或关键词，例如上个月的训练记录。",""),retain=false)
            return
        }
        val key = settings.apiKey
        val askOnly = !explicit && (turn.followUp || turn.readAnswer || Recall.asks(text) ||
            Conversation.route(text,true) != WebRoute.Off || turn.webTopic != null)
        if (key.isBlank() || !hasNetwork()) {
            if (explicit) appendRecordNow(turn,text,text,successSpoken="已按原话暂存")
            else failure(turn, if (key.isBlank()) "请先在设置里配置 AI 密钥。" else "手机没有网络，暂时无法回答。")
            return
        }
        if (explicit) {
            turn.trace?.step("明确记事 · 先保存再整理")
            fastRecord(turn,text,key)
            return
        }
        val topic = turn.webTopic
        val query = Conversation.query(topic,text,settings.webSearch)
        val continuing = query != text
        val needWeb = route == WebRoute.Search || continuing
        val related = if (!settings.localMemory || turn.followUp || route != WebRoute.Off ||
            !Regex("我之前|我上次|我以前|我提到|你记得|我的记录").containsMatchIn(text))
            emptyList() else runCatching { findRelated(text) }.getOrDefault(emptyList())
        if (!isCurrent(turn)) return
        turn.trace?.step("AI · "+settings.model+" · 普通对话 ${turn.history.size} 轮 · 相关笔记 ${related.size} 条")
        turn.publicQuestion = route!=WebRoute.Off && related.isEmpty()
        val feeder = AnswerFeeder(turn)
        fun answer(webResults: List<WebSearchClient.Result>, decide:Boolean): AiClient.Outcome? {
            if (!isCurrent(turn)) return null
            AssistantBus.update { it.copy(hint = "正在回答…") }
            updateNotification("正在回答…")
            return AiClient.processStream(
                apiKey = key,
                baseUrl = settings.baseUrl,
                model = settings.model,
                userText = text,
                related = related,
                recent = turn.history,
                webResults = webResults,
                requests = turn.requests, allowSearch = decide,
                isCancelled = { !isCurrent(turn) },
                hooks = object : AiClient.Hooks {
                    override fun onFirstToken() {
                        if (!isCurrent(turn)) return
                        turn.firstTokenAt = SystemClock.elapsedRealtime()
                        publishTiming(turn)
                    }

                    override fun onAnswerDelta(delta: String) {
                        if (!isCurrent(turn)) return
                        AssistantBus.update {
                            it.copy(
                                reply = it.reply + delta,
                                replySeq = System.currentTimeMillis()
                            )
                        }
                        feeder.feed(delta)
                    }
                }
            )
        }
        var stage = "AI"
        val outcome = try {
            val first = if (needWeb) null else answer(emptyList(), route == WebRoute.Decide)
            if (needWeb || first?.action == AiClient.Outcome.Action.SEARCH) {
                if (!isCurrent(turn)) return
                if (!settings.webSearch || !continuing && route == WebRoute.Off) return failure(turn,"联网搜索已关闭。")
                stage = "联网搜索"
                turn.trace?.step(if (needWeb) "请求联网检索" else "AI 决定联网检索")
                AssistantBus.update { it.copy(hint="正在查资料…") }
                if (speaker.isReady && canPlay(turn)) speaker.speak("我查一下", { canPlay(turn) })
                turn.webTopic = if (continuing) topic else text
                val results = WebSearchClient.search(key,settings.baseUrl,query,requests=turn.requests)
                if (!isCurrent(turn)) return
                turn.searchDoneAt = SystemClock.elapsedRealtime()
                publishTiming(turn)
                turn.trace?.step("联网检索 ${results.size} 条")
                if (results.isEmpty()) return failure(turn,"已联网，但没有找到相关结果。")
                val source = results.take(3).joinToString("\n") { item ->
                    val host = runCatching { java.net.URL(item.url).host }.getOrDefault("")
                    "$host · ${item.title.take(32)} · ${item.dateText}"
                }
                AssistantBus.update { it.copy(source=source) }
                stage = "AI"
                turn.firstTokenAt=0L
                answer(results,false)
            } else {
                turn.webTopic = null
                first
            }
        } catch (error:Exception) {
            return failure(turn, stage+" · "+networkFailure(error))
        }
        if (!isCurrent(turn)) return
        if (outcome == null) return failure(turn,"AI 没有返回有效回答，请稍后再试。")
        when (outcome.action) {
            AiClient.Outcome.Action.SEARCH -> failure(turn,"没有得到有效的联网回答。")
            AiClient.Outcome.Action.RECORD -> {
                turn.trace?.step(if(askOnly) "AI 判定记事，但追问未明确要求保存" else "AI 判定记事",
                    reply=if(askOnly) "没有保存。如果要记录，请说「记一下」。" else null)
                if (askOnly || turn.webTopic!=null) {
                    AssistantBus.update { it.copy(reply="没有保存。如果要记录，请说「记一下」。") }
                    main.post { goIdle(turn) }
                } else appendRecordNow(turn, outcome.text, text, successSpoken = "已记录")
            }
            AiClient.Outcome.Action.ANSWER -> {
                turn.trace?.step("AI 回答",reply=outcome.text)
                if(remember) dialogue.answered(SystemClock.elapsedRealtime(),text,outcome.text,null)
                turn.lookup=null
                turn.finding=null
                turn.history = if (related.isEmpty()) (turn.history + (text to outcome.text)).takeLast(3) else emptyList()
                feeder.finish(outcome.text) { afterAnswer(turn) }
            }
        }
    }

    /**
     * 回答流式分句：第一句生成完就先念，后面的边生成边排队。
     */
    private inner class AnswerFeeder(private val turn: Turn) {
        private val buffer = StringBuilder()
        private var started = false

        fun feed(delta: String) {
            if (delta.isEmpty() || turn.readAnswer || !canPlay(turn)) return
            buffer.append(delta)
            flush(force = false)
        }

        fun finish(fullText: String, onDone: () -> Unit) {
            flush(force = true)
            val text = fullText.trim()
            if (!started) {
                // 没有可用分句（例如模型只给了很短的一句），整段念
                AssistantBus.update {
                    it.copy(phase = Phase.SPEAKING, hint = "回答", reply = text)
                }
                updateNotification("正在回答…")
                when {
                    text.isBlank() -> onDone()
                    turn.readAnswer -> speaker.speak(text, { running && isCurrent(turn) &&
                        currentTurn === turn && turn.readAnswer }, onDone)
                    else -> say(turn, text, onDone = onDone)
                }
                return
            }
            AssistantBus.update { it.copy(phase = Phase.SPEAKING, hint = "回答") }
            updateNotification("正在回答…")
            speaker.streamEnd(turn.id,onDone)
        }

        private fun flush(force: Boolean) {
            val text = buffer.toString()
            var start = 0
            for (i in text.indices) {
                val c = text[i]
                val length = i - start + 1
                val split = c in SENTENCE_STOP ||
                    (c in SENTENCE_SOFT && length >= 16) ||
                    length >= 42
                if (split) {
                    emit(text.substring(start, i + 1))
                    start = i + 1
                }
            }
            buffer.setLength(0)
            buffer.append(text.substring(start))
            if (force && buffer.isNotBlank()) {
                emit(buffer.toString())
                buffer.setLength(0)
            }
        }

        private fun emit(chunk: String) {
            val text = chunk.trim()
            if (text.isEmpty() || !isCurrent(turn)) return
            if (!started) {
                started = true
                AssistantBus.update { it.copy(phase = Phase.SPEAKING, hint = "回答") }
                speaker.beginStream({ canPlay(turn) },turn.id) {
                    if (!isCurrent(turn)) return@beginStream
                    turn.firstAudioAt = SystemClock.elapsedRealtime()
                    publishTiming(turn)
                }
            }
            speaker.streamAppend(text,turn.id)
        }
    }

    /**
     * 明确要求记事时先保存原文。后台润色前进程退出也可恢复，
     * 用户不用等大模型往返。
     */
    private fun fastRecord(turn: Turn, text: String, key: String) {
        if (!isCurrent(turn)) return
        AssistantBus.update {
            it.copy(phase = Phase.THINKING, hint = "记录中", userText = text)
        }
        updateNotification("正在记录…")

        val readBack=settings.speakContent
        val ackDone = AtomicBoolean(false)
        val storeDone = AtomicBoolean(false)
        val finishing = AtomicBoolean(false)
        val storedContent = java.util.concurrent.atomic.AtomicReference("")
        fun maybeFinish() {
            if (!ackDone.get() || (readBack && !storeDone.get())) return
            if (!finishing.compareAndSet(false, true)) return
            main.post {
                if (!isCurrent(turn)) return@post
                if (readBack) {
                    // 用户开了「念出记录内容」：先把内容念完再回待命
                    say(turn, storedContent.get()) { afterAnswer(turn) }
                } else {
                    afterAnswer(turn)
                }
            }
        }

        val staged = stageRecord(turn, text, text) ?: return
        turn.trace?.step("已在手机暂存",reply="已暂存")
        AssistantBus.update { it.copy(recordId = staged.id, reply = staged.content) }
        say(turn, "已暂存") {
            ackDone.set(true)
            maybeFinish()
        }

        ioExecutor.execute {
            val polished = runCatching {
                AiClient.polishText(key, settings.baseUrl, settings.model, text)
            }.getOrNull()?.takeIf { it.isNotBlank() }

            val content = polished ?: text
            storedContent.set(content)
            val result = runCatching { store.finish(staged, polished) }
                .onFailure { turn.trace?.step("整理提交失败，待核对 · "+it.javaClass.simpleName) }
                .getOrNull()

            if (result != null) {
                indexRecord(result.record)
                val spoken = uploadStatus(result)
                turn.trace?.step(spoken+" · 保存内容「"+result.record.content+"」"+
                    if(polished==null) " · 保留原文" else " · 已整理",reply=if(readBack) "已暂存，$content" else null)
                if (isCurrent(turn)) {
                    AssistantBus.update {
                        it.copy(
                            phase = Phase.SPEAKING,
                            hint = spoken,
                            reply = content,
                            replySeq = System.currentTimeMillis()
                        )
                    }
                    updateNotification(spoken)
                }
            }
            storeDone.set(true)
            maybeFinish()
        }
    }

    private fun stageRecord(turn: Turn, content: String, raw: String): VoiceRecord? =
        runCatching { store.stage(content, raw) }.onSuccess { note ->
            turn.history=emptyList()
            turn.lookup=Lookup("event",focus=note.id)
            turn.finding=null
            if(isCurrent(turn) && settings.followUp && settings.localMemory)
                dialogue.note(SystemClock.elapsedRealtime(),note.id)
            turn.trace?.step("已写入手机 · "+note.id.take(8))
        }.getOrElse {
            turn.trace?.step("暂存失败 · "+it.javaClass.simpleName,reply="没有保存成功")
            if (isCurrent(turn)) {
                AssistantBus.update { it.copy(reply = "暂存失败，请检查手机存储空间") }
                say(turn, "没有保存成功", ok = false) { goIdle(turn) }
            }
            null
        }
    private fun appendRecordNow(
        turn: Turn,
        content: String,
        raw: String,
        successSpoken: String
    ) {
        // 保存前最后一道检查：没有信息量的内容不写、不播报
        if (isMeaningless(content)) {
            Log.i(TAG, "待保存的记录没有有效内容，静默丢弃")
            dropSilently(turn)
            return
        }
        val record = stageRecord(turn, content, raw) ?: return
        AssistantBus.update { it.copy(recordId = record.id, reply = record.content) }
        val result = store.finish(record)
        indexRecord(result.record)
        if (!isCurrent(turn)) return
        replyRecord(turn, result, successSpoken)
    }

    private fun uploadStatus(result: AppendResult): String = when {
        result.uploaded -> Journal.acknowledgement(result.record)
        result.notConfigured -> "设备尚未绑定，已暂存"
        else -> "已暂存，稍后自动重试"
    }

    private fun replyRecord(turn: Turn, result: AppendResult, successSpoken: String) {
        if (!isCurrent(turn)) return
        val record = result.record
        val spoken = when {
            result.uploaded -> if(record.type=="记录") successSpoken else Journal.acknowledgement(record)
            result.notConfigured -> "设备尚未绑定，已暂存"
            else -> "已暂存，稍后自动重试"
        }
        val feedback=Insights.feedback(record,settings)
        if (!isCurrent(turn)) return
        val detail=listOf(record.content,feedback).filter { it.isNotBlank() }.joinToString("\n")
        AssistantBus.update {
            it.copy(
                phase = Phase.SPEAKING,
                hint = spoken,
                reply = detail,
                replySeq = System.currentTimeMillis()
            )
        }
        updateNotification(spoken)
        toast(spoken)
        val toSpeak = if (settings.speakContent) "$spoken，$detail" else spoken
        turn.trace?.step("$spoken · 保存内容「${record.content}」",reply=toSpeak)
        say(turn, toSpeak) { afterAnswer(turn) }
    }

    private fun hasNetwork(): Boolean {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    /**
     * 播报；TTS 不可用时用提示音 + Toast 兜底，保证每次都有反馈，不会“静默完成”。
     */
    private fun canPlay(turn: Turn): Boolean =
        running && currentTurn === turn && isCurrent(turn) && turn.audio.allowed(settings.quietNow())

    private fun say(turn: Turn, text: String, ok: Boolean = true, onDone: () -> Unit) {
        if (!canPlay(turn)) {
            main.post { onDone() }
            return
        }
        mode = Mode.SPEAKING
        if (speaker.isReady) {
            speaker.speak(text, { canPlay(turn) }, onDone)
            return
        }
        Log.w(TAG, "TTS 不可用（${speaker.statusText}），使用提示音兜底")
        toast(text)
        playToneSequence({ canPlay(turn) },
            if (ok) intArrayOf(ToneGenerator.TONE_PROP_BEEP, ToneGenerator.TONE_PROP_BEEP)
            else intArrayOf(ToneGenerator.TONE_SUP_ERROR)
        )
        main.postDelayed({ onDone() }, 300)
    }

    private fun playToneSequence(allowed: () -> Boolean, tones: IntArray) {
        tones.forEachIndexed { index, t ->
            main.postDelayed({
                if (allowed()) runCatching { tone?.startTone(t, 140) }
            }, index * 160L)
        }
    }

    private fun toast(message: String) {
        main.post {
            runCatching {
                Toast.makeText(applicationContext, message, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private val reminderListener: (Reminder) -> Unit = { item ->
        main.post {
            val permitted = {
                runCatching {
                    val cm = getSystemService(ConnectivityManager::class.java)
                    val online = cm.getNetworkCapabilities(cm.activeNetwork)
                        ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
                    Reminders.maySpeak(item,Reminders.state.value,System.currentTimeMillis(),settings,
                        running && initialized && mode == Mode.IDLE && currentTurn == null && speaker.isReady,online)
                }.getOrDefault(false)
            }
            if (permitted()) speaker.speak("有提醒到时间了。",permitted)
        }
    }

    private fun testSpeak() {
        val allowed = { running && mode == Mode.IDLE && !settings.quietNow() }
        if (!allowed()) return
        if (!speaker.isReady) {
            toast("语音引擎不可用：${speaker.statusText}")
            playToneSequence(allowed, intArrayOf(ToneGenerator.TONE_SUP_ERROR))
            return
        }
        speaker.speak("小记语音测试，能听到吗", allowed)
    }

    /**
     * 无有效内容（唤醒误触、只说了唤醒词、识别成噪声）：不记录、不播报、不提示，直接回待命。
     */
    private fun dropSilently(turn: Turn) {
        if (!isCurrent(turn)) return
        Log.i(TAG, "本轮没有有效内容，静默回到待命")
        AssistantBus.update {
            it.copy(userText = "", reply = "", hint = "说「大肥鱼」唤醒", level = 0f)
        }
        goIdle(turn)
    }

    private fun goIdle(turn: Turn) {
        if (!isCurrent(turn) || currentTurn !== turn) return
        mode = Mode.IDLE
        listeningStarted = false
        currentTurn = null
        clearWakeAudio()
        // 播报尾音可能还留在麦克风里，短暂冷却后再开始监听唤醒词
        kwsCooldownUntil = SystemClock.elapsedRealtime() + IDLE_COOLDOWN_MS
        engine.resetKws()
        AssistantBus.update {
            it.copy(phase = Phase.IDLE, hint = "说「大肥鱼」唤醒", level = 0f, continuing = false)
        }
        updateNotification("待命中 · 说「大肥鱼」唤醒")
        maybeFlushOutbox()
    }

    private fun isCurrent(turn: Turn): Boolean =
        running && currentTurn === turn && !turn.cancelled && turn.id == turnSeq.get()

    private fun publishTiming(turn: Turn) {
        val parts = ArrayList<String>(4)
        if (turn.asrDoneAt > 0 && turn.endpointAt > 0) {
            parts.add("说完→识别 ${(turn.asrDoneAt - turn.endpointAt).coerceAtLeast(0)}ms")
        }
        if (turn.searchDoneAt > 0 && turn.asrDoneAt > 0) {
            parts.add("检索 ${(turn.searchDoneAt - turn.asrDoneAt).coerceAtLeast(0)}ms")
        }
        if (turn.firstTokenAt > 0) {
            val base = if (turn.searchDoneAt > 0) turn.searchDoneAt else turn.asrDoneAt
            parts.add("首字 ${(turn.firstTokenAt - base).coerceAtLeast(0)}ms")
        }
        if (turn.firstAudioAt > 0 && turn.endpointAt > 0) {
            parts.add("说完→出声 ${(turn.firstAudioAt - turn.endpointAt).coerceAtLeast(0)}ms")
        }
        val text = parts.joinToString(" · ")
        if (turn.firstAudioAt>0 || turn.firstTokenAt>0) turn.trace?.step(text)
        AssistantBus.update { it.copy(timing = text) }
    }

    private var lastOutboxFlush = 0L

    /** 每次回到待命顺手补传待上传记录，最多一分钟一次，避免频繁请求 */
    private val retryPending = object : Runnable {
        override fun run() {
            if (!running) return
            maybeFlushOutbox()
            main.postDelayed(this, 65_000L)
        }
    }

    private fun maybeFlushOutbox() {
        if (!store.configured) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastOutboxFlush < 60_000) return
        LocalMemory.refresh(this)
        lastOutboxFlush = now
        ioExecutor.execute {
            runCatching {
                val uploaded = store.flushOutbox()
                if (uploaded > 0) {
                    Log.i(TAG, "待上传记录已补传 $uploaded 条")
                    AssistantBus.update { it.copy(replySeq = System.currentTimeMillis()) }
                }
            }.onFailure { Log.w(TAG, "补传失败", it) }
        }
    }

    /** 待命时滚动保存最近几秒音频，唤醒后用来补录和复核 */
    private fun pushWakeAudio(samples: FloatArray) {
        val limit = (WAKE_BUFFER_SECONDS * VoiceEngine.SAMPLE_RATE).toInt()
        synchronized(wakeBufLock) {
            wakeBuf.addLast(samples)
            wakeBufSamples += samples.size
            while (wakeBufSamples > limit && wakeBuf.isNotEmpty()) {
                wakeBufSamples -= wakeBuf.removeFirst().size
            }
        }
    }

    private fun snapshotWakeAudio(): FloatArray {
        synchronized(wakeBufLock) {
            val out = FloatArray(wakeBufSamples)
            var offset = 0
            for (chunk in wakeBuf) {
                chunk.copyInto(out, offset)
                offset += chunk.size
            }
            return out
        }
    }

    private fun wakeTail(durationMs: Long): FloatArray {
        val audio = snapshotWakeAudio()
        val n = (durationMs * VoiceEngine.SAMPLE_RATE / 1000).toInt().coerceAtMost(audio.size)
        if (n <= 0) return FloatArray(0)
        return audio.copyOfRange(audio.size - n, audio.size)
    }

    private fun clearWakeAudio() {
        synchronized(wakeBufLock) {
            wakeBuf.clear()
            wakeBufSamples = 0
        }
    }

    private fun takeCollected(): FloatArray {
        synchronized(collected) {
            val out = FloatArray(collectedSamples)
            var offset = 0
            for (chunk in collected) {
                chunk.copyInto(out, offset)
                offset += chunk.size
            }
            collected.clear()
            collectedSamples = 0
            return out
        }
    }

    /** 从 collected 里截取 [start, end) 这一段，用于尾段预识别 */
    private fun samplesBetween(start: Long, end: Long): FloatArray {
        synchronized(collected) {
            val s = start.toInt().coerceIn(0, collectedSamples)
            val e = end.toInt().coerceIn(s, collectedSamples)
            val out = FloatArray(e - s)
            var cursor = 0
            var offset = 0
            for (chunk in collected) {
                val chunkEnd = offset + chunk.size
                if (chunkEnd > s && offset < e) {
                    val from = maxOf(s, offset) - offset
                    val to = minOf(e, chunkEnd) - offset
                    chunk.copyInto(out, cursor, from, to)
                    cursor += to - from
                }
                offset = chunkEnd
                if (offset >= e) break
            }
            return out
        }
    }

    private var lastLevelPost = 0L

    private fun updateLevel(samples: FloatArray) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastLevelPost < 120) return
        lastLevelPost = now
        var sum = 0.0
        for (s in samples) sum += (s * s).toDouble()
        val rms = sqrt(sum / samples.size).toFloat()
        val level = (rms * 9f).coerceIn(0f, 1f)
        AssistantBus.update { it.copy(level = level) }
    }

    private fun createChannels() {
        val main = NotificationChannel(
            CHANNEL_MAIN, "语音助手", NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "常驻语音助手状态"
            setShowBadge(false)
            setSound(null, null)
            enableVibration(false)
        }
        notifManager.createNotificationChannel(main)
    }

    private fun buildNotification(text: String, loading: Boolean = false): Notification {
        val pending = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_MAIN)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("小记")
            .setContentText(text)
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(pending)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    private fun updateNotification(text: String) {
        if (settings.quietNow()) return
        runCatching {
            notifManager.notify(NOTIF_ID, buildNotification(text))
        }
    }

    override fun onDestroy() {
        running = false
        currentTurn?.trace?.step("服务停止")
        currentTurn?.cancelled = true
        overlay.close()
        if (Reminders.onDue === reminderListener) Reminders.onDue = null
        quietMonitor.close()
        main.removeCallbacks(retryPending)
        settings.serviceRunning = false
        stopMic()
        currentTurn?.requests?.cancel()
        asrExecutor.shutdown()
        ioExecutor.shutdownNow()
        runCatching { asrExecutor.awaitTermination(1500, TimeUnit.MILLISECONDS) }
        runCatching { speaker.release() }
        runCatching { engine.release() }
        runCatching { vectors.close() }
        runCatching { tone?.release() }
        tone = null
        runCatching { wakeLock?.release() }
        wakeLock = null
        AssistantBus.reset()
        Log.i(TAG, "服务已停止")
        super.onDestroy()
    }
}
