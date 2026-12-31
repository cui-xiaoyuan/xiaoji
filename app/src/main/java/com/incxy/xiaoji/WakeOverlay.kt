package com.incxy.xiaoji

import android.animation.ValueAnimator
import android.app.KeyguardManager
import android.content.Context
import android.graphics.*
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextPaint
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.OvershootInterpolator
import kotlin.math.*

/** A non-interactive window. Never launches an activity or requests keyboard focus. */
internal class WakeOverlay(private val context: Context) {
    companion object {
        // Read and written only on the UI thread.
        internal var homeVisible = false
    }

    private val main = Handler(Looper.getMainLooper())
    private val manager = context.getSystemService(WindowManager::class.java)
    private var view: WhaleCapsule? = null
    internal val attached get() = view?.isAttachedToWindow == true
    private var closed = false
    private val remove = Runnable { hide() }

    private val update = object : Runnable {
        override fun run() {
            if (homeVisible) return hide()
            val capsule = view ?: return
            val state = AssistantBus.state.value
            val locked = context.getSystemService(KeyguardManager::class.java).isKeyguardLocked
            capsule.render(state, locked)
            when (state.phase) {
                Phase.LISTENING, Phase.THINKING, Phase.SPEAKING -> main.postDelayed(this, 90)
                Phase.IDLE -> main.postDelayed(remove, if (state.reply.isNotBlank()) 3200 else 100)
                else -> hide()
            }
        }
    }

    fun show() {
        main.post {
            if (closed || homeVisible || !Settings.canDrawOverlays(context)) return@post
            main.removeCallbacks(remove)
            main.removeCallbacks(update)
            if (view == null) {
                val metrics = context.resources.displayMetrics
                val dp = metrics.density
                val params = WindowManager.LayoutParams(
                    min((326*dp).toInt(),metrics.widthPixels-(24*dp).toInt()), (84*dp).toInt(),
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                        WindowManager.LayoutParams.FLAG_SECURE,
                    PixelFormat.TRANSLUCENT
                ).apply {
                    gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                    y = (14*dp).toInt()
                    alpha = .78f
                    title = "XiaojiWake"
                }
                val capsule = WhaleCapsule(context)
                runCatching { manager.addView(capsule,params) }.onFailure { return@post }
                view = capsule
                capsule.scaleX = .55f
                capsule.scaleY = .72f
                capsule.translationY = -24*dp
                capsule.animate().scaleX(1f).scaleY(1f).translationY(0f)
                    .setInterpolator(OvershootInterpolator(1.2f)).setDuration(350).start()
            }
            update.run()
        }
    }

    private fun hide() {
        main.removeCallbacks(update)
        main.removeCallbacks(remove)
        view?.let { runCatching { manager.removeViewImmediate(it) } }
        view = null
    }

    fun close() {
        closed = true
        hide()
    }
}

internal class WhaleCapsule(context: Context) : View(context) {
    private val icon = requireNotNull(context.getDrawable(R.drawable.whale))
    private val brush = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val glass = LinearGradient(0f,6f,240f,85f,
        intArrayOf(0xff101d44.toInt(),0xff102862.toInt(),0xff071839.toInt()),null,Shader.TileMode.CLAMP)
    private var caption = "我在，等你说"
    private var followUp = false
    private var level = 0f
    private var phase = Phase.LISTENING
    private var progress = 0f
    private val motion = ValueAnimator.ofFloat(0f, 6.283185f).apply {
        duration = 1850
        repeatCount = ValueAnimator.INFINITE
        interpolator = android.view.animation.LinearInterpolator()
        addUpdateListener { progress = it.animatedValue as Float; invalidate() }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (ValueAnimator.areAnimatorsEnabled()) motion.start()
    }

    override fun onDetachedFromWindow() {
        motion.cancel()
        super.onDetachedFromWindow()
    }

    fun render(state: AssistantSnapshot, locked: Boolean) {
        followUp = state.continuing
        level = state.level
        phase = state.phase
        caption = when {
            phase == Phase.LISTENING && state.continuing && !locked && state.reply.isNotBlank() -> state.reply.replace('\n',' ')
            phase == Phase.LISTENING && state.continuing -> "还在听，可以直接追问"
            phase == Phase.LISTENING -> "我在，等你说"
            phase == Phase.THINKING -> "让我想想…"
            state.recordId != null -> if (state.recordId in RecordStore.notebook.value.pendingIds) "已暂存到手机" else "记好了"
            !locked && state.reply.isNotBlank() -> state.reply.replace('\n',' ')
            phase == Phase.SPEAKING -> "正在回答"
            else -> "随时喊我"
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val scale = min(width / 326f,height / 84f)
        canvas.save()
        canvas.translate((width-326*scale)/2, (height-84*scale)/2)
        canvas.scale(scale,scale)
        brush.shader = glass
        canvas.drawRoundRect(3f,5f,323f,79f,37f,37f,brush)
        brush.shader = null
        brush.color = 0xaaacdcff.toInt()
        brush.style = Paint.Style.STROKE
        brush.strokeWidth = 1.3f
        canvas.drawRoundRect(4f,6f,322f,78f,36f,36f,brush)
        brush.style = Paint.Style.FILL
        canvas.save()
        canvas.translate(0f,3f*sin(progress))
        canvas.rotate(5f*cos(progress),52f,43f)
        icon.setBounds(6,15,96,69)
        icon.draw(canvas)
        canvas.restore()
        brush.textSize = 13f
        brush.color = 0xff9edbff.toInt()
        canvas.drawText(if(followUp) "大肥鱼 · 可以直接追问" else "大肥鱼",103f,33f,brush)
        brush.color = Color.WHITE
        brush.textSize = 17f
        val line = TextUtils.ellipsize(caption,brush,155f,TextUtils.TruncateAt.END).toString()
        canvas.drawText(line,103f,57f,brush)
        for (i in 0..4) {
            val h = 2 + (4 + 10*level) * (1 + sin(progress*2 + i*1.3f))
            val x = 269f + i*7
            brush.color = if (i%2 == 0) 0xff90edff.toInt() else 0xffc3d4ff.toInt()
            canvas.drawRoundRect(x,42-h,x+4,42+h,2f,2f,brush)
        }
        canvas.restore()
    }
}
