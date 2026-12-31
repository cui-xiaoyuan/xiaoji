package com.incxy.xiaoji

import org.junit.Assert.*
import org.junit.Test

class StandbyTest {
    @Test fun onlyConfirmedSessionsCanSleep() {
        val session=StandbySession()
        fun delay()=session.delay(true,20,true,true)
        assertNull(delay())
        session.wake()
        assertEquals(20000L,delay())
        session.touch()
        assertNull(delay())
        session.wake()
        assertEquals(20000L,delay())
        session.cancel()
        assertNull(delay())
    }

    @Test fun controlsAndAuthorization() {
        val session=StandbySession().apply { wake() }
        assertNull(session.delay(false,20,true,true))
        assertNull(session.delay(true,20,false,true))
        assertNull(session.delay(true,20,true,false))
        assertNull(session.delay(true,0,true,true))
        for (n in listOf(10,20,30,60,120))
            assertEquals(n*1000L,session.delay(true,n,true,true))
    }
}
