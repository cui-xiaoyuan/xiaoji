package com.incxy.xiaoji

import android.app.*
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.os.Build
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.Executors

internal class ReminderStorage(private val cipher: DeviceCipher = DeviceCipher("xiaoji.reminders.v1")) {
    fun read(db: SQLiteDatabase): ReminderBook {
        db.execSQL("CREATE TABLE IF NOT EXISTS reminders(slot INTEGER PRIMARY KEY CHECK(slot=1), sealed BLOB NOT NULL)")
        return db.rawQuery("SELECT sealed FROM reminders WHERE slot=1",null).use {
            if (!it.moveToFirst()) return ReminderBook()
            val array = JSONArray(String(cipher.open(it.getBlob(0)),Charsets.UTF_8))
            ReminderBook(List(array.length()) { index ->
                val row = array.getJSONObject(index)
                Reminder(row.getString("title"),if (row.isNull("next")) null else row.getLong("next"),
                    Frequency.valueOf(row.getString("frequency")),row.getString("zone"),
                    if (row.isNull("due")) null else row.getLong("due"),row.getString("id"),row.getInt("version"))
            })
        }
    }

    fun write(db: SQLiteDatabase, book: ReminderBook) {
        val data = JSONArray()
        book.items.forEach {
            data.put(JSONObject().put("id",it.id).put("title",it.title).put("version",it.version)
                .put("zone",it.zone).put("frequency",it.frequency.name)
                .put("next",it.next ?: JSONObject.NULL).put("due",it.due ?: JSONObject.NULL))
        }
        val sealed = cipher.seal(data.toString().toByteArray())
        db.execSQL("INSERT OR REPLACE INTO reminders(slot,sealed) VALUES(1,?)",arrayOf(sealed))
    }
}

internal data class ReminderState(val book: ReminderBook = ReminderBook(), val exact: Boolean = true,
                                 val notifications: Boolean = true, val error: String = "")

internal object Reminders {
    const val OPEN = "com.incxy.xiaoji.OPEN_REMINDERS"
    const val DUE = "com.incxy.xiaoji.DUE"
    // Service subscribes only while alive. Never start a microphone service or replay missed speech.
    @Volatile var onDue: ((Reminder) -> Unit)? = null
    private const val channel = "reminders_v1"
    private const val notificationId = 1003
    private val current = MutableStateFlow(ReminderState())
    val state = current.asStateFlow()
    private val storage = ReminderStorage()
    private val executor = Executors.newSingleThreadExecutor()

    fun refresh(context: Context, fromAlarm: Boolean = false, finished: () -> Unit = {}) {
        val app = context.applicationContext
        executor.execute {
            try { run(app,fromAlarm=fromAlarm) } finally { finished() }
        }
    }

    // All writers and receivers in this process share this lock. Broadcast extras never authorize a change.
    @Synchronized
    fun run(context: Context, cmd: ReminderCommand? = null, fromAlarm: Boolean = false, valid: () -> Boolean = { true }): ReminderResult {
        if (cmd is ReminderCommand.Help) return ReminderResult(cmd.message,pending=cmd.pending)
        return try {
            SQLiteDatabase.openOrCreateDatabase(File(context.noBackupFilesDir,"reminders-v1.db"),null).use {
                process(context,it,storage,cmd,System.currentTimeMillis(),valid,fromAlarm)
            }
        } catch (_: Exception) {
            val error = "无法读写提醒，请检查存储并重新打开小记。"
            current.value = current.value.copy(error=error)
            ReminderResult(error)
        }
    }

