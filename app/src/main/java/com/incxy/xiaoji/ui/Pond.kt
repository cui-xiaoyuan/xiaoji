package com.incxy.xiaoji.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.ui.res.painterResource
import com.incxy.xiaoji.R
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.unit.dp
import androidx.core.graphics.PathParser
import com.incxy.xiaoji.Phase
import kotlin.random.Random

private fun shape(d: String) = PathParser.createPathFromPathData(d).asComposePath()
private val white = Color.White
private val clear = Color.Transparent

// Sunlit water. Each layer extends past the edges of the page.
private val swells = listOf(
    shape("M-5 270 C100 208 195 377 405 211 V855H-5Z"),
    shape("M-5 225 C110 312 208 205 405 335 V855H-5Z"),
    shape("M-5 382 C138 418 234 254 405 292 V855H-5Z"),
    shape("M-5 318 C134 315 220 487 405 367 V855H-5Z")
)
private val motes = List(90) { Random(it).run { Triple(nextFloat()*400f, nextFloat()*310f+203, nextFloat()*1.75f+.25f) } }

@Composable
internal fun Water(modifier: Modifier = Modifier) {
    Canvas(modifier.background(Brush.verticalGradient(listOf(
        Color(0xFFFBFCFF), Color(0xFFE0F4FF), Color(0xFFBCDDFB), Color(0xFFE4F0FC)
    )))) {
        scale(size.width / 400, size.height / 855, Offset.Zero) {
            drawCircle(Brush.radialGradient(listOf(Color(0xFFDEE0FF),clear), Offset(365f,102f),205f),
                205f,Offset(365f,102f))
            val shades = listOf(0x604DC3BA,0x695FD4C6,0x807D9DED,0x507AF1DA)
            swells.forEachIndexed { index, path ->
                drawPath(path, Brush.verticalGradient(listOf(Color(shades[index]),clear),220f+index*38,625f))
                drawPath(path, Brush.horizontalGradient(listOf(white.copy(.8f),clear,white.copy(.88f)),0f,400f),
                    style = Stroke(1.2f))
            }
            drawCircle(Brush.radialGradient(listOf(Color(0xDCEAFFFF),clear), Offset(68f,360f),185f),
                185f, Offset(68f,360f))
            drawCircle(Brush.radialGradient(listOf(Color(0xB2DBDCFF),clear), Offset(410f,780f),190f),
                190f, Offset(410f,780f))
            motes.forEach { (x,y,r) -> drawCircle(white.copy(.57f),r,Offset(x,y)) }
        }
    }
}

private fun DrawScope.bubble(x: Float, y: Float, radius: Float) {
    val pos = Offset(x,y)
    drawCircle(Brush.radialGradient(listOf(clear,Color(0x8CF1FFFF)),pos,radius),radius,pos)
    drawCircle(white.copy(.75f),radius,pos,style=Stroke(.85f))
    drawCircle(white,radius*.2f,pos-Offset(radius*.34f,radius*.46f))
}

@Composable
internal fun BlueWhale(phase: Phase, level: Float, modifier: Modifier = Modifier) {
    val whale = painterResource(R.drawable.whale)
    val listening = phase == Phase.LISTENING
    val tilt by animateFloatAsState(when (phase) {
        Phase.LISTENING -> 8f
        Phase.THINKING -> -7f
        Phase.SPEAKING -> 4f
        else -> 0f
    }, spring(.42f,110f), label = "抬头")
    val voice by animateFloatAsState(if (listening) level.coerceIn(0f,1f) else 0f,
        spring(.68f, 430f), label = "音量")
    Canvas(modifier.aspectRatio(300f/190)) {
        scale(size.width / 300, pivot=Offset.Zero) {
            // Localised reflection and concentric highlights beneath the fish.
            scale(1f,.18f,Offset(150f,166f)) {
                drawCircle(Brush.radialGradient(listOf(Color(0x50447769), clear), Offset(150f,166f),87f),
                    87f,Offset(150f,166f))
                repeat(3) { i ->
                    drawCircle(white.copy(.72f-i*.15f), 47f+i*32+voice*19, Offset(150f,166f),
                        style=Stroke(3f-i*.6f))
                }
            }
            bubble(25f,48f-voice*14,9f)
            bubble(48f,76f-voice*9,5f)
            bubble(41f,26f,3f)
            bubble(264f,107f,5f)
            bubble(280f,90f,2f)
            rotate(tilt+voice*4,Offset(155f,95f)) {
                with(whale) { draw(Size(300f,180f), alpha = if (phase == Phase.OFF) .65f else 1f) }
            }
        }
    }
}
