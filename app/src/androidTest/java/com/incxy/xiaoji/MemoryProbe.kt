package com.incxy.xiaoji

import android.content.Context
import android.os.Bundle
import java.io.File
import android.os.SystemClock

/** Outputs metadata only. Never launches a service, an activity, recorder, TTS or media player. */
internal object MemoryProbe {
    fun run(ctx: Context): Bundle {
        val result=Bundle()
        try {
            check(Settings(ctx).localMemory)
            val client=MemoryClient(ctx)
            val vault=MemoryVault(ctx)
            val before=runCatching { vault.read() }.getOrNull()
            val next=(before ?: Mirror()).pull(client::syncPage)
            check(next.entries.isNotEmpty())
            if (next !== before) vault.write(next)
            val raw=File(ctx.noBackupFilesDir,"memory-v1.gcm").readBytes()
            check(!String(raw).contains("\"fields\""))
            val loaded=vault.read()
            check(loaded.entries==next.entries)
            val delta=loaded.pull(client::syncPage)
            check(delta === loaded)
            result.putInt("total",loaded.entries.size)
            result.putBoolean("unchanged",before === next)
            result.putBoolean("encryptedRoundTrip",true)
            result.putBoolean("incremental",true)
            val owner=client.ownerName()
            check(!owner.isNullOrBlank())
            val start=SystemClock.elapsedRealtime()
            val queries=listOf("你对我了解多少","上周我练了几天","那上个月呢","那我的体重呢","我最近做了哪些项目","我今天记了什么","我的腰围变化如何","我的工作记录有哪些","我的兴趣爱好是什么")
            var previous:Lookup?=null
            for(q in queries) {
                val parsed=checkNotNull(Recall.plan(q,previous))
                val finding=Recall.answer(parsed,loaded.entries)
                check(finding.answer.isNotBlank() && finding.source.isNotBlank())
                if (q==queries.first()) check(finding.answer.contains(owner))
                previous=parsed
            }
            result.putLong("localMs",SystemClock.elapsedRealtime()-start)
            result.putInt("queries",queries.size)
            result.putBoolean("success",true)
        } catch (e:Exception) {
            result.putString("failure",e.javaClass.simpleName+" at "+e.stackTrace.firstOrNull())
        }
        return result
    }
}
