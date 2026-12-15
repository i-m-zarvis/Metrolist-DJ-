package com.metrolist.android.dj

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.weight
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import org.koin.compose.viewmodel.koinViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DjMixerScreen(onClose: () -> Unit, viewModel: DjMixerViewModel = koinViewModel()) {
    val state by viewModel.state.collectAsState()
    val haptics = LocalHapticFeedback.current
    var queueVisible by remember { mutableStateOf(false) }
    var wasAtCenter by remember { mutableStateOf(true) }
    Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("DJ Mixer", style = MaterialTheme.typography.headlineMedium)
            TextButton(onClick = onClose) { Text("Close") }
        }
        DeckCard("DECK A", state.deckASong?.title ?: "No track loaded", viewModel::playA, viewModel::cueA, viewModel::setCueA)
        DeckCard("DECK B", state.deckBSong?.title ?: "No track loaded", viewModel::playB, viewModel::cueB, viewModel::setCueB)
        Text("CROSSFADER")
        Slider(value = state.crossfader, onValueChange = {
            val center = kotlin.math.abs(it) < 0.025f
            if (center && !wasAtCenter) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            wasAtCenter = center
            viewModel.setCrossfader(it)
        }, valueRange = -1f..1f)
        Text("A                         CENTER                         B")
        Text("Deck A tempo ${(state.tempoA * 100).toInt()}% · KEY LOCK ON")
        Slider(value = state.tempoA, onValueChange = viewModel::setTempoA, valueRange = 0.8f..1.2f)
        Text("Deck B tempo ${(state.tempoB * 100).toInt()}% · KEY LOCK ON")
        Slider(value = state.tempoB, onValueChange = viewModel::setTempoB, valueRange = 0.8f..1.2f)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { viewModel.tapTempo() }) { Text("Tap Tempo") }
            Button(onClick = { viewModel.syncToTappedTempo(120.0 * state.tempoB) }) { Text("SYNC") }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Auto-Mix")
            Switch(checked = state.autoMixEnabled, onCheckedChange = { viewModel.setAutoMix(it) })
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AutoMixDuration.values().forEach { d ->
                TextButton(onClick = { viewModel.setAutoMix(state.autoMixEnabled, d) }) { Text("${d.seconds}s") }
            }
        }
        TextButton(onClick = { queueVisible = true }) { Text("DJ Queue (${state.queue.size})") }
        state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
    if (queueVisible) ModalBottomSheet(onDismissRequest = { queueVisible = false }) {
        Column(Modifier.fillMaxWidth().padding(20.dp)) {
            Text("DJ Queue", style = MaterialTheme.typography.titleLarge)
            state.queue.forEach { song ->
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(song.title, modifier = Modifier.weight(1f))
                    TextButton(onClick = { viewModel.loadA(song) }) { Text("Deck A") }
                    TextButton(onClick = { viewModel.loadB(song) }) { Text("Deck B") }
                }
            }
        }
    }
}

@Composable
private fun DeckCard(label: String, title: String, onPlay: () -> Unit, onCue: () -> Unit, onSetCue: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(label, style = MaterialTheme.typography.labelLarge)
            Text(title, style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onPlay) { Text("PLAY") }
                TextButton(onClick = onCue) { Text("CUE") }
                TextButton(onClick = onSetCue) { Text("SET CUE") }
            }
        }
    }
}

/** App-level DJ route state, observed by MetrolistApp. */
internal object DjMixerNavigation {
    const val routeKey: String = "dj_mixer"
    var isOpen by mutableStateOf(false)
        private set
    fun open() { isOpen = true }
    fun close() { isOpen = false }
}


/** Lightweight handoff from song menus; it does not create either ExoPlayer deck. */
internal object DjMixerSession {
    var pendingDeckA: com.metrolist.shared.model.SongItem? = null
    var pendingDeckB: com.metrolist.shared.model.SongItem? = null
    val pendingQueue = mutableListOf<com.metrolist.shared.model.SongItem>()
    fun loadA(song: com.metrolist.shared.model.SongItem) { pendingDeckA = song }
    fun loadB(song: com.metrolist.shared.model.SongItem) { pendingDeckB = song }
    fun enqueue(song: com.metrolist.shared.model.SongItem) { pendingQueue += song }
}
