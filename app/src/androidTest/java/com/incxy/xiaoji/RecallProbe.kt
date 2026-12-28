package com.incxy.xiaoji

import android.content.Context
import android.os.Bundle
import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.security.KeyStore
import java.util.UUID

/** No network, playback, mic, activities or real writes. Only report counts and checks. */
internal object RecallProbe {
    fun run(ctx:Context)=Bundle().apply {
        val alias="xiaoji.test."+UUID.randomUUID()
        val db=File(ctx.cacheDir,alias+".db")
        try {
            val cipher=DeviceCipher(alias)
            WakeArchive(db,cipher).use { archive ->
                val trace=WakeTrace("测试",write=archive::save)
                trace.step("测试识别",raw="大肥鱼我在浇花",input="我在浇花")
                val next=WakeTrace("测试追问",trace.group,archive::save)
                next.step("测试处理",reply="浇花")
            }
            WakeArchive(db,DeviceCipher(alias)).use { archive ->
                val data=archive.page(3)
                check(data.size==2 && data.first().group==data.last().group && data.first().reply=="浇花")
                check(!String(db.readBytes()).contains("浇花"))
                archive.remove(null)
                check(archive.page(5).isEmpty())
            }
            putBoolean("encryptedHistory",true)
            check(Settings(ctx).localMemory)
            val rows=MemoryVault(ctx).read().entries
            val pattern=Regex("^记一下我现在在(.{2,8})$")
            val examples=rows.filter { it.kind=="voice" && it.timestamp>0 && it.version==1 }
                .sortedByDescending { it.timestamp }.mapNotNull { r ->
                    pattern.matchEntire(Recall.clean(r.raw))?.let { r to it.groupValues[1] }
                }
            putInt("availableSamples",examples.size)
            val (entry,term)=examples.first()
            val question="我什么时候${term}的"
            check(!EventRecall.explicit(question) && Journal.command(question)==null &&
                ReminderParser.parse(question)==null && Tasks.apply(null,question,System.currentTimeMillis())==null)
            val plan=checkNotNull(Recall.plan(question))
            val found=Recall.answer(plan,rows)
            check(found.items.first().ref.startsWith(entry.id.take(8)))
            check(EventRecall.time(entry.timestamp) in found.answer)
            check(Recall.answer(checkNotNull(Recall.plan("那几点呢",plan)),rows)==found)
            putBoolean("lastTimeMatches",true)
            val before=examples.drop(1).firstOrNull { it.second==term }
            if (before!=null) {
                val prior=Recall.answer(checkNotNull(Recall.plan("那上一次呢",plan)),rows)
                check(EventRecall.time(before.first.timestamp) in prior.answer)
                putBoolean("previousTimeMatches",true)
            }
            putBoolean("success",true)
        } catch(e:Exception) {
            putString("failure",e.javaClass.simpleName+" at "+e.stackTrace.firstOrNull())
        } finally {
            SQLiteDatabase.deleteDatabase(db)
            KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(alias)
        }
    }
}
