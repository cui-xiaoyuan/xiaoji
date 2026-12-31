package com.incxy.xiaoji

import android.app.Instrumentation
import android.os.Bundle
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Offline by default. A separate public-network-examples mode requires explicit invocation. The explicit standby mode launches the installed voice UI and tests screen power. */
class SilentProbe : Instrumentation() {
    private var repeatStandby=false
    private var standby=false
    private var checkPublicExamples=false
    private var mirrorOnly=false
    private var assistantOnly=false
    private var portraitOnly=false
    private var cachedPortrait=false
    private var recallOnly=false
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        repeatStandby=arguments?.getString("mode")=="standby-repeat"
        standby=repeatStandby || arguments?.getString("mode")=="standby"
        checkPublicExamples=arguments?.getString("mode")=="public-network-examples"
        assistantOnly=arguments?.getString("mode")=="assistant-read"
        cachedPortrait=arguments?.getString("mode")=="portrait-cache"
        portraitOnly=cachedPortrait || arguments?.getString("mode")=="portrait-read"
        recallOnly=arguments?.getString("mode")=="recall"
        mirrorOnly=arguments?.getString("mode")=="memory"
        start()
    }

    override fun onStart() {
        if (standby) {
            val result = Bundle()
            val ctx = targetContext
            val power = ctx.getSystemService(android.os.PowerManager::class.java)
            val engine = VoiceEngine(ctx)
            try {
                check(!power.isInteractive)
                check(StandbyOptions(ctx).authorized)
                val pcm = File(ctx.cacheDir,"standby-wake.pcm").readBytes()
                val bytes = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN)
                val audio = FloatArray(bytes.remaining()/2) { bytes.short/32768f }
                engine.loadKws(Settings(ctx).wakeThreshold)
                engine.loadAsr()
                val chunk = VoiceEngine.SAMPLE_RATE * ListeningPolicy.chunkMs / 1000
                val end = (audio.indices step chunk).first { start ->
                    engine.feedForWake(audio.copyOfRange(start,minOf(audio.size,start+chunk))) != null
                } + chunk
                check(engine.verifyWake(audio.copyOfRange(maxOf(0,end-43200),minOf(audio.size,end))) != null)
                result.putBoolean("verifiedWake",true)
                engine.release()
                runOnMainSync { Standby.wake(ctx) }
                fun waitFor(ms:Long, test:()->Boolean):Long {
                    val start=android.os.SystemClock.elapsedRealtime()
                    while (!test()) {
                        check(android.os.SystemClock.elapsedRealtime()-start < ms)
                        Thread.sleep(100)
                    }
                    return android.os.SystemClock.elapsedRealtime()-start
                }
                result.putLong("wakeMs",waitFor(10000){ power.isInteractive && WakeOverlay.homeVisible })
                waitFor(20000){ AssistantBus.state.value.phase == Phase.IDLE }
                runOnMainSync { Standby.finished() }
                val elapsed=waitFor(24000){ !power.isInteractive }
                result.putLong("sleepMs",elapsed)
                check(elapsed in 19500..22000)
                if (repeatStandby) {
                    Thread.sleep(1800)
                    runOnMainSync { Standby.wake(ctx) }
                    result.putLong("secondWakeMs",waitFor(10000){ power.isInteractive && WakeOverlay.homeVisible })
                    Thread.sleep(1500)
                    runOnMainSync { Standby.finished() }
                    Thread.sleep(3000)
                    runOnMainSync { Standby.userAction() }
                    Thread.sleep(18500)
                    check(power.isInteractive && WakeOverlay.homeVisible)
                    result.putBoolean("touchCancelled",true)
                    runOnMainSync { Standby.wake(ctx); Standby.finished() }
                    Thread.sleep(5000)
                    runOnMainSync { Standby.wake(ctx) }
                    Thread.sleep(16500)
                    check(power.isInteractive && WakeOverlay.homeVisible)
                    result.putBoolean("rewakeCancelled",true)
                    runOnMainSync { Standby.finished() }
                    val last=waitFor(24000){ !power.isInteractive }
                    result.putLong("lastSleepMs",last)
                    check(last in 19500..22000)
                }
                result.putBoolean("success",true)
            } catch (e:Exception) {
                result.putString("failure",e.javaClass.simpleName+" at "+e.stackTrace.firstOrNull())
            } finally {
                engine.release()
                finish(if(result.getBoolean("success")) -1 else 0,result)
            }
            return
        }
        if (portraitOnly) {
            // Check the installed scanner against an in-memory snapshot. Never
            // submit, dismiss, update the vault, or expose a profile or evidence.
            val result=Bundle()
            try {
                val ctx=targetContext
                check(Settings(ctx).localMemory)
                val cached=MemoryVault(ctx).read()
                val snapshot=if (cachedPortrait) cached else cached.pull(MemoryClient(ctx)::syncPage)
                result.putBoolean("serverChecked",!cachedPortrait)
                check(snapshot.entries.isNotEmpty())
                val ignored=ctx.getSharedPreferences("portrait_review",android.content.Context.MODE_PRIVATE)
                    .getStringSet("kept",emptySet()).orEmpty()
                val changes=PortraitChanges.scan(snapshot.entries,java.time.LocalDate.now(Recall.zone))
                    .filterNot { it.token in ignored }
                result.putInt("pendingCount",changes.size)
                result.putInt("possibleConflicts",changes.count { it.conflict })
                result.putBoolean("success",true)
            } catch (e:Exception) {
                result.putString("failure",e.javaClass.simpleName)
            }
            finish(if (result.getBoolean("success")) -1 else 0,result)
            return
        }
        if (assistantOnly) {
            // Read-only, empty-result check. Never write a probe row or print personal data.
            val result=Bundle()
            try {
                val client=MemoryClient(targetContext)
                check(client.connected && client.paired)
                val page=LibraryApi(client).find(java.util.UUID.randomUUID().toString())
                check(page.total==0 && page.rows.isEmpty())
                result.putBoolean("authenticatedLookup",true)
                val settings=Settings(targetContext)
                result.putBoolean("modelConfigured",settings.apiKey.isNotBlank())
                result.putBoolean("categories",settings.aiCategories)
                result.putBoolean("personalAnswers",settings.personalAnswers)
                result.putBoolean("followUp",settings.followUp)
                result.putBoolean("success",true)
            } catch (e:Exception) {
                result.putString("failure",e.javaClass.simpleName)
            }
            finish(if (result.getBoolean("success")) -1 else 0,result)
            return
        }
        if (checkPublicExamples) {
            // Separate opt-in, billable live check. No microphone, no access to notes.
            val settings=Settings(targetContext)
            val result=Bundle()
            val checks=ConnectionCheck.run(targetContext,settings)
            result.putString("model",checks.firstOrNull { it.startsWith("模型") }?.substringAfterLast(" · "))
            result.putString("search",checks.firstOrNull { it.startsWith("网页搜索") }?.substringAfterLast(" · "))
            val fixture=File(targetContext.cacheDir,"synthetic-english-30.pcm")
            if (fixture.isFile && settings.hybrid && settings.baseUrl=="https://api.deepseek.com") {
                val b=ByteBuffer.wrap(fixture.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
                val pcm=FloatArray(b.remaining()/2) { b.short / 32768f }
                val engine=VoiceEngine(targetContext)
                try {
                    engine.loadAsr()
                    val local=engine.recognize(pcm)
                    result.putBoolean("local_name",Terms.correct(local).contains("DeepSeek"))
                    result.putBoolean("review_eligible",Terms.review(local,true))
                } finally { engine.release() }
                val cloud=runCatching {
                    val answer=CloudSpeech.recognize(settings.apiKey,pcm,0,TurnRequests())
                    if (Recall.clean(answer).contains("deepseek")) "name_ok" else "transcribed_name_missed"
                }.getOrElse(::networkFailure)
                result.putString("asr",cloud)
            }
            finish(-1,result)
            return
        }
        if (mirrorOnly || recallOnly) {
            val summary=if(recallOnly) RecallProbe.run(targetContext) else MemoryProbe.run(targetContext)
            finish(if (summary.getBoolean("success")) -1 else 0,summary)
            return
        }
        val result = Bundle()
        val ctx = targetContext
        val engine = VoiceEngine(ctx)
        var overlay: WakeOverlay? = null
        try {
            val dir = File(ctx.cacheDir, "silent-probe")
            val fixtures = dir.listFiles().orEmpty().filter { it.extension == "pcm" }.sorted()
            require(fixtures.isNotEmpty())
            engine.loadAsr()
            for (adaptive in listOf(false,true)) {
                engine.loadKws(.15f,adaptive)
                val chunk = if (adaptive) VoiceEngine.SAMPLE_RATE * ListeningPolicy.chunkMs / 1000 else 800
                val summary = mutableListOf<String>()
                var questions = 0
                val exceptions = mutableListOf<String>()
                var standAlone = 0
                for (file in fixtures) {
                    val b = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
                    val samples = FloatArray(b.remaining()/2) { b.short / 32768f }
                    engine.resetKws()
                    var state = "-"
                    for (start in samples.indices step chunk) {
                        val stop = minOf(samples.size,start+chunk)
                        if (engine.feedForWake(samples.copyOfRange(start,stop)) == null) continue
                        val from = maxOf(0,stop - (if (adaptive) 43200 else 19200))
                        val buf = samples.copyOfRange(from,stop)
                        val verified = if (adaptive) engine.verifyWake(buf) != null
                            else Regex("大[肥飞菲非][鱼余渔于]").containsMatchIn(engine.recognize(buf).filter { it.isLetter() })
                        if (adaptive && verified) {
                            val command = engine.recognize(samples.copyOfRange(maxOf(0,stop-16000),samples.size))
                            val text = WakeDialogue.resolveShort(command) {
                                engine.recognize(samples.copyOfRange(from,samples.size))
                            }
                            val index = file.name.take(2).toInt()
                            if (index in setOf(2,15)) {
                                if (WakeDialogue.asksOwner(text)) questions++ else exceptions.add(file.name)
                            } else if (index in setOf(0,1,3,4,5)) {
                                if (WakeDialogue.nameOnly(text)) standAlone++ else exceptions.add(file.name)
                            }
                        }
                        state = if (verified) "+" else "?"
                        break
                    }
                    summary.add(file.nameWithoutExtension+state)
                }
                if (adaptive) {
                    result.putInt("ownerQuestionCount", questions)
                    result.putInt("standAloneCount", standAlone)
                    result.putString("unresolved",exceptions.joinToString())
                }
                result.putString(if (adaptive) "new" else "old",summary.joinToString(" "))
            }
            val owner = MemoryClient(ctx).ownerName()
            check(!owner.isNullOrBlank())
            val identity = WakeDialogue.identityAnswer { owner }
            check(identity.contains(owner))
            result.putBoolean("identityMatch", true)
            runOnMainSync {
                overlay = WakeOverlay(ctx)
                AssistantBus.update { it.copy(phase=Phase.LISTENING, level=.5f) }
                overlay!!.show()
            }
            Thread.sleep(900)
            runOnMainSync {
                check(overlay!!.attached)
                AssistantBus.update { it.copy(phase=Phase.THINKING) }
            }
            Thread.sleep(350)
            runOnMainSync { AssistantBus.reset() }
            Thread.sleep(500)
            runOnMainSync { check(!overlay!!.attached) }
            result.putBoolean("overlayAppearedAndRemoved",true)
            result.putBoolean("success", true)
        } catch (e: Throwable) {
            result.putString("failure", e.javaClass.simpleName + " at " + e.stackTrace.firstOrNull())
        } finally {
            runOnMainSync { overlay?.close() }
            engine.release()
            finish(if (result.getBoolean("success")) -1 else 0,result)
        }
    }
}
