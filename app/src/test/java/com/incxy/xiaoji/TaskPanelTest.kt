package com.incxy.xiaoji

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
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
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w393dp-h852dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TaskPanelTest {
    @Test fun training() = render("training","开始训练","坐姿推胸三十公斤十二次","第二组一样","第三组十次")
    @Test fun shopping() = render("shopping","新建购物清单","加上苹果、牛奶、面包","买到了牛奶")
    @Test fun diary() = render("diary","开始写日记","日记，傍晚沿河散步，看到两只白鹭。")
    @Test @Config(qualifiers = "w320dp-h640dp-xhdpi")
    fun smallTask() = render("small-task","开始训练","高位下拉十二次")
    @Test fun taskHome() = render("task-home")

    private fun render(name: String,vararg commands: String) {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        val now = System.currentTimeMillis()
        var task: TaskSession? = null
        for (cmd in commands) task = requireNotNull(Tasks.apply(task,cmd,now)).next
        val store = RecordStore(activity)
        activity.setContent { XiaojiTheme { TaskPanel(store,task) {} } }
        shadowOf(Looper.getMainLooper()).idleFor(1,TimeUnit.SECONDS)
        val view = activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width,view.height,Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        File("build/$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) }
    }
}
