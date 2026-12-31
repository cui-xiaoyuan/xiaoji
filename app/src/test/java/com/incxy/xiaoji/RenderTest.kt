package com.incxy.xiaoji
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.incxy.xiaoji.ui.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w393dp-h852dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RenderTest {
    private val notes = Notebook(listOf(
        VoiceRecord("2026-11-03 10:15", 1, "周六去花市买一盆薄荷。", ""),
        VoiceRecord("2026-11-04 12:32", 2, "备用钥匙在玄关第二个抽屉。", "帮我记一下备用钥匙放玄关第二个抽屉"),
        VoiceRecord("2026-11-05 18:24", 3, "傍晚去河边拍日落。", "", id = "last")
    ), setOf("last"))

    private val today=java.time.LocalDate.now(Recall.zone)
    private val sample=InsightData(listOf(
        Entry("demo01","daily",today.toString(),"","","",mapOf("训练内容" to "已完成坐姿划船3组（每组20公斤12次）",
            "体重（kg）" to "68.3","早餐" to "燕麦和鸡蛋"),1,false,1),
        Entry("demo02","voice",today.toString(),"","","昨晚睡了七个小时半",emptyMap(),1,false,2),
        Entry("demo03","voice",today.toString(),"","","个人画像，偏好，喜欢简短的回答",emptyMap(),1,false,3),
        Entry("demo04","voice",today.toString(),"","","个人画像，关注重点，作息",emptyMap(),1,false,4),
        Entry("demo05","voice",today.toString(),"","","个人画像，训练条件，在家练习",emptyMap(),1,false,5)),today)
    private val reviewExample=listOf(
        PortraitChange("偏好",PortraitSource("old",1,"2026-10-03","喜欢喝咖啡"),"不喜欢喝咖啡",
            "新说法与当前画像可能不一致",listOf(PortraitSource("n",1,"2026-11-05","我现在不喜欢喝咖啡了")),true),
        PortraitChange("生活习惯",null,"晚饭后散步","最近有 3 天提到同一件事",
            listOf(5,3,2).map { PortraitSource("n$it",1,"2026-11-0$it","晚饭后散步了半小时") },false))
    @Test fun reviewPage() = render("portrait-review") {
        InsightPanel(Settings(androidx.compose.ui.platform.LocalContext.current),{},
            Finding("偏好 · 喜欢喝咖啡\n训练条件 · 在家练习","示例"),"画像",reviewExample)
    }
    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi")
    fun reviewSmall() = render("portrait-review-small") {
        InsightPanel(Settings(androidx.compose.ui.platform.LocalContext.current),{},Insights.portrait(sample),"画像",reviewExample.reversed())
    }
    @Test fun reviewHome() = render("portrait-review-home") {
        AssistantScreen(AssistantSnapshot(phase = Phase.IDLE),notes,true,{},{},{},{},reviewCount=2)
    }
    @Test fun insightPage() = render("insights") {
        InsightPanel(Settings(androidx.compose.ui.platform.LocalContext.current),{},
            Insights.report(sample,Dates(today.minusDays(today.dayOfWeek.value-1L),today)))
    }
    @Test fun portraitPage() = render("portrait") {
        InsightPanel(Settings(androidx.compose.ui.platform.LocalContext.current),{},Insights.portrait(sample),"画像")
    }
    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi")
    fun smallInsights() = render("insights-small") {
        InsightPanel(Settings(androidx.compose.ui.platform.LocalContext.current),{},Insights.report(sample,Dates(today,today)),"日报")
    }

    @Test fun capsule() {
        val whale = WhaleCapsule(org.robolectric.RuntimeEnvironment.getApplication())
        whale.render(AssistantSnapshot(phase = Phase.LISTENING, level = .55f), false)
        val b = Bitmap.createBitmap(978,252,Bitmap.Config.ARGB_8888)
        whale.layout(0,0,978,252)
        whale.draw(Canvas(b))
        File("build/capsule.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG,100,it) }
        val anim = WhaleCapsule::class.java.getDeclaredField("motion").apply { isAccessible = true }
            .get(whale) as android.animation.ValueAnimator
        val dir = File("build/capsule-frames").apply { mkdirs() }
        repeat(48) { frame ->
            anim.setCurrentFraction(frame / 48f)
            b.eraseColor(android.graphics.Color.TRANSPARENT)
            whale.draw(Canvas(b))
            File(dir,"$frame.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG,100,it) }
        }
    }

    @Test fun wakeLog() = render("wake-log") {
        Page("唤醒历史",{}) {
            WakeCard(WakeLog("test","a2f497",1770000000000,"连续追问","大肥鱼，我是什么时候浇的花",
                "我是什么时候浇的花","2026-02-02 08:12:06 记下的是「正在浇花」。",
                listOf("+350ms  完成本地语音识别","+660ms  AI 意图 · ARCHIVE","+960ms  已回答")),true) {}
        }
    }

    @Test fun typedConversation() = render("typed-conversation") {
        NotePanel({}) {}
    }

    @Test fun editor() = render("journal") {
        val record=VoiceRecord("2026-12-17 08:30",1L,"备用钥匙放在书房的第二个抽屉。","",version=2,canUndo=true)
        EditPanel(RecordStore(androidx.compose.ui.platform.LocalContext.current),record,
            listOf(Revision(2,"2026-12-17 08:42",record.content),Revision(1,"2026-12-17 08:30","备用钥匙放在书房。"))) {}
    }

    private val reminderTime = java.time.LocalDateTime.of(2026,12,18,9,0)
        .atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
    private val reminders = ReminderState(ReminderBook(listOf(
        Reminder("给薄荷浇水",reminderTime+86400000L,Frequency.Daily,due=reminderTime),
        Reminder("取快递",reminderTime+21600000L),Reminder("整理书架"))))

    @Test fun reminderPage() = render("reminders") { ReminderPanel(reminders,{},{}) }
    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi")
    fun smallReminderPage() = render("reminders-small") {
        ReminderPanel(reminders.copy(exact=false,notifications=false),{},{})
    }
    @Test fun reminderHome() = render("reminders-home") {
        AssistantScreen(AssistantSnapshot(phase = Phase.IDLE),notes,true,{},{},{},{},reminders=reminders)
    }

    @Test fun home() = render("home") {
        AssistantScreen(AssistantSnapshot(phase = Phase.IDLE),notes,true,{},{},{},{})
    }

    @Test fun quiet() = render("quiet") {
        AssistantScreen(AssistantSnapshot(phase = Phase.IDLE),notes,true,{},{},{},{},quiet = true)
    }

    private val mixed = VoiceRecord("2026-12-18 20:12", 1,
        "今天下班晚，没健身，晚上吃了一碗面，最近睡眠质量不太好。", "", id = "demo", version = 1)

    @Test fun library() = render("library") {
        LibraryPanel({}, LibraryPage(2,listOf(
            LibraryRow("demo1",1,"voice","个人记录","2026-12-18",mixed.content,emptyMap(),
                listOf("工作 · 已发生 · 今天下班晚","训练 · 未发生 · 没健身","饮食 · 已发生 · 晚上吃了一碗面")),
            LibraryRow("demo2",2,"project","项目","2026-12-17","完成了阳台花架的设计。", emptyMap(), emptyList()))))
    }

    @Test fun categories() = render("categories") {
        HistoryPanel(RecordStore(androidx.compose.ui.platform.LocalContext.current),
            Notebook(listOf(mixed)), mapOf(mixed.id to MemoryTags.local(mixed.content).copy(source = TagSource.Model))) {}
    }

    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi")
    fun smallCategories() = render("categories-small") {
        HistoryPanel(RecordStore(androidx.compose.ui.platform.LocalContext.current),
            Notebook(listOf(mixed)), mapOf(mixed.id to MemoryTags.local(mixed.content))) {}
    }

    @Test fun history() = render("history") {
        HistoryPanel(RecordStore(androidx.compose.ui.platform.LocalContext.current),notes) {}
    }

    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi")
    fun voiceNotes() = render("voice-notes") {
        val settings = Settings(androidx.compose.ui.platform.LocalContext.current)
        Page("设置", {}) { NotePreferences(settings) }
    }

    @Test fun settings() = render("settings") {
        SettingsPanel(Settings(androidx.compose.ui.platform.LocalContext.current),
            AssistantSnapshot(phase = Phase.IDLE, hint = "说「大肥鱼」唤醒"), true,true,true,
            {}, {}, {}, {}, {}, {}, {})
    }

    @Test fun listening() = render("listening") {
        AssistantScreen(AssistantSnapshot(phase = Phase.LISTENING,level = .78f),notes,true,{},{},{},{})
    }

    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi")
    fun small() = render("small") {
        AssistantScreen(AssistantSnapshot(phase = Phase.OFF),Notebook(),false,{},{},{},{})
    }

    @Test fun note() = render("note") {
        NotePanel({}, {})
    }

    @Test fun saved() = render("saved") {
        AssistantScreen(AssistantSnapshot(phase = Phase.IDLE,recordId = "last",
            userText = "帮我记一下，傍晚去河边拍日落",reply = notes.entries.last().content),
            notes,true,{},{},{},{})
    }

    @Test @Config(qualifiers = "w360dp-h720dp-xxhdpi")
    fun answer() = render("answer") {
        AssistantScreen(AssistantSnapshot(phase = Phase.SPEAKING, userText = "备用钥匙在哪里？",
            reply = "备用钥匙在玄关第二个抽屉。".repeat(8)),notes,true,{},{},{},{})
    }

    @Test fun everydayAnswer() = render("everyday-answer") {
        AssistantScreen(AssistantSnapshot(phase=Phase.IDLE,userText="蒸玉米从什么时候开始计时？",
            reply="水开、上汽后开始计时。",source="不应展示的调试来源"),
            notes,true,{},{},{},{})
    }

    @Test fun interrupting() = render("interrupting") {
        AssistantScreen(AssistantSnapshot(phase=Phase.SPEAKING,userText="介绍一下薄荷怎么养",
            reply="薄荷喜欢阳光，盆土表面干了再浇水。可以定期修剪，促进新枝生长。"),
            notes,true,{},{},{},{})
    }

    @Test fun conversationSettings() = render("conversation") {
        val settings = Settings(androidx.compose.ui.platform.LocalContext.current)
        Page("设置",{}) {
            VoicePreferences(settings, AssistantSnapshot(echo="系统回声消除已启用"))
        }
    }

    private fun render(name: String, screen: @androidx.compose.runtime.Composable () -> Unit) {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        activity.setContent { XiaojiTheme { screen() } }
        shadowOf(android.os.Looper.getMainLooper()).idleFor(1, java.util.concurrent.TimeUnit.SECONDS)
        val view = activity.window.decorView
        val b = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(b))
        File("build/$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG,100,it) }
    }
}
