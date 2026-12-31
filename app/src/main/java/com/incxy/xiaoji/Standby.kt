package com.incxy.xiaoji

import android.app.KeyguardManager
import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.widget.Toast
import java.lang.ref.WeakReference

class StandbyAdmin : DeviceAdminReceiver()

internal class StandbyOptions(private val context: Context) {
    private val prefs = context.getSharedPreferences("standby", Context.MODE_PRIVATE)
    private val admin = ComponentName(context, StandbyAdmin::class.java)
    private val policy get() = context.getSystemService(DevicePolicyManager::class.java)
    val authorized get() = policy?.isAdminActive(admin) == true
    val wake get() = prefs.getBoolean("wake_screen", false)
    val home get() = prefs.getBoolean("home", false)
    val keep get() = prefs.getBoolean("keep", true)
    val sleep get() = prefs.getBoolean("sleep", true)
    var seconds: Int
        get() = prefs.getInt("seconds",20).takeIf { it in delays } ?: 20
        set(value) {
            require(value in delays)
            prefs.edit().putInt("seconds",value).apply()
        }
    fun set(key:String, enabled:Boolean) = prefs.edit().putBoolean(key,enabled).apply()
    fun request() = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
        .putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN,admin)
        .putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION,"仅用于在小记对话结束后关闭屏幕，可随时撤销。")
    fun revoke() = policy.removeActiveAdmin(admin)
    fun lock() = policy.lockNow()
    companion object {
        val delays = listOf(10,20,30,60,120,0)
    }
}

/** Only a confirmed wake may start a session. A public activity intent alone never arms sleep. */
internal class StandbySession {
    var active = false
        private set
    var touched = false
        private set
    fun wake() { active = true; touched = false }
    fun touch() { touched = true }
    fun cancel() { active = false }
    fun delay(enabled:Boolean, seconds:Int, authorized:Boolean, onHome:Boolean):Long? =
        if (active && !touched && enabled && authorized && onHome && seconds > 0) seconds * 1000L else null
}

/** All transitions run on the main thread. Never sleep another app or an unrelated manual visit. */
internal object Standby {
    const val OPEN = "com.incxy.xiaoji.action.VOICE_HOME"
    private val main = Handler(Looper.getMainLooper())
    private var foreground = WeakReference<MainActivity>(null)
    private val session = StandbySession()
    private var pending = false
    private var opening = false
    private val expire = Runnable { if (opening) cancel() }

    fun resumed(activity:MainActivity) {
        foreground = WeakReference(activity)
        if (session.active && opening) attach(activity)
    }

    // MIUI briefly pauses and resumes the activity during a screen-on transition.
    // onStop reliably distinguishes leaving the app from that temporary pause.
    fun stopped(activity:MainActivity) {
        if (foreground.get() === activity) {
            cancel()
            foreground.clear()
        }
        activity.screenFlags(false,false)
    }

    fun userAction() {
        session.touch()
        if (pending) cancel()
    }

    private fun attach(activity:MainActivity) {
        opening = false
        main.removeCallbacks(expire)
        val options = StandbyOptions(activity)
        if (options.home) activity.voiceHome()
        activity.screenFlags(options.wake,options.keep)
        val guard = activity.getSystemService(KeyguardManager::class.java)
        if (options.wake && guard.isKeyguardLocked && !guard.isDeviceSecure) {
            guard.requestDismissKeyguard(activity,null)
        }
    }

    fun wake(context:Context) {
        cancel(clearWindow = false)
        val options = StandbyOptions(context)
        val awake = context.getSystemService(PowerManager::class.java).isInteractive
        val guard = context.getSystemService(KeyguardManager::class.java)
        if ((!awake && !options.wake) || (guard.isDeviceSecure && guard.isKeyguardLocked)) return cancel()
        val current = foreground.get()
        if (current == null && !options.home) return
        session.wake()
        if (current != null && awake) {
            attach(current)
            return
        }
        opening = true
        main.postDelayed(expire,5000)
        runCatching {
            context.startActivity(Intent(context,MainActivity::class.java).setAction(OPEN)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        }.onFailure { cancel() }
    }

    fun prepare(activity: MainActivity, intent:Intent?) {
        if (intent?.action == OPEN && opening && session.active) {
            val options = StandbyOptions(activity)
            if (options.home) activity.voiceHome()
            activity.screenFlags(options.wake,options.keep)
        }
    }

    private fun delay(activity:MainActivity):Long? {
        val options = StandbyOptions(activity)
        return session.delay(options.sleep,options.seconds,options.authorized,activity.onHome)
    }

    fun finished() {
        if (!session.active || pending) return
        val activity = foreground.get() ?: return cancel()
        val timeout = delay(activity) ?: return cancel()
        pending = true
        // Keep the home screen above the swipe-only keyguard for the whole countdown.
        // Clearing showWhenLocked here hands focus to MIUI and triggers its 10s timeout.
        activity.screenFlags(StandbyOptions(activity).wake,true)
        main.postDelayed(sleep,timeout)
    }

    private val sleep = Runnable {
        val activity = foreground.get()
        if (pending && activity != null && activity.hasWindowFocus() &&
            !activity.isInMultiWindowMode && !activity.isFinishing && delay(activity) != null &&
            AssistantBus.state.value.phase == Phase.IDLE &&
            activity.getSystemService(PowerManager::class.java).isInteractive) {
            runCatching { StandbyOptions(activity).lock() }.onFailure {
                Toast.makeText(activity,"请检查小记的设备管理权限",Toast.LENGTH_SHORT).show()
            }
        }
        cancel()
    }

    fun cancel(clearWindow:Boolean = true) {
        main.removeCallbacks(sleep)
        main.removeCallbacks(expire)
        opening = false
        pending = false
        session.cancel()
        if (clearWindow) foreground.get()?.screenFlags(false,false)
    }
}