    internal fun process(context: Context, db: SQLiteDatabase, vault: ReminderStorage,
                         cmd: ReminderCommand?, now: Long, valid: () -> Boolean = { true },
                         fromAlarm: Boolean = false): ReminderResult {
        val old = vault.read(db)
        val ready = old.advance(now)
        val (book,reply) = if (cmd != null && valid()) ready.apply(cmd,now) else ready to ReminderResult("")
        if (book != old) vault.write(db,book)
        // Only notify after persistence. A second alarm or a restart sees the advanced book.
        val alarms = context.getSystemService(AlarmManager::class.java)
        val notifications = context.getSystemService(NotificationManager::class.java)
        var exact = Build.VERSION.SDK_INT < 31 || runCatching { alarms.canScheduleExactAlarms() }.getOrDefault(false)
        var error = ""
        try {
            val intent = Intent(context,ReminderReceiver::class.java).setAction(DUE)
            fun alarm(code: Int) = PendingIntent.getBroadcast(context,code,intent,PendingIntent.FLAG_IMMUTABLE)
            val at = book.alarm
            if (at == null) {
                alarms.cancel(alarm(0))
                alarms.cancel(alarm(1))
            } else {
                // The inexact safety alarm survives revocation of exact-alarm access.
                alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,at,alarm(1))
                if (exact) {
                    try { alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,at,alarm(0)) }
                    catch (_: SecurityException) { exact = false }
                }
            }
        } catch (_: Exception) {
            error = "系统排程失败，请重新打开小记检查。"
        }
        val settings = Settings(context)
        val quiet = settings.quietHours
        val fresh = book.items.firstOrNull { item ->
            val time = item.due ?: return@firstOrNull false
            old.items.none { it.id == item.id && it.due == time } && mayNotify(time,now,quiet,fromAlarm=fromAlarm)
        }
        var enabled: Boolean
        try {
            if (book.alarm != null || book.items.any { it.due != null }) {
                notifications.createNotificationChannel(NotificationChannel(channel,"到点提醒",
                    NotificationManager.IMPORTANCE_LOW).apply { setSound(null,null); enableVibration(false) })
            }
            enabled = notifications.areNotificationsEnabled() &&
                notifications.getNotificationChannel(channel)?.importance != NotificationManager.IMPORTANCE_NONE
            if (book.items.none { it.due != null }) notifications.cancel(notificationId)
            if (enabled && fresh != null) {
                val open = Intent(context,MainActivity::class.java).setAction(OPEN)
                val note = NotificationCompat.Builder(context,channel)
                    .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                    .setContentTitle("小记 · 提醒到时间了").setContentText("打开查看待办事项")
                    .setSilent(true).setAutoCancel(true).setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                    .setContentIntent(PendingIntent.getActivity(context,0,open,PendingIntent.FLAG_IMMUTABLE)).build()
                if (!Settings(context).quietNow()) notifications.notify(notificationId,note)
            }
        } catch (_: Exception) { enabled = false }
        current.value = ReminderState(book,exact,enabled,error)
        if (fromAlarm && fresh != null && settings.reminderVoice && !settings.quietNow())
            runCatching { onDue?.invoke(fresh) }
        val added = when (cmd) {
            is ReminderCommand.Add -> cmd.item
            is ReminderCommand.Replace -> cmd.item
            else -> null
        }
        if (!reply.changed || added?.next == null) return reply
        val warning = buildString {
            if (error.isNotEmpty()) append(error)
            else if (!exact) append("没有精确闹钟权限，可能延迟。")
            if (Settings(context).quietHours.active(Instant.ofEpochMilli(added.next).atZone(ZoneId.systemDefault())))
                append("安静时段仅在小记里待查看。")
            else if (!enabled) append("通知未开启，请在小记里查看。")
        }
        return reply.copy(message=reply.message+warning)
    }

    internal fun maySpeak(item: Reminder, state: ReminderState, now: Long, settings: Settings,
                         idle: Boolean, online: Boolean): Boolean {
        val due = item.due ?: return false
        val quiet = settings.quietHours
        return idle && online && settings.reminderVoice && item in state.book.items &&
            mayNotify(due,now,quiet) && now - due < 30_000 &&
            !quiet.active(Instant.ofEpochMilli(now+5_000).atZone(ZoneId.systemDefault()))
    }

    internal fun mayNotify(due: Long, now: Long, quiet: QuietHours, zone: ZoneId = ZoneId.systemDefault(),
                           fromAlarm: Boolean = false): Boolean {
        // Allow a deferred system alarm more time than a foreground refresh. Never cross a quiet interval.
        val limit = if (fromAlarm) 3_600_000L else 120_000L
        if (now < due || now - due >= limit) return false
        return (due..now step 60_000L).none { quiet.active(Instant.ofEpochMilli(it).atZone(zone)) } &&
            !quiet.active(Instant.ofEpochMilli(now).atZone(zone))
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        Reminders.refresh(context,fromAlarm=intent.action == Reminders.DUE) { pending.finish() }
    }
}
