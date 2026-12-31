package com.incxy.xiaoji.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.PathParser

object XiaojiColors {
    val Background = Color(0xFFF3F8F4)
    val Text = Color(0xFF172F54)
    val Sub = Color(0xFF4C686A)
    val Teal = Color(0xFF2556B3)
    val Error = Color(0xFFA33420)
}

@Composable
fun XiaojiTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = lightColorScheme(
        primary = XiaojiColors.Teal, onPrimary = Color.White,
        secondary = Color(0xFF89522A), error = XiaojiColors.Error,
        background = XiaojiColors.Background, surface = XiaojiColors.Background,
        onBackground = XiaojiColors.Text, onSurface = XiaojiColors.Text,
        onSurfaceVariant = XiaojiColors.Sub
    )) { CompositionLocalProvider(LocalContentColor provides XiaojiColors.Text, content = content) }
}

private val rim = Brush.linearGradient(listOf(
    Color.White, Color(0x65FFFFFF), Color(0x32FFFFFF), Color(0xE8FFFFFF)
))
private val milk = Brush.linearGradient(listOf(Color(0xDCFFFFFF), Color(0x75FFFFFF), Color(0xAAFAFFFC)))
private val jade = Brush.verticalGradient(listOf(Color(0xFF5086FA), Color(0xFF3265DE), Color(0xFF204DAE)))

internal fun Modifier.glass(radius: Int = 28, primary: Boolean = false): Modifier {
    val shape = RoundedCornerShape(radius.dp)
    val shadowColor = Color(0xFF32746C)
    return shadow(if (primary) 12.dp else 6.dp, shape, false, shadowColor, shadowColor)
        .clip(shape)
        .background(if (primary) jade else milk)
        .border(1.dp, rim, shape)
        .drawWithCache {
            val bevel = 7.dp.toPx()
            val radiusPx = radius.dp.toPx().coerceAtMost(size.minDimension / 2)
            val shine = Brush.verticalGradient(listOf(
                Color.White.copy(if (primary) .38f else .85f), Color.Transparent
            ), endY = bevel * 1.6f)
            val underside = Brush.verticalGradient(listOf(
                Color.Transparent, Color(0x1000544C), Color(0x76FFFFFF)
            ), startY = size.height - bevel)
            val edge = Brush.linearGradient(listOf(
                Color(0xBFFFFFFF), Color.Transparent, Color(0x62FFFFFF)
            ))
            onDrawBehind {
                drawRect(shine)
                drawRect(underside)
                drawRoundRect(edge, cornerRadius = CornerRadius(radiusPx), style = Stroke(4.dp.toPx()))
            }
        }
}

@Composable
internal fun GlassButton(
    title: String, onClick: () -> Unit, primary: Boolean = false,
    enabled: Boolean = true, modifier: Modifier = Modifier, icon: Glyph? = null,
    large: Boolean = false
) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) .94f else 1f, spring(.55f, 520f), label = "按压")
    val ink = if (primary) Color.White else XiaojiColors.Teal
    Row(modifier.graphicsLayer { scaleX = scale; scaleY = scale; alpha = if (enabled) 1f else .6f }
        .glass(50, primary).clickable(source, null, enabled, role = Role.Button, onClick = onClick)
        .heightIn(min = if (large) 62.dp else 48.dp)
        .padding(horizontal = if (large) 28.dp else 19.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) {
            Symbol(icon, ink, if (large) 26 else 19)
            Spacer(Modifier.width(9.dp))
        }
        Text(title, fontSize = if (large) 18.sp else 15.sp, fontWeight = FontWeight.Medium, color = ink)
    }
}

internal enum class Glyph(val lines: String) {
    Settings("M10 2H14L14.6 4.6L17 6L19.6 5.3L21.6 8.7L19.6 10.6V13.4L21.6 15.3L19.6 18.7L17 18L14.6 19.4L14 22H10L9.4 19.4L7 18L4.4 18.7L2.4 15.3L4.4 13.4V10.6L2.4 8.7L4.4 5.3L7 6L9.4 4.6Z M15.5 12A3.5 3.5 0 1 1 8.5 12A3.5 3.5 0 1 1 15.5 12"),
    Write("M13 4H6Q3 4 3 7V18Q3 21 6 21H17Q20 21 20 18V12 M9 15L10 11L18 3Q19 2 20 3L21 4Q22 5 21 6L13 14Z M16 5L19 8"),
    Voice("M3 10V14 M7.5 6V18 M12 3V21 M16.5 7V17 M21 10V14"),
    Close("M6 6L18 18M6 18L18 6"),
    Arrow("M9 5L16 12L9 19"),
    Search("M17 10A7 7 0 1 1 3 10A7 7 0 1 1 17 10 M15 15L21 21"),
    Refresh("M20 5V11H14 M20 11A8 8 0 1 0 19 16"),
    Share("M12 15V2 M7 7L12 2L17 7 M4 12V19Q4 21 6 21H18Q20 21 20 19V12"),
    Back("M14 5L7 12L14 19")
}

@Composable
internal fun Symbol(icon: Glyph, color: Color = XiaojiColors.Text, side: Int = 22) {
    val path = remember(icon) { PathParser.createPathFromPathData(icon.lines).asComposePath() }
    Canvas(Modifier.size(side.dp)) {
        scale(size.width / 24f, pivot = Offset.Zero) {
            drawPath(path, color, style = Stroke(if (icon == Glyph.Voice) 2.6f else 1.85f,
                cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

@Composable
internal fun RoundButton(icon: Glyph, label: String, size: Int = 48, action: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) .9f else 1f, spring(.55f), label = "轻触")
    Box(Modifier.size(size.dp).graphicsLayer { scaleX = scale; scaleY = scale }.glass(50)
        .clickable(source, null, role = Role.Button, onClickLabel = label, onClick = action)
        .semantics { contentDescription = label },
        contentAlignment = Alignment.Center) { Symbol(icon) }
}
