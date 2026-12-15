package com.metrolist.android.dj

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.koin.compose.viewmodel.koinViewModel
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private val Chassis = Color(0xFF080A0F)
private val Plate = Color(0xE6121622)
private val Cyan = Color(0xFF00E5FF)
private val Coral = Color(0xFFFF7043)
private val Green = Color(0xFF00E676)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DjMixerScreen(onClose: () -> Unit, viewModel: DjMixerViewModel = koinViewModel()) {
    val state by viewModel.state.collectAsState()
    var queueVisible by remember { mutableStateOf(false) }
    val haptics = LocalHapticFeedback.current
    BoxWithConstraints(Modifier.fillMaxSize().background(Chassis).padding(12.dp)) {
        val tablet = maxWidth >= 600.dp
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Column {
                    Text("DJ CONSOLE", color = Cyan, fontSize = 20.sp, fontWeight = FontWeight.Black)
                    Text("DUAL DECK PERFORMANCE SYSTEM", color = Color.LightGray, fontSize = 9.sp)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { queueVisible = true }) { Text("CRATE · ${state.queue.size}") }
                    TextButton(onClick = viewModel::stopDecks) { Text("■ STOP DECKS", color = Coral) }
                    TextButton(onClick = onClose) { Text("MINIMIZE") }
                }
            }
            if (tablet) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(38f)) { DeckSurface(true, state, viewModel) }
                    Column(Modifier.weight(24f)) { MixerSurface(state, viewModel) }
                    Column(Modifier.weight(38f)) { DeckSurface(false, state, viewModel) }
                }
            } else {
                DeckSurface(true, state, viewModel)
                MixerSurface(state, viewModel)
                DeckSurface(false, state, viewModel)
            }
            state.error?.let { Text(it, color = Coral) }
        }
    }
    if (queueVisible) ModalBottomSheet(onDismissRequest = { queueVisible = false }) {
        Column(Modifier.fillMaxWidth().padding(20.dp)) {
            Text("DJ QUEUE", color = Cyan, fontWeight = FontWeight.Bold)
            state.queue.forEach { song ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(song.title, modifier = Modifier.weight(1f), color = Color.White)
                    TextButton(onClick = { viewModel.loadA(song); queueVisible = false }) { Text("LOAD A") }
                    TextButton(onClick = { viewModel.loadB(song); queueVisible = false }) { Text("LOAD B") }
                }
            }
        }
    }
}

@Composable
private fun DeckSurface(isA: Boolean, state: DjMixerState, vm: DjMixerViewModel) {
    val accent = if (isA) Cyan else Coral
    val title = (if (isA) state.deckASong else state.deckBSong)?.title ?: "NO TRACK LOADED"
    val position = if (isA) state.positionA else state.positionB
    val duration = if (isA) state.durationA else state.durationB
    val playing = if (isA) state.playingA else state.playingB
    val tempo = if (isA) state.tempoA else state.tempoB
    val progress = if (duration > 0L) position.toFloat() / duration else 0f
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
        Column(Modifier.background(Plate).padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(if (isA) "DECK A" else "DECK B", color = accent, fontWeight = FontWeight.Black)
                Text(if (playing) "● PLAYING" else "STANDBY", color = if (playing) Green else Color.Gray, fontSize = 10.sp)
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                JogWheel(accent, playing, progress, Modifier.size(104.dp), onBend = { if (isA) vm.bendA(it) else vm.bendB(it) }, onScratch = { if (isA) vm.seekA(it) else vm.seekB(it) }, duration = duration, position = position)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(title, color = Color.White, fontWeight = FontWeight.Bold, maxLines = 2)
                    WaveStrip(progress, accent, if (isA) state.deckAState.waveform else state.deckBState.waveform, Modifier.fillMaxWidth().height(26.dp)) { f -> if (isA) vm.seekA((duration * f).toLong()) else vm.seekB((duration * f).toLong()) }
                    Text("BPM ${((if (isA) state.bpmA else state.bpmB) ?: 120f).let { "%.1f".format(it) }}  ·  ${"%.1f".format((tempo - 1f) * 100)}%  ·  KEY LOCK", color = accent, fontSize = 10.sp)
                    Slider(value = tempo, onValueChange = { if (isA) vm.setTempoA(it) else vm.setTempoB(it) }, valueRange = .8f..1.2f)
                    TextButton(onClick = { if (isA) vm.setTempoA(1f) else vm.setTempoB(1f) }) { Text("PITCH RESET · 1.00x") }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = { if (isA) vm.playA() else vm.playB() }) { Text(if (playing) "PAUSE" else "PLAY") }
                TextButton(onClick = { if (isA) vm.setCueA() else vm.setCueB() }) { Text("SET CUE", color = accent) }
                TextButton(onClick = { if (isA) vm.cueA() else vm.cueB() }) { Text("JUMP CUE", color = accent) }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                repeat(2) { pad ->
                    Pad("CUE ${pad + 1}", accent, Modifier.weight(1f), { vm.hotCue(isA, pad) }, { vm.clearHotCue(isA, pad) })
                }
                Pad("LOOP 4", accent, Modifier.weight(1f), { vm.loop(isA, 4) }, {})
                Pad("LOOP 8", accent, Modifier.weight(1f), { vm.loop(isA, 8) }, {})
            }
        }
    }
}

