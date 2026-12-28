package com.incxy.xiaoji

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class MirrorTest {
    private fun row(id:String,n:Int) = JSONObject().put("id",id).put("seq",n)
        .put("version",n).put("kind","voice").put("body","测试记录").put("state","current")
        .put("title","记录").put("section","小记").put("extra",JSONObject())
    private fun page(seq:Int, count:Int, more:Boolean, vararg rows:JSONObject) =
        JSONObject().put("ok",true).put("after",seq).put("stamp","mark"+seq)
            .put("changes",JSONArray(rows.toList())).put("more",more).put("count",count)

    @Test fun pagedLoadAndRemoval() {
        val pages=listOf(page(1,2,true,row("a",1)),page(2,2,false,row("b",2)))
        val first=Mirror().pull { seq,_ -> pages[seq.toInt()] }
        assertEquals(first.entries,Mirror.decode(first.encode()).entries)
        val second=first.pull { _,_ -> page(3,1,false,row("a",3).put("removed",true)) }
        assertEquals("b",second.entries.single().id)
        assertEquals(2,first.entries.size)
        assertSame(second,second.pull { _,_ -> page(3,1,false) })
    }
    @Test fun resetAndFailure() {
        val original=Mirror().pull { _,_->page(7,1,false,row("old",7)) }
        val restored=original.pull { seq,_ ->
            if (seq==7L) JSONObject().put("ok",true).put("reset",true)
            else page(4,1,false,row("new",4))
        }
        assertEquals("new",restored.entries.single().id)
        assertTrue(runCatching { original.pull { _,_ -> page(8,2,false) } }.isFailure)
        assertTrue(runCatching { original.pull { _,_ -> page(7,1,true) } }.isFailure)
        assertEquals("old",original.entries.single().id)
    }
}
