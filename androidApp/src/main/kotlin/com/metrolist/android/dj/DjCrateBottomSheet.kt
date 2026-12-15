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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun DjCrateBottomSheet(onDismiss:()->Unit,vm:DjMixerViewModel) {
    val s by vm.state.collectAsState()
    var tab by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    val scope= rememberCoroutineScope()
    ModalBottomSheet(onDismissRequest=onDismiss,containerColor=Color(0xFF0B1019),contentColor=Color.White) {
        Column(Modifier.fillMaxWidth().heightIn(min=300.dp,max=680.dp).padding(horizontal=16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
            Text("YT MUSIC CRATE",color=Color(0xFF00E5FF),fontWeight=FontWeight.Black,fontSize=18.sp)
            PrimaryTabRow(selectedTabIndex=tab,containerColor=Color.Transparent) { listOf("SEARCH","PLAYLISTS","QUEUE").forEachIndexed { i,t->Tab(selected=tab==i,onClick={tab=i},text={Text(t)}) } }
            when(tab) {
                0 -> {
                    OutlinedTextField(value=query,onValueChange={query=it;vm.searchSongs(it)},modifier=Modifier.fillMaxWidth(),singleLine=true,label={Text("SEARCH SONGS")})
                    if(s.isSearching) LinearProgressIndicator(Modifier.fillMaxWidth())
                    SongRows(s.searchResults,vm)
                }
                1 -> {
                    if(s.selectedPlaylist==null) LazyColumn { items(s.playlists){ p->Row(Modifier.fillMaxWidth().clickable { scope.launch { vm.loadPlaylistSongs(p.id) } }.padding(vertical=10.dp),verticalAlignment=Alignment.CenterVertically){Column(Modifier.weight(1f)){Text(p.title,fontWeight=FontWeight.Bold);Text("${p.songCount} tracks",color=Color.LightGray,fontSize=11.sp)};TextButton(onClick={vm.queuePlaylist(p.id)}){Text("QUEUE ALL")}}} }
                    else { Row(verticalAlignment=Alignment.CenterVertically){TextButton(onClick={vm.selectPlaylist(null)}){Text("BACK")};Text("PLAYLIST TRACKS")};SongRows(s.playlistSongs,vm) }
                }
                else -> LazyColumn { items(s.queue.withIndex().toList(),key={it.index}) { (i,song)->Row(Modifier.fillMaxWidth().padding(vertical=5.dp),verticalAlignment=Alignment.CenterVertically){Text("${i+1}. ${song.title}",Modifier.weight(1f),maxLines=1);TextButton(onClick={vm.loadA(song)}){Text("[A]")};TextButton(onClick={vm.loadB(song)}){Text("[B]")};TextButton(onClick={vm.removeFromQueue(i)}){Text("REMOVE",color=Color(0xFFFF7043))}}} }
            }
        }
    }
}

@Composable private fun SongRows(songs:List<com.metrolist.shared.model.SongItem>,vm:DjMixerViewModel) {
    LazyColumn { itemsIndexed(songs,key={index,song -> "${song.id}_$index"}) { _, song->Row(Modifier.fillMaxWidth().padding(vertical=5.dp),verticalAlignment=Alignment.CenterVertically){Column(Modifier.weight(1f)){Text(song.title,fontWeight=FontWeight.SemiBold,maxLines=1);Text(song.artists.joinToString(", "){it.name},color=Color.LightGray,fontSize=11.sp,maxLines=1)};TextButton(onClick={vm.loadA(song)}){Text("[A]")};TextButton(onClick={vm.loadB(song)}){Text("[B]")};TextButton(onClick={vm.addToQueue(song)}){Text("[+Q]")} } } }
}
