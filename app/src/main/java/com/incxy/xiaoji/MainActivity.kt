package com.incxy.xiaoji

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings as AndroidSettings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import kotlinx.coroutines.*
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import com.incxy.xiaoji.ui.AssistantScreen
import com.incxy.xiaoji.ui.HistoryPanel
import com.incxy.xiaoji.ui.SettingsPanel
import com.incxy.xiaoji.ui.XiaojiTheme

class MainActivity : ComponentActivity() {

    private var page by mutableStateOf(Page.Home)
    private var hasMic by mutableStateOf(false)
    private var hasNotify by mutableStateOf(false)
    private var fromSettings = false
    private var hasOverlay by mutableStateOf(false)

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        refreshPermissions()
        maybeStartService()
    }

    private val overlayLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        refreshPermissions()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)

        if (intent?.action == Reminders.OPEN) { fromSettings = false; page = Page.Reminders }
        Standby.prepare(this,intent)
        setContent { Content() }

        refreshPermissions()
        maybeStartService()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        Standby.prepare(this,intent)
        if (intent.action == Reminders.OPEN) { fromSettings = false; page = Page.Reminders }
    }

    override fun onResume() {
        super.onResume()
        Standby.resumed(this)
        Reminders.refresh(this)
        LocalMemory.refresh(this)
        refreshPermissions()
    }

    internal val onHome get() = page == Page.Home
    internal fun voiceHome() { fromSettings = false; page = Page.Home }

    @Suppress("DEPRECATION")
    internal fun screenFlags(wake:Boolean, keep:Boolean) {
        val flags = android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        if (keep) window.addFlags(flags) else window.clearFlags(flags)
        val show = wake && !getSystemService(android.app.KeyguardManager::class.java).isDeviceSecure
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(show)
            setTurnScreenOn(wake)
        } else {
            val turn = android.view.WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            val lock = android.view.WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
            if (wake) window.addFlags(turn) else window.clearFlags(turn)
            if (show) window.addFlags(lock) else window.clearFlags(lock)
        }
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        Standby.userAction()
    }

    override fun onStop() {
        Standby.stopped(this)
        super.onStop()
    }

    private fun refreshPermissions() {
        hasMic = ContextCompat.checkSelfPermission(
            this, Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        hasNotify = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                this, Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        hasOverlay = AndroidSettings.canDrawOverlays(this)
    }

    private fun requestMic() {
        val perms = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)
        } else {
            arrayOf(Manifest.permission.RECORD_AUDIO)
        }
        permissionLauncher.launch(perms)
    }

    private fun requestNotify() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissionLauncher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
        }
    }

    private fun requestOverlay() {
        runCatching {
            overlayLauncher.launch(
                Intent(
                    AndroidSettings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
            )
        }
    }

    private fun maybeStartService() {
        if (!hasMic) return
        runCatching { XiaojiService.start(this) }
            .onFailure {
                Toast.makeText(this, "启动失败：${it.message}", Toast.LENGTH_LONG).show()
            }
    }

    private fun stopService() {
        XiaojiService.stop(this)
        AssistantBus.reset()
    }

    private fun restartService() {
        XiaojiService.stop(this)
        Handler(Looper.getMainLooper()).postDelayed({
            refreshPermissions()
            maybeStartService()
        }, 800)
    }

    private fun testSpeak() {
        runCatching {
            startService(
                Intent(this, XiaojiService::class.java)
                    .setAction(XiaojiService.ACTION_TEST_SPEAK)
            )
        }
    }

    @Composable
    private fun Content() {
        val context = LocalContext.current
        val snapshot by AssistantBus.state.collectAsState()
        val settings = remember { Settings(context) }
        val store = remember { RecordStore(context) }
        val book by RecordStore.notebook.collectAsState()
        val task by RecordStore.activeTask.collectAsState()
        val reminders by Reminders.state.collectAsState()
        val reviews by PortraitReview.pending.collectAsState()
        val home = { page = Page.Home }
        val back = { page = if (fromSettings) Page.Settings else Page.Home }
        val start = { if (hasMic) maybeStartService() else requestMic() }

        LaunchedEffect(store) {
            withContext(Dispatchers.IO) {
                runCatching { store.restorePending() }
                runCatching { store.restoreTask() }
            }
        }

        XiaojiTheme {
            when (page) {
                Page.Home -> AssistantScreen(snapshot) { Standby.cancel(); fromSettings = true; page = Page.Settings }
                Page.Settings -> SettingsPanel(settings, snapshot, hasMic, hasNotify, hasOverlay,
                    onClose = home, onRestartService = ::restartService, onStopService = ::stopService,
                    onStartService = start, onTestSpeak = ::testSpeak,
                    onRequestNotify = ::requestNotify, onRequestOverlay = ::requestOverlay,
                    tools = mapOf(
                        "全部记录" to { page = Page.History },
                        "记忆库" to { page = Page.Library },
                        "提醒与待办" to { page = Page.Reminders },
                        "连续任务" to { page = Page.Tasks },
                        "分析与画像" to { page = Page.Insights },
                        "唤醒历史" to { page = Page.Wakes }
                    ))
                Page.Reminders -> com.incxy.xiaoji.ui.ReminderPanel(reminders, back) {
                    if (!hasNotify && Build.VERSION.SDK_INT >= 33 &&
                        shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)) requestNotify()
                    else runCatching {
                        startActivity(Intent(AndroidSettings.ACTION_APP_NOTIFICATION_SETTINGS)
                            .putExtra(AndroidSettings.EXTRA_APP_PACKAGE,packageName))
                    }.onFailure { Toast.makeText(this,"请在系统设置中允许小记通知",Toast.LENGTH_LONG).show() }
                }
                Page.Insights -> com.incxy.xiaoji.ui.InsightPanel(settings,back,
                    initial=if(reviews.isEmpty()) "周报" else "画像")
                Page.Tasks -> com.incxy.xiaoji.ui.TaskPanel(store, task, back)
                Page.Wakes -> com.incxy.xiaoji.ui.WakeHistoryPanel(back)
                Page.History -> HistoryPanel(store, book, onClose = back)
                Page.Library -> com.incxy.xiaoji.ui.LibraryPanel(back)
            }
        }
    }

    private enum class Page { Home, History, Wakes, Settings, Library, Tasks, Reminders, Insights }
}
