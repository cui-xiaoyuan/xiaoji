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
import androidx.compose.runtime.rememberCoroutineScope
import com.incxy.xiaoji.ui.NotePanel
import com.incxy.xiaoji.ui.quietStatus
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

        if (intent?.action == Reminders.OPEN) page = Page.Reminders
        setContent { Content() }

        refreshPermissions()
        maybeStartService()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == Reminders.OPEN) page = Page.Reminders
    }

    override fun onResume() {
        super.onResume()
        Reminders.refresh(this)
        LocalMemory.refresh(this)
        refreshPermissions()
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

    private fun testWake() {
        if (!hasMic) {
            requestMic()
            return
        }
        runCatching {
            startService(
                Intent(this, XiaojiService::class.java)
                    .setAction(XiaojiService.ACTION_TEST_WAKE)
            )
        }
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
        val start = { if (hasMic) maybeStartService() else requestMic() }

        LaunchedEffect(store) {
            withContext(Dispatchers.IO) {
                runCatching { store.restorePending() }
                runCatching { store.restoreTask() }
            }
        }

        XiaojiTheme {
            when (page) {
                Page.Home -> AssistantScreen(snapshot, book, hasMic,
                    onMic = {
                        when (snapshot.phase) {
                            Phase.THINKING, Phase.SPEAKING -> startService(Intent(this@MainActivity,
                                XiaojiService::class.java).setAction(XiaojiService.ACTION_INTERRUPT))
                            Phase.IDLE -> testWake()
                            else -> start()
                        }
                    },
                    onWrite = { page = Page.Write },
                    reviewCount=reviews.size, onInsights = { page = Page.Insights },
                    onSettings = { page = Page.Settings }, onWakeHistory = { page = Page.Wakes },
                    reminders = reminders, onReminders = { page = Page.Reminders },
                    task = task, onTask = { page = Page.Tasks },
                    onHistory = { page = Page.History }, onRecall = { page = Page.Library }, quiet = quietStatus(settings))
                Page.Settings -> SettingsPanel(settings, snapshot, hasMic, hasNotify, hasOverlay,
                    onClose = home, onRestartService = ::restartService, onStopService = ::stopService,
                    onStartService = start, onTestSpeak = ::testSpeak,
                    onRequestNotify = ::requestNotify, onRequestOverlay = ::requestOverlay)
                Page.Reminders -> com.incxy.xiaoji.ui.ReminderPanel(reminders, home) {
                    if (!hasNotify && Build.VERSION.SDK_INT >= 33 &&
                        shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)) requestNotify()
                    else runCatching {
                        startActivity(Intent(AndroidSettings.ACTION_APP_NOTIFICATION_SETTINGS)
                            .putExtra(AndroidSettings.EXTRA_APP_PACKAGE,packageName))
                    }.onFailure { Toast.makeText(this,"请在系统设置中允许小记通知",Toast.LENGTH_LONG).show() }
                }
                Page.Insights -> com.incxy.xiaoji.ui.InsightPanel(settings,home,
                    initial=if(reviews.isEmpty()) "周报" else "画像")
                Page.Tasks -> com.incxy.xiaoji.ui.TaskPanel(store, task, home)
                Page.Wakes -> com.incxy.xiaoji.ui.WakeHistoryPanel(home)
                Page.History -> HistoryPanel(store, book, onClose = home)
                Page.Library -> com.incxy.xiaoji.ui.LibraryPanel(home)
                Page.Write -> NotePanel(home) { text ->
                    if (snapshot.phase == Phase.IDLE || snapshot.continuing) {
                        startService(Intent(this@MainActivity, XiaojiService::class.java)
                            .setAction(XiaojiService.ACTION_TEXT).putExtra("text", text))
                        home()
                    } else Toast.makeText(context, "请先启动助手并等到待命状态", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private enum class Page { Home, Write, History, Wakes, Settings, Library, Tasks, Reminders, Insights }
}
