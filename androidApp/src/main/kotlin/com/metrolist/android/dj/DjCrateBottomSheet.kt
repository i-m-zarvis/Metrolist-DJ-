package com.metrolist.android.dj

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.metrolist.shared.model.SongItem
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun DjCrateBottomSheet(
    onDismiss: () -> Unit,
    vm: DjMixerViewModel,
    targetDeck: Boolean? = null,
    theme: DjBoothTheme = DjBoothTheme.CYBER_CLUB,
) {
    val s by vm.state.collectAsState()
    var tab by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    var queuedFeedback by remember { mutableStateOf(false) }
    var selectedPlaylist by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val accent = when (targetDeck) { true -> theme.deckA; false -> theme.deckB; null -> Color(0xFF00E5FF) }

    fun load(song: SongItem, deckA: Boolean) {
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        if (deckA) vm.loadA(song) else vm.loadB(song)
        if (targetDeck != null) onDismiss()
    }
    fun queue(song: SongItem) {
        vm.addToQueue(song)
        queuedFeedback = true
        scope.launch { delay(1000L); queuedFeedback = false }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Color(0xFF0B1019), contentColor = Color.White) {
        Column(Modifier.fillMaxWidth().heightIn(min = 330.dp, max = 700.dp).padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(when (targetDeck) { true -> "LOAD TO DECK A"; false -> "LOAD TO DECK B"; null -> "DJvault CRATE" },
                    color = accent, fontWeight = FontWeight.Black, fontSize = 18.sp, modifier = Modifier.weight(1f))
                if (queuedFeedback) Text("QUEUED", color = theme.deckB, fontWeight = FontWeight.Bold, fontSize = 11.sp)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                listOf("SEARCH", "LIKED", "SAVED", "LISTS", "QUEUE").forEachIndexed { index, label ->
                    val selected = tab == index
                    Box(Modifier.weight(1f).clip(RoundedCornerShape(9.dp))
                        .background(if (selected) accent.copy(alpha = .18f) else Color(0xFF172231))
                        .clickable { tab = index; if (index != 3) selectedPlaylist = null }.padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center) {
                        Text(label, color = if (selected) accent else Color.LightGray, fontSize = 9.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                }
            }
            when (tab) {
                0 -> {
                    OutlinedTextField(value = query, onValueChange = { query = it; vm.searchSongs(it) },
                        modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("YT MUSIC SEARCH") },
                        trailingIcon = { if (query.isNotEmpty()) TextButton(onClick = { query = ""; vm.searchSongs("") }) { Text("✕", color = accent) } })
                    if (s.isSearching) LinearProgressIndicator(Modifier.fillMaxWidth(), color = accent)
                    SongRows(s.searchResults, ::load, ::queue, targetDeck, accent)
                }
                1 -> SongRows(s.likedSongs, ::load, ::queue, targetDeck, accent)
                2 -> SongRows(s.downloadedSongs, ::load, ::queue, targetDeck, accent)
                3 -> {
                    if (selectedPlaylist == null) {
                        LazyColumn(Modifier.weight(1f, fill = false)) {
                            items(s.playlists, key = { it.id }) { playlist ->
                                Row(Modifier.fillMaxWidth().clickable { selectedPlaylist = playlist.id; scope.launch { vm.loadPlaylistSongs(playlist.id) } }.padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(playlist.title, fontWeight = FontWeight.Bold, maxLines = 1)
                                        Text("${playlist.songCount} tracks", color = Color.LightGray, fontSize = 11.sp)
                                    }
                                    TextButton(onClick = { vm.queuePlaylist(playlist.id); queuedFeedback = true }) { Text("QUEUE ALL", color = accent, fontSize = 10.sp) }
                                }
                            }
                        }
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { selectedPlaylist = null; vm.selectPlaylist(null) }) { Text("BACK", color = accent) }
                            Text("PLAYLIST TRACKS", fontWeight = FontWeight.Bold)
                        }
                        SongRows(s.playlistSongs, ::load, ::queue, targetDeck, accent)
                    }
                }
                else -> LazyColumn(Modifier.weight(1f, fill = false)) {
                    itemsIndexed(s.queue, key = { index, song -> "${song.id}_$index" }) { index, song ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("${index + 1}.", color = Color.Gray, fontSize = 11.sp)
                            Column(Modifier.weight(1f).padding(start = 6.dp)) {
                                Text(song.title, maxLines = 1, fontWeight = FontWeight.SemiBold)
                                Text(song.artists.joinToString(", ") { it.name }, color = Color.LightGray, fontSize = 10.sp, maxLines = 1)
                            }
                            TextButton(onClick = { if (index > 0) vm.moveQueueItem(index, index - 1) }) { Text("↑") }
                            TextButton(onClick = { if (index < s.queue.lastIndex) vm.moveQueueItem(index, index + 1) }) { Text("↓") }
                            TextButton(onClick = { load(song, true) }) { Text("[A]") }
                            TextButton(onClick = { load(song, false) }) { Text("[B]") }
                            TextButton(onClick = { vm.removeFromQueue(index) }) { Text("REMOVE", color = Color(0xFFFF7043), fontSize = 9.sp) }
                        }
                    }
                }
            }
        }
    }
}

@Composable private fun SongRows(
    songs: List<SongItem>, load: (SongItem, Boolean) -> Unit, queue: (SongItem) -> Unit,
    targetDeck: Boolean?, accent: Color,
) {
    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 450.dp)) {
        itemsIndexed(songs, key = { index, song -> "${song.id}_$index" }) { _, song ->
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                .clickable(enabled = targetDeck != null) { load(song, targetDeck == true) }
                .padding(vertical = 5.dp, horizontal = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                AsyncImage(model = song.thumbnail, contentDescription = null,
                    modifier = Modifier.size(40.dp).clip(RoundedCornerShape(7.dp)))
                Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                    Text(song.title, fontWeight = FontWeight.SemiBold, maxLines = 1, fontSize = 12.sp)
                    Text(song.artists.joinToString(", ") { it.name }, color = Color.LightGray, fontSize = 10.sp, maxLines = 1)
                }
                TextButton(onClick = { load(song, true) }, contentPadding = PaddingValues(horizontal = 2.dp)) { Text("[A]", color = accent, fontSize = 10.sp) }
                TextButton(onClick = { load(song, false) }, contentPadding = PaddingValues(horizontal = 2.dp)) { Text("[B]", color = accent, fontSize = 10.sp) }
                TextButton(onClick = { queue(song) }, contentPadding = PaddingValues(horizontal = 2.dp)) { Text("[+Q]", color = Color(0xFF64DCA0), fontSize = 10.sp) }
            }
        }
    }
}
