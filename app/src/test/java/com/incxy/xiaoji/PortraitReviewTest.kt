package com.incxy.xiaoji

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class PortraitReviewTest {
    @Test fun keepingDoesNotPersistTextOrHideRevisions() {
        val context=RuntimeEnvironment.getApplication()
        val day=LocalDate.now(Recall.zone).toString()
        val entry=Entry("demo","voice",day,"","","我现在喜欢喝茶",emptyMap(),1,false,2)
        PortraitReview.reset(context)
        try {
            PortraitReview.refresh(context,listOf(entry))
            val item=PortraitReview.pending.value.single()
            PortraitReview.keep(context,item)
            PortraitReview.refresh(context,listOf(entry))
            assertTrue(PortraitReview.pending.value.isEmpty())
            val prefs=context.getSharedPreferences("portrait_review",0)
            assertEquals(setOf(item.token),prefs.getStringSet("kept",emptySet()))
            assertFalse(prefs.all.toString().contains("喝茶"))
            PortraitReview.refresh(context,listOf(entry.copy(version=2)))
            assertEquals(1,PortraitReview.pending.value.size)
            Settings(context).localMemory=false
            PortraitReview.refresh(context,listOf(entry.copy(version=3)))
            assertTrue(PortraitReview.pending.value.isEmpty())
        } finally {
            Settings(context).localMemory=true
            PortraitReview.reset(context)
        }
    }
}
