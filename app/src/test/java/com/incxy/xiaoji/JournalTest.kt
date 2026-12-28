package com.incxy.xiaoji

import org.junit.Test
import org.junit.Assert.*

class JournalTest {
    @Test fun numericCorrection() {
        assertEquals(Edit("replace","73.4"),Journal.command("刚才说错了，是73.4。"))
        assertEquals(Edit("replace","七十三点四"),Journal.command("记错了，应该是七十三点四"))
        assertEquals(Edit("replace","备用钥匙在书房"),Journal.command("把刚才那条改成备用钥匙在书房"))
    }
    @Test fun undoOnlyTheIntendedOperation() {
        assertEquals(Edit("undo"),Journal.command("撤销刚才那次修改"))
        assertEquals(Edit("undo"),Journal.command("撤销刚才那条记录"))
        assertEquals(Edit("clarify"),Journal.command("撤销全部记录"))
        assertEquals(Edit("supplement","盒子是蓝色的"),Journal.command("补充一下，盒子是蓝色的"))
        assertNull(Journal.command("他刚才说错了这句话"))
        assertNull(Journal.command("要撤销吗？"))
        assertNull(Journal.command("帮我记一下，明天需要修改方案"))
    }
    @Test fun shortCorrectionAndCancellation() {
        val prompt=requireNotNull(Journal.command("刚才说错了。"))
        assertEquals(Edit("replace"),prompt)
        assertEquals(Edit("replace","73.4"),Journal.continuation(prompt,"是73.4。"))
        assertEquals(Edit("replace","73.4"),Journal.command("不对，是73.4。"))
        assertNull(Journal.continuation(prompt,"取消"))
        assertNull(Journal.continuation(prompt,"撤销那条"))
        assertNull(Journal.continuation(prompt,"明天天气怎么样？"))
        assertEquals(Edit("supplement","盒盖是蓝色的"),Journal.continuation(Edit("supplement"),"盒盖是蓝色的"))
    }
    @Test fun routing() {
        for(q in listOf("今天早上体重74.3公斤","记一下，昨天腰围八十厘米","个人档案，新增爱好，摄影","午饭吃了面","灵感，测试"))
            assertTrue(q,Journal.structured(q))
        for(q in listOf("体重多少","腰围有什么变化","早餐今天应该吃什么","项目有哪些","帮我查体重","我昨天训练了几次"))
            assertFalse(q,Journal.structured(q))
    }
}
