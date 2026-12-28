package com.incxy.xiaoji

import android.app.Instrumentation
import android.os.Bundle
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Offline fixtures only. Never launches an Activity, service, recorder, TTS or media player. */
class SilentProbe : Instrumentation() {
    private var mirrorOnly=false
    private var recallOnly=false
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        recallOnly=arguments?.getString("mode")=="recall"
        mirrorOnly=arguments?.getString("mode")=="memory"
        start()
    }

    override fun onStart() {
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