@Composable
private fun Pad(label: String, accent: Color, modifier: Modifier, onTap: () -> Unit, onLong: () -> Unit) {
    Box(modifier.clip(RoundedCornerShape(7.dp)).background(accent.copy(alpha = .13f))
        .pointerInput(label) { detectTapGestures(onTap = { onTap() }, onLongPress = { onLong() }) }
        .padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
        Text(label, color = accent, fontSize = 9.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun JogWheel(accent: Color, playing: Boolean, progress: Float, modifier: Modifier, onBend: (Float) -> Unit, onScratch: (Long) -> Unit, duration: Long, position: Long) {
    Canvas(modifier.pointerInput(playing, duration, position) {
        detectDragGestures(onDrag = { change, drag ->
            val edge = change.position.y < size.height * .18f || change.position.y > size.height * .82f
            if (edge) onBend(drag.x / size.width * .035f)
            else if (duration > 0L) onScratch((position + drag.x / size.width * duration.toFloat() * .10f).toLong().coerceIn(0L, duration))
        }, onDragEnd = { onBend(0f) })
    }) {
        val r = size.minDimension / 2f
        val c = Offset(size.width / 2f, size.height / 2f)
        drawCircle(Color(0xFF030508), r)
        drawCircle(Color(0xFF242B36), r * .91f)
        for (i in 0 until 48) {
            val a = i * (2f * PI.toFloat() / 48f)
            drawLine(Color(0xFF59616D), Offset(c.x + cos(a) * r * .68f, c.y + sin(a) * r * .68f), Offset(c.x + cos(a) * r * .85f, c.y + sin(a) * r * .85f), 1.dp.toPx())
        }
        drawCircle(accent.copy(alpha = .25f), r * .97f, style = Stroke(3.dp.toPx()))
        drawArc(accent, -90f, 360f * progress.coerceIn(0f, 1f), false, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round))
        drawCircle(Color(0xFF101722), r * .42f)
        drawCircle(accent, r * .38f, style = Stroke(2.dp.toPx()))
        drawCircle(if (playing) accent else Color.LightGray, r * .04f)
        drawLine(Color.White, Offset(c.x, c.y - r * .76f), Offset(c.x, c.y - r * .91f), 2.dp.toPx())
    }
}

@Composable
private fun WaveStrip(progress: Float, accent: Color, waveform: FloatArray, modifier: Modifier, onSeek: (Float) -> Unit) {
    Canvas(modifier.pointerInput(Unit) { detectTapGestures { onSeek((it.x / size.width).coerceIn(0f, 1f)) } }
        .pointerInput(Unit) { detectDragGestures { change, _ -> onSeek((change.position.x / size.width).coerceIn(0f, 1f)) } }) {
        repeat(52) { i ->
            val x = size.width * i / 52f
            val level = waveform.getOrElse(i * waveform.size / 52) { 0f }.coerceIn(0f, 1f)
            val h = (0.12f + level * 0.88f) * size.height
            drawLine(if (i / 52f <= progress) accent else accent.copy(alpha = .24f), Offset(x, size.height / 2 - h / 2), Offset(x, size.height / 2 + h / 2), size.width / 110f, StrokeCap.Round)
        }
        val x = size.width * progress.coerceIn(0f, 1f)
        drawLine(Color.White, Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
    }
}

@Composable
private fun MixerSurface(state: DjMixerState, vm: DjMixerViewModel) {
    val haptics = LocalHapticFeedback.current
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color(0xFF10151F)).padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("MASTER MIXER", color = Green, fontWeight = FontWeight.Black)
        Text("CROSSFADER   A  |  B", color = Color.LightGray, fontSize = 10.sp)
        Slider(value = state.crossfader, onValueChange = {
            if (kotlin.math.abs(it) < .025f) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            vm.setCrossfader(it)
        }, valueRange = -1f..1f)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("BLEND", color = if (!state.cutCurve) Green else Color.Gray)
            Switch(checked = state.cutCurve, onCheckedChange = vm::setCutCurve)
            Text("CUT", color = if (state.cutCurve) Green else Color.Gray)
        }
    }
}

internal object DjMixerNavigation {
    const val routeKey: String = "dj_mixer"
    var isOpen by mutableStateOf(false)
        private set
    fun open() { isOpen = true }
    fun close() { isOpen = false }
}

internal object DjMixerSession {
    var pendingDeckA: com.metrolist.shared.model.SongItem? = null
    var pendingDeckB: com.metrolist.shared.model.SongItem? = null
    val pendingQueue = mutableListOf<com.metrolist.shared.model.SongItem>()
    fun loadA(song: com.metrolist.shared.model.SongItem) { pendingDeckA = song }
    fun loadB(song: com.metrolist.shared.model.SongItem) { pendingDeckB = song }
    fun enqueue(song: com.metrolist.shared.model.SongItem) { pendingQueue += song }
}
