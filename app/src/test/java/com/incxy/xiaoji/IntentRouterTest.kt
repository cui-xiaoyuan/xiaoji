package com.incxy.xiaoji

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class IntentRouterTest {
    @Test fun sameWordsCanBeRoutedByModelAndUnknownOutputDoesNothing() {
        val text="周末安排"
        for (route in IntentRoute.values()) {
            assertEquals(route,IntentRouter.decide(text,"无") { assertTrue(it.contains(text)); route.name })
        }
        for (bad in listOf(null,"","NOTE WEB","NOTE：已保存","DELETE"))
            assertNull(IntentRouter.decide(text,"无") { bad })
    }
    @Test fun noSearchForPrivateQuestionsAndNoSavingQueries() {
        for (text in listOf("我是谁","我把钥匙放哪了","我的工作安排","不用联网查天气","查看个人档案")) {
            assertEquals(text,IntentRoute.CLARIFY,IntentRouter.decide(text,"网页") { "WEB" })
        }
        assertEquals(IntentRoute.PASS,IntentRouter.decide("别记录这句话","无") { "NOTE" })
        assertEquals(IntentRoute.CLARIFY,IntentRouter.decide("我昨天吃了什么","记事") { "NOTE" })
        assertNull(IntentRouter.decide("密码是什么","无") { error("sensitive") })
        assertEquals(IntentRoute.NOTE,IntentRouter.decide("红色信封在第二个抽屉","档案") { "NOTE" })
        assertEquals(IntentRoute.WEB,IntentRouter.decide("鸡蛋要煮几分钟","档案") { "WEB" })
        assertEquals(IntentRoute.ARCHIVE,IntentRouter.decide("上周呢","档案") { "ARCHIVE" })
    }
}
