package com.incxy.xiaoji.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.core.graphics.PathParser
import kotlin.random.Random

private fun shape(d: String) = PathParser.createPathFromPathData(d).asComposePath()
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
                drawPath(path, Brush.horizontalGradient(listOf(Color.White.copy(.8f),clear,Color.White.copy(.88f)),0f,400f),
                    style = Stroke(1.2f))
            }
            drawCircle(Brush.radialGradient(listOf(Color(0xDCEAFFFF),clear), Offset(68f,360f),185f),
                185f, Offset(68f,360f))
            drawCircle(Brush.radialGradient(listOf(Color(0xB2DBDCFF),clear), Offset(410f,780f),190f),
                190f, Offset(410f,780f))
            motes.forEach { (x,y,r) -> drawCircle(Color.White.copy(.57f),r,Offset(x,y)) }
        }
    }
}
