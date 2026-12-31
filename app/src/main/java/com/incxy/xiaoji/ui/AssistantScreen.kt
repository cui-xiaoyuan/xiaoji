package com.incxy.xiaoji.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.incxy.xiaoji.AssistantSnapshot

@Composable
internal fun AssistantScreen(snapshot: AssistantSnapshot, onSettings: () -> Unit) {
    Box(Modifier.fillMaxSize()) {
        AndroidView(factory = { CompanionView(it) }, modifier = Modifier.fillMaxSize(),
            update = { it.render(snapshot) })
        IconButton(onClick = onSettings, modifier = Modifier.align(Alignment.TopEnd)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.End))
            .padding(top = 8.dp, end = 16.dp).size(52.dp)
            .semantics { contentDescription = "设置" }) {
            Symbol(Glyph.Settings, Color(0xFF50659A), 32)
        }
    }
}

@Composable
internal fun PendingLabel() {
    Text("待同步", Modifier.padding(start = 6.dp).background(Color(0xFFFFEBD2), CircleShape)
        .padding(horizontal = 9.dp, vertical = 4.dp), fontSize = 12.sp, color = Color(0xFF87410C))
}
