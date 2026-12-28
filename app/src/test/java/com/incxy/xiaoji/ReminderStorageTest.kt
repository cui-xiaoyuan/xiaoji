package com.incxy.xiaoji

import android.app.AlarmManager
import android.app.NotificationManager
import android.database.sqlite.SQLiteDatabase
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager
import java.time.ZonedDateTime
import javax.crypto.KeyGenerator

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class ReminderStorageTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private fun storage() = ReminderStorage(DeviceCipher("test"){key})
    private val start = ZonedDateTime.now().withYear(2026).withHour(12).withMinute(30).toInstant().toEpochMilli()
    private val reminder = Reminder("取快递",start+60_000)

    @Test fun ciphertextSurvivesReloadAndTamperingIsRejected() {
        SQLiteDatabase.create(null).use { db ->
            val first = storage()
            assertEquals(ReminderBook(),first.read(db))
            val book = ReminderBook(listOf(reminder,Reminder("浇花"),Reminder("开会",start+90_000,Frequency.Daily,due=start)))
            first.write(db,book)
            assertEquals(book,storage().read(db))
            val bytes=db.rawQuery("SELECT sealed FROM reminders",null).use {
                it.moveToFirst()
                it.getBlob(0)
            }
            assertFalse(String(bytes).contains(reminder.title))
            bytes[20]=(bytes[20].toInt() xor 1).toByte()
            db.execSQL("UPDATE reminders SET sealed=?",arrayOf(bytes))
            assertThrows(java.security.GeneralSecurityException::class.java) { storage().read(db) }
        }
    }

    @Test fun schedulingRestoresAfterPermissionAndCancelsStaleAlarms() {
        val alarms = shadowOf(context.getSystemService(AlarmManager::class.java))
        SQLiteDatabase.create(null).use { db ->
            ShadowAlarmManager.setCanScheduleExactAlarms(false)
            val reply = Reminders.process(context,db,storage(),ReminderCommand.Add(reminder),start)
            assertTrue(reply.message.contains("可能延迟"))
            assertEquals(1,alarms.scheduledAlarms.size)
            ShadowAlarmManager.setCanScheduleExactAlarms(true)
            Reminders.process(context,db,storage(),null,start)
            assertEquals(2,alarms.scheduledAlarms.size)
            val later=reminder.copy(next=start+600_000)
            Reminders.process(context,db,storage(),ReminderCommand.Replace(reminder,later),start)
            Reminders.process(context,db,storage(),null,start+60_000)
            assertNull(storage().read(db).items.single().due)
            assertEquals(2,alarms.scheduledAlarms.size)
            Reminders.process(context,db,storage(),ReminderCommand.Change(false,reminder.title),start+61_000)
            assertTrue(alarms.scheduledAlarms.isEmpty())
            Reminders.process(context,db,storage(),null,start+600_000)
            assertTrue(storage().read(db).items.isEmpty())
        }
    }

    @Test fun speechRequiresOptInOnlineIdleAndCurrentOccurrence() {
        val settings = Settings(context)
        val item = reminder.advance(start+60_000)
        val state = ReminderState(ReminderBook(listOf(item)))
        fun allowed(now: Long = start+60_000, idle: Boolean = true, online: Boolean = true) =
            Reminders.maySpeak(item,state,now,settings,idle,online)
        assertFalse(allowed())
        settings.reminderVoice = true
        assertTrue(allowed())
        assertFalse(allowed(online=false))
        assertFalse(allowed(idle=false))
        assertFalse(allowed(start+90_000))
        assertFalse(Reminders.maySpeak(item,ReminderState(),start+60_000,settings,true,true))
        settings.quietHours = QuietHours(0,0)
        assertFalse(allowed())
    }

    @Test fun daytimeDeliveryIsPrivateAndNeverReplayed() {
        val manager = context.getSystemService(NotificationManager::class.java)
        shadowOf(manager).setNotificationsEnabled(true)
        val settings = Settings(context)
        val now = System.currentTimeMillis()
        val minute = ZonedDateTime.now().let { it.hour*60+it.minute }
        settings.quietHours=QuietHours((minute+180)%1440,(minute+240)%1440)
        settings.reminderVoice=true
        val signals = mutableListOf<Reminder>()
        Reminders.onDue = { signals.add(it) }
        try {
            SQLiteDatabase.create(null).use { db ->
                val item = reminder.copy(next=now)
                Reminders.process(context,db,storage(),ReminderCommand.Add(item),now-60_000)
                Reminders.process(context,db,storage(),null,now,fromAlarm=true)
                assertEquals(listOf(item.advance(now)),signals)
                val post = manager.activeNotifications.single().notification
                assertFalse(post.extras.toString().contains(reminder.title))
                val channel = manager.getNotificationChannel(post.channelId)
                assertNull(channel.sound)
                assertFalse(channel.shouldVibrate())
                manager.cancelAll()
                Reminders.process(context,db,storage(),null,now+1,fromAlarm=true)
                assertEquals(1,signals.size)
                assertTrue(manager.activeNotifications.isEmpty())
            }
        } finally { Reminders.onDue=null }
    }

    @Test fun quietOrDuplicateReceiverDoesNotPost() {
        val manager = context.getSystemService(NotificationManager::class.java)
        shadowOf(manager).setNotificationsEnabled(true)
        Settings(context).quietHours=QuietHours(0,0)
        SQLiteDatabase.create(null).use { db ->
            Reminders.process(context,db,storage(),ReminderCommand.Add(reminder),start)
            Reminders.process(context,db,storage(),null,start+60_000)
            assertEquals(reminder.next,storage().read(db).items.single().due)
            Settings(context).quietHours=QuietHours(1,2)
            Reminders.process(context,db,storage(),null,start+61_000)
            assertEquals(0,manager.activeNotifications.size)
        }
    }
}
