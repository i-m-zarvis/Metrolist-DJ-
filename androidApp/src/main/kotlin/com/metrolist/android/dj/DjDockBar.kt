package com.metrolist.android.dj

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val DockCyan = Color(0xFF00E5FF)
private val DockBackground = Color(0xF00B1019)

@Composable
internal fun DjDockBar(
    state: DjMixerState,
    onOpenDecks: () -> Unit,
    onTogglePlayA: () -> Unit,
    onTogglePlayB: () -> Unit,
    modifier: Modifier = Modifier,
    bottomOffset: Dp = 8.dp,
) {
    Surface(
        modifier = modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = bottomOffset),
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, DockCyan.copy(alpha = 0.65f)),
        color = DockBackground,
        contentColor = Color.White,
        shadowElevation = 12.dp,
    ) {
        Column(
            Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    if (state.deckASong == null && state.deckBSong == null) {
                        Text("DJvault READY · TAP TO MIX", color = DockCyan, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    } else {
                        Text("A · ${state.deckASong?.title ?: "EMPTY"}", color = DockCyan, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("B · ${state.deckBSong?.title ?: "EMPTY"}", color = Color(0xFFFF9A7A), fontSize = 10.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (state.deckASong != null) TextButton(onClick = onTogglePlayA) { Text(if (state.playingA) "A ⏸" else "A ▶", color = DockCyan, fontSize = 11.sp) }
                if (state.deckBSong != null) TextButton(onClick = onTogglePlayB) { Text(if (state.playingB) "B ⏸" else "B ▶", color = Color(0xFFFF9A7A), fontSize = 11.sp) }
                TextButton(onClick = onOpenDecks) { Text("OPEN DJvault", color = DockCyan, fontWeight = FontWeight.Black, fontSize = 11.sp) }
            }
            Canvas(Modifier.fillMaxWidth().height(3.dp)) {
                val center = size.width * ((state.crossfader.coerceIn(-1f, 1f) + 1f) / 2f)
                drawLine(Color.White.copy(alpha = .14f), Offset(0f, size.height / 2), Offset(size.width, size.height / 2), size.height)
                drawLine(DockCyan, Offset(0f, size.height / 2), Offset(center, size.height / 2), size.height)
                drawLine(Color(0xFFFF7043), Offset(center, size.height / 2), Offset(size.width, size.height / 2), size.height)
                drawCircle(Color.White, radius = size.height * 1.4f, center = Offset(center, size.height / 2))
            }
        }
    }
}
