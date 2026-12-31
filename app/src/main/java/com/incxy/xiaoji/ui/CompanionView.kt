package com.incxy.xiaoji.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.os.SystemClock
import android.view.View
import com.incxy.xiaoji.AssistantSnapshot
import com.incxy.xiaoji.Phase
import com.incxy.xiaoji.R
import com.incxy.xiaoji.WakeOverlay
import kotlin.math.*

/** All coordinates are in the original 852 x 1846 illustration. */
internal class CompanionView(context: Context) : View(context) {
    private val scene = BitmapFactory.decodeResource(resources, R.drawable.b2_scene)
    private val paper = Paint(Paint.FILTER_BITMAP_FLAG).apply {
        shader = BitmapShader(scene, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
    }
    // Extend an unmarked strip of sky up to the status bar on any aspect ratio.
    private val horizon = Paint(Paint.FILTER_BITMAP_FLAG).apply {
        shader = BitmapShader(Bitmap.createBitmap(scene,0,190,scene.width,1),
            Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
    }
    private val sky = Paint().apply {
        shader = LinearGradient(0f,0f,0f,190f,0xffc5e3ff.toInt(),0x00c5e3ff,Shader.TileMode.CLAMP)
    }
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val curve = Path()
    private val skin = RadialGradient(0f, 0f, 26f, intArrayOf(0xffffe4d9.toInt(),
        0xffffe4d9.toInt(), 0x00ffe4d9), floatArrayOf(0f,.81f,1f), Shader.TileMode.CLAMP)
    private var phase = Phase.OFF
    private var volume = 0f
    private var record: String? = null
    private var start = SystemClock.uptimeMillis()
    private var saved = -10000L
    private var visible = false

    fun render(state: AssistantSnapshot) {
        val now = SystemClock.uptimeMillis()
        if (phase != state.phase) start = now
        if (state.recordId != null && record != state.recordId) saved = now
        record = state.recordId
        phase = state.phase
        volume = state.level.coerceIn(0f, 1f)
        contentDescription = when (phase) {
            Phase.OFF -> "大肥鱼，语音未启动，可在设置中授权或启动"
            Phase.LOADING -> "大肥鱼正在准备"
            Phase.IDLE -> "大肥鱼，等待唤醒"
            Phase.LISTENING -> "大肥鱼正在听"
            Phase.THINKING -> "大肥鱼正在思考"
            Phase.SPEAKING -> "大肥鱼正在回答"
            Phase.ERROR -> "语音异常，请检查设置"
        }
        invalidate()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        visible = isVisible
        WakeOverlay.homeVisible = isVisible
        if (isVisible) invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val moving = ValueAnimator.areAnimatorsEnabled()
        val now = SystemClock.uptimeMillis()
        drawFrame(canvas, if (moving) (now-start)/1000f else 1.5f, (now-saved)/1000f)
        if (visible && moving) {
            postInvalidateDelayed(if (phase == Phase.IDLE || phase == Phase.OFF) 48L else 33L)
        } else if (visible && now-saved < 1400L) {
            postInvalidateDelayed(1400L-(now-saved))
        }
    }

    internal fun drawFrame(c: Canvas, t: Float, savedAge: Float) {
        val scale = min(c.width/852f, c.height/1640f)
        if (scale <= 0) return
        val w = c.width/scale/2
        val h = c.height/scale/2
        c.save()
        c.translate(c.width/2f, c.height/2f)
        c.scale(scale,scale)
        c.translate(-426f,-940f)
        c.drawRect(426-w,190f,426+w,940+h,paper)
        c.drawRect(426-w,940-h,426+w,190f,horizon)
        c.drawRect(426-w,940-h,426+w,190f,sky)

        // Secondary wisps follow the airflow with a small delay at the tips.
        val breeze = sin(1.5f*t)
        val drift = sin(1.5f*t-.8f)
        stroke(0x995069b7.toInt(),2.1f)
        curve.rewind()
        curve.moveTo(526f,535f)
        curve.cubicTo(605f,625f+12*breeze,720f+11*drift,561f,697f+11*drift,643f)
        curve.cubicTo(690f+11*drift,668f,655f,664f,661f,648f+7*drift)
        curve.moveTo(182f,622f)
        curve.cubicTo(120f,738f,53f+12*breeze,716f,60f+8*drift,801f)
        curve.quadTo(62f+8*drift,828f,83f,826f+10*drift)
        c.drawPath(curve,ink)
        // The little whale blinks on its own beat.
        if (t%5.6f in 3.1f..3.29f || phase == Phase.OFF) {
            for (i in 0..1) {
                c.save()
                c.translate(357f+58*i,370f+17*i)
                c.rotate(18f)
                fill(if (i==0) 0xff7b9ee9.toInt() else 0xff6387d8.toInt())
                c.drawCircle(0f,0f,7f,ink)
                arc(c,6f,0f,5f,0xff243568.toInt(),2f)
                c.restore()
            }
        }
        val happy = savedAge in .05f..1.35f && phase != Phase.LISTENING && phase != Phase.ERROR
        val blink = when {
            happy || phase == Phase.OFF -> 1f
            else -> {
                val beat = t % 10.7f
                val distance = min(min(abs(beat-2.6f),abs(beat-6.3f)),abs(beat-6.66f))
                (1.25f-distance*8f).coerceIn(0f,1f)
            }
        }
        if (blink > 0) {
            lid(c,284f,539f,-7f,18f,blink,happy)
            lid(c,375f,564f,24f,23f,blink,happy)
        }
        if (happy || phase == Phase.SPEAKING) {
            c.save()
            c.translate(308f,597f)
            c.rotate(18f)
            fill(0xffffe5da.toInt())
            c.drawOval(-13f,-11f,13f,11f,ink)
            if (phase == Phase.SPEAKING) {
                val gap = 2f+abs(sin(19*t)*cos(7*t))*8f
                fill(0xff9f4b51.toInt())
                c.drawOval(-8f,-gap,8f,gap,ink)
                fill(0xffff9593.toInt())
                c.drawOval(-5f,0f,5f,gap*.85f,ink)
            } else arc(c,10f,-2f,11f,0xffa1534d.toInt(),2.3f)
            c.restore()
        }
        when (phase) {
            Phase.LISTENING -> {
                repeat(3) { i ->
                    val u = (t*1.4f+i/3f)%1f
                    val r = 30f+(60+volume*38)*u
                    stroke(0xffe5fbff.toInt(),5f-2*u)
                    ink.alpha = (235*sin(PI*u)).toInt()
                    c.drawArc(448-r,568-r,448+r,568+r,-38f,69f,false,ink)
                }
                spray(c,t)
            }
            Phase.THINKING, Phase.LOADING -> repeat(3) { i ->
                val rise = sin(5*t-i*1.1f)
                fill(0xff6c89cf.toInt())
                c.drawCircle(560f+30*i,323-10*rise,7+2*rise,ink)
            }
            Phase.ERROR -> {
                fill(0xffb06448.toInt())
                c.drawRoundRect(565f,290f,575f,324f,5f,5f,ink)
                c.drawCircle(570f,338f,6f,ink)
            }
            else -> Unit
        }
        if (happy) {
            spray(c,savedAge)
            repeat(3) { i ->
                val x = 158f+i*244
                val y = 330f-58*savedAge-75*(i%2)
                val r = 16f*sin(PI*savedAge/1.35).toFloat()
                stroke(0xffffbf4e.toInt(),4f)
                c.drawLine(x-r,y,x+r,y,ink)
                c.drawLine(x,y-r*1.5f,x,y+r*1.5f,ink)
            }
        }
        repeat(4) { i ->
            val u = (t/11+i*.25f)%1f
            val x = (if (i%2 == 0) 43f else 804f)+18*sin(6.283f*u)
            val y = 1670-1460*u
            val r = 9f+i*3
            stroke(Color.WHITE,2f)
            ink.alpha = (140*sin(PI*u)).toInt()
            c.drawCircle(x,y,r,ink)
            ink.style = Paint.Style.FILL
            c.drawCircle(x-r*.35f,y-r*.4f,2.6f,ink)
        }
        c.restore()
    }

    private fun lid(c: Canvas,x: Float,y: Float,angle: Float,width: Float,f: Float,smile: Boolean) {
        c.save()
        c.translate(x,y)
        c.rotate(angle)
        c.save()
        c.clipRect(-29f,-27f,29f,-25+47*f)
        fill(Color.WHITE)
        ink.shader = skin
        c.drawOval(-width-5f,-24f,width+5f,24f,ink)
        ink.shader = null
        c.restore()
        arc(c,width-2,-19+23*f,if (smile) -12f else -12+24*f,0xff422748.toInt(),3.6f)
        c.restore()
    }

    private fun arc(c: Canvas, w: Float, y: Float, bend: Float, color: Int, size: Float) {
        curve.rewind()
        curve.moveTo(-w,y)
        curve.quadTo(0f,y+bend,w,y)
        stroke(color,size)
        c.drawPath(curve,ink)
    }

    private fun spray(c: Canvas,t: Float) {
        if (t > 1.2f) return
        repeat(7) { i ->
            val u = (t-.046f*(i%4))/.95f
            if (u in 0f..1f) {
                val x = 428+(i-3)*39*u
                val y = 320-(96+19*(i%3))*4*u*(1-u)+45*u
                fill(0xff72baf1.toInt())
                val r = 8*min(1f,min(u,1-u)*7)
                c.drawOval(x-r,y-r*1.3f,x+r,y+r*1.3f,ink)
                fill(Color.WHITE)
                c.drawCircle(x-r*.3f,y-r*.4f,r*.33f,ink)
            }
        }
    }

    private fun fill(color: Int) {
        ink.style = Paint.Style.FILL
        ink.color = color
    }

    private fun stroke(color: Int,width: Float) {
        ink.style = Paint.Style.STROKE
        ink.color = color
        ink.strokeWidth = width
    }
}
