package com.incxy.xiaoji.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.key
import com.incxy.xiaoji.inConversation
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
        if (snapshot.inConversation && (snapshot.userText.isNotBlank() || snapshot.reply.isNotBlank())) {
            key(snapshot.userText, snapshot.wakeAt) {
                Column(Modifier.align(Alignment.BottomCenter).safeDrawingPadding()
                    .padding(horizontal = 16.dp, vertical = 18.dp)
                    .widthIn(max = 560.dp).fillMaxWidth().heightIn(max = 230.dp)
                    .background(Color(0xF7FFFFFF), RoundedCornerShape(22.dp))
                    .verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    if (snapshot.userText.isNotBlank())
                        Text("我　${snapshot.userText}", color = Color(0xFF375893), fontSize = 17.sp, lineHeight = 24.sp)
                    if (snapshot.processedText.isNotBlank())
                        Text("纠正后　${snapshot.processedText}", color = Color(0xFF565E74), fontSize = 15.sp)
                    if (snapshot.reply.isNotBlank())
                        Text("小记　${snapshot.reply}", color = Color(0xFF172B50), fontSize = 17.sp, lineHeight = 25.sp)
                }
            }
        }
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
