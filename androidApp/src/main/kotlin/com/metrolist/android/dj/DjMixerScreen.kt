package com.metrolist.android.dj

import android.content.pm.ActivityInfo

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.draw.drawBehind
import kotlinx.coroutines.flow.StateFlow
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalContext
import com.metrolist.android.extensions.findActivity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import kotlinx.coroutines.isActive
import org.koin.compose.viewmodel.koinViewModel
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private enum class DjPanelTab { MIX, FX, AUTO_MIX }

@Composable
internal fun DjMixerScreen(onClose:()->Unit,viewModel:DjMixerViewModel=koinViewModel()) {
    val s by viewModel.state.collectAsState()
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    var landscape by remember { mutableStateOf(false) }
    DisposableEffect(Unit) {
        onDispose { activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
    }
    fun toggleOrientation() {
        landscape = !landscape
        activity?.requestedOrientation = if (landscape) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } else {
            ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }
    var crateTargetDeck by remember { mutableStateOf<Boolean?>(null) }
    var crateOpen by remember { mutableStateOf(false) }
    fun openCrate(target: Boolean? = null) { crateTargetDeck = target; crateOpen = true }
    var panel by remember { mutableStateOf(DjPanelTab.MIX) }
    var aboutVisible by remember { mutableStateOf(false) }
    val theme=s.boothTheme
    BoxWithConstraints(Modifier.fillMaxSize().background(theme.chassis).systemBarsPadding().padding(10.dp)) {
        PartyAuraBackdrop(viewModel.telemetry, theme, s.partyLightsEnabled)
        val tablet=maxWidth>=600.dp
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)) {
            if (tablet) {
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween) {
                    Column { Text("DJvault",color=theme.master,fontSize=20.sp,fontWeight=FontWeight.Black); Text("BY AFTAB KHAN · BUILT FOR PARTY LOVERS",color=Color.LightGray,fontSize=9.sp,fontWeight=FontWeight.Bold) }
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        MasterVu(viewModel.telemetry,theme,Modifier.width(64.dp).height(28.dp))
                        CratePill(s.queue.size,theme){openCrate()}
                        TextButton(onClick=viewModel::stopDecks) { Text("STOP DECKS",color=theme.deckB) }
                        TextButton(onClick=onClose) { Text("LIBRARY") }
                        TextButton(onClick={toggleOrientation()}) { Text(if(landscape) "PORTRAIT" else "LANDSCAPE") }
                    }
                }
            } else {
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween) {
                    Text("DJvault",color=theme.master,fontSize=18.sp,fontWeight=FontWeight.Black)
                    MasterVu(viewModel.telemetry,theme,Modifier.width(64.dp).height(26.dp))
                    TextButton(onClick=onClose) { Text("LIBRARY") }
                }
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween) {
                    CratePill(s.queue.size,theme){openCrate()}
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        TextButton(onClick={toggleOrientation()}) { Text(if(landscape) "PORTRAIT" else "LANDSCAPE") }
                        TextButton(onClick=viewModel::stopDecks) { Text("STOP DECKS",color=theme.deckB) }
                    }
                }
            }
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                listOf(DjPanelTab.MIX, DjPanelTab.FX, DjPanelTab.AUTO_MIX).forEach { tab ->
                    val label = when (tab) { DjPanelTab.MIX -> "MIX"; DjPanelTab.FX -> "FX"; DjPanelTab.AUTO_MIX -> "AUTO-MIX" }
                    Pill(label, panel == tab, { panel = tab },theme)
                }
            }
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(5.dp),verticalAlignment=Alignment.CenterVertically) {
                MiniChip("THEME: ${theme.label}",false,theme.master,Modifier.weight(1f)){viewModel.cycleBoothTheme()}
                MiniChip("PARTY",s.partyLightsEnabled,theme.master,Modifier.weight(0.55f)){viewModel.togglePartyLights()}
                MiniChip("ABOUT",false,theme.master,Modifier.weight(0.55f)){aboutVisible=true}
            }
            if(s.tracksPlayedCount>0||s.setStartedAtMs!=null) LiveSetBanner(s.setStartedAtMs,s.tracksPlayedCount,viewModel.telemetry,theme)
            if(tablet) Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.Top) {
                Column(Modifier.weight(1f)){ DeckSurface(true,s,viewModel,panel,theme,viewModel.telemetry){openCrate(it)} }
                Column(Modifier.weight(.72f)){ MixerSurface(s,viewModel,panel,theme) { openCrate() } }
                Column(Modifier.weight(1f)){ DeckSurface(false,s,viewModel,panel,theme,viewModel.telemetry){openCrate(it)} }
            } else {
                DeckSurface(true,s,viewModel,panel,theme,viewModel.telemetry){openCrate(it)}
                MixerSurface(s,viewModel,panel,theme) { openCrate() }
                DeckSurface(false,s,viewModel,panel,theme,viewModel.telemetry){openCrate(it)}
            }
            s.error?.let { Text(it,color=theme.deckB) }
        }
    }
    if(crateOpen) DjCrateBottomSheet(onDismiss={crateOpen=false},vm=viewModel,targetDeck=crateTargetDeck,theme=theme)
    if(aboutVisible) DjVaultAboutDialog(onDismiss={aboutVisible=false})
}

@Composable private fun Pill(label:String,active:Boolean,onClick:()->Unit,theme:DjBoothTheme=DjBoothTheme.CYBER_CLUB) {
    TextButton(onClick=onClick,modifier=Modifier.clip(RoundedCornerShape(8.dp)).background(if(active) theme.deckA.copy(.18f) else theme.plate)) { Text(label,color=if(active) theme.deckA else Color.LightGray,fontSize=10.sp,fontWeight=FontWeight.Bold) }
}

@Composable private fun PartyAuraBackdrop(telemetryFlow:StateFlow<DjLiveTelemetry>,theme:DjBoothTheme,enabled:Boolean) {
    if (!enabled) return
    val telemetry by telemetryFlow.collectAsState()
    val energy by animateFloatAsState(((telemetry.levelA+telemetry.levelB)*0.75f).coerceIn(0f,1f),label="partyEnergy")
    Canvas(Modifier.fillMaxSize()) {
        val radius=size.maxDimension*(0.06f+energy*0.22f)
        drawCircle(Brush.radialGradient(listOf(theme.deckA.copy(alpha=0.34f+energy*0.26f),Color.Transparent),Offset.Zero,radius),radius,Offset.Zero)
        drawCircle(Brush.radialGradient(listOf(theme.deckB.copy(alpha=0.34f+energy*0.26f),Color.Transparent),Offset(size.width,size.height),radius),radius,Offset(size.width,size.height))
    }
}
@Composable private fun MasterVu(telemetryFlow:StateFlow<DjLiveTelemetry>,theme:DjBoothTheme,modifier:Modifier=Modifier) {
    val t by telemetryFlow.collectAsState()
    Canvas(modifier) {
        val gap=3.dp.toPx(); val bars=8; val barW=(size.width-gap*(bars-1))/bars
        listOf(t.levelA,t.levelB).forEachIndexed { row,level -> repeat(bars) { i ->
            val active=i < (level.coerceIn(0f,1f)*bars).toInt()
            val c=if(i>=6) theme.deckB else if(i>=4) Color.Yellow else theme.master
            drawRoundRect(if(active)c else c.copy(alpha=.16f),Offset(i*(barW+gap),row*(size.height/2)),androidx.compose.ui.geometry.Size(barW,size.height/2-gap))
        } }
    }
}
@Composable private fun CratePill(count:Int,theme:DjBoothTheme,onClick:()->Unit) {
    Box(Modifier.clip(RoundedCornerShape(50)).background(theme.master.copy(alpha=.18f)).clickable(onClick=onClick).padding(horizontal=13.dp,vertical=8.dp)) {
        Text("+ CRATE · $count",color=theme.master,fontSize=10.sp,fontWeight=FontWeight.Black)
    }
}
@Composable private fun LiveSetBanner(startedAtMs:Long?,tracksPlayedCount:Int,telemetryFlow:StateFlow<DjLiveTelemetry>,theme:DjBoothTheme) {
    val t by telemetryFlow.collectAsState()
    if (tracksPlayedCount>0 || startedAtMs!=null) Text("LIVE SET · %02d:%02d · %d TRACKS".format(t.setElapsedSec/60L,t.setElapsedSec%60L,tracksPlayedCount),Modifier.fillMaxWidth().clip(RoundedCornerShape(7.dp)).background(theme.master.copy(alpha=0.14f)).padding(horizontal=9.dp,vertical=6.dp),color=theme.master,fontSize=9.sp,fontWeight=FontWeight.Black)
}
@Composable private fun DeckTimerChip(isA:Boolean,playing:Boolean,telemetryFlow:StateFlow<DjLiveTelemetry>,accent:Color,warnColor:Color) {
    val t by telemetryFlow.collectAsState()
    var showRemaining by remember(isA) { mutableStateOf(false) }
    val pos=if(isA)t.positionA else t.positionB
    val dur=if(isA)t.durationA else t.durationB
    val remaining=(dur-pos).coerceAtLeast(0L)
    val ms=if(showRemaining&&dur>0)remaining else pos
    val warning=dur>0L && remaining in 1L..30_000L && playing
    Box(Modifier.clip(RoundedCornerShape(6.dp)).background(if(warning)warnColor.copy(.22f) else Color(0xFF090D14)).clickable { showRemaining=!showRemaining }.padding(horizontal=7.dp,vertical=5.dp)) {
        Text((if(showRemaining&&dur>0)"-" else "")+String.format("%02d:%02d",ms/60_000L,(ms/1000L)%60L),color=if(warning)warnColor else accent,fontSize=10.sp,fontWeight=FontWeight.Bold)
    }
}
@Composable private fun DeckWaveStrip(isA:Boolean,accent:Color,telemetryFlow:StateFlow<DjLiveTelemetry>,modifier:Modifier,onSeek:(Float)->Unit) {
    val t by telemetryFlow.collectAsState()
    val waveform=if(isA)t.waveformA else t.waveformB
    val pos=if(isA)t.positionA else t.positionB
    val dur=if(isA)t.durationA else t.durationB
    val progress=if(dur>0)pos.toFloat()/dur else 0f
    Canvas(modifier.pointerInput(Unit){detectTapGestures{onSeek((it.x/size.width).coerceIn(0f,1f))}}.pointerInput(Unit){
        detectHorizontalDragGestures { change, _ -> onSeek((change.position.x/size.width).coerceIn(0f,1f)); change.consume() }
    }) {
        repeat(64){i->val x=size.width*i/64f;val level=waveform.getOrElse(i*waveform.size/64){0f}.coerceIn(0f,1f);val h=(.12f+level*.88f)*size.height;drawLine(if(i/64f<=progress)accent else accent.copy(.22f),Offset(x,size.height/2-h/2),Offset(x,size.height/2+h/2),size.width/140f,StrokeCap.Round)}
        val x=size.width*progress.coerceIn(0f,1f);drawLine(Color.White,Offset(x,0f),Offset(x,size.height),1.dp.toPx())
    }
}

@Composable private fun DeckSurface(isA:Boolean,s:DjMixerState,vm:DjMixerViewModel,panel:DjPanelTab,theme:DjBoothTheme,telemetryFlow:StateFlow<DjLiveTelemetry>,openCrate:(Boolean?)->Unit) {
    val accent=if(isA) theme.deckA else theme.deckB; val song=if(isA)s.deckASong else s.deckBSong
    val playing=if(isA)s.playingA else s.playingB; val tempo=if(isA)s.tempoA else s.tempoB
    val bpm=if(isA)s.bpmA else s.bpmB; val ds=if(isA)s.deckAState else s.deckBState
    val loading=if(isA)s.loadingA else s.loadingB
    var padMode by remember(isA) { mutableStateOf("CUES") }
    Card(Modifier.fillMaxWidth(),shape=RoundedCornerShape(14.dp),colors=CardDefaults.cardColors(containerColor=theme.plate)) {
        Column(Modifier.padding(10.dp),verticalArrangement=Arrangement.spacedBy(7.dp)) {
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(5.dp),verticalAlignment=Alignment.CenterVertically) {
                Text(if(isA)"DECK A" else "DECK B",color=accent,fontWeight=FontWeight.Black)
                Box(Modifier.clip(RoundedCornerShape(6.dp)).background(accent.copy(.20f)).clickable { openCrate(isA) }.padding(horizontal=9.dp,vertical=5.dp)) { Text("+ LOAD",color=accent,fontSize=9.sp,fontWeight=FontWeight.Black) }
                Text(if(playing)"PLAYING" else "STANDBY",color=if(playing)theme.master else Color.Gray,fontSize=9.sp)
                Spacer(Modifier.weight(1f))
                DeckTimerChip(isA,playing,telemetryFlow,accent,theme.deckB)
                MiniChip("SLIP",ds.slipMode,accent){vm.toggleSlipMode(isA)}
                MiniChip("PFL",ds.pflEnabled,theme.master){vm.togglePfl(isA)}
            }
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                JogWheel(isA,accent,playing,tempo,song?.thumbnail,song==null,telemetryFlow,s.partyLightsEnabled,Modifier.size(112.dp),onEmptyTap={openCrate(isA)},onBend={if(isA)vm.bendA(it) else vm.bendB(it)},onEnd={if(isA)vm.bendA(0f) else vm.bendB(0f)},onScratch={if(isA)vm.seekA(it) else vm.seekB(it)},onScratchStart={vm.beginSlip(isA)},onScratchEnd={vm.endSlip(isA)})
                Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)) {
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                            .then(if(song==null) Modifier.drawBehind { drawRoundRect(color=accent.copy(alpha=.75f),style=Stroke(width=1.dp.toPx(),pathEffect=PathEffect.dashPathEffect(floatArrayOf(7.dp.toPx(),4.dp.toPx())))) } else Modifier)
                            .background(if(song==null)accent.copy(alpha=.08f) else Color.Transparent)
                            .clickable { openCrate(isA) }
                            .padding(if(song==null)10.dp else 2.dp),
                        verticalArrangement=Arrangement.spacedBy(3.dp)
                    ) {
                        if(song==null) {
                            Text("+ TAP TO LOAD DECK ${if(isA)"A" else "B"}",color=accent,fontWeight=FontWeight.Black,fontSize=12.sp)
                            Text("SEARCH · LIKED · PLAYLISTS",color=Color.LightGray,fontSize=8.sp)
                        } else {
                            Text(song.title,color=Color.White,fontWeight=FontWeight.Bold,maxLines=1,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                            Text(song.artists.joinToString(", ") { it.name },color=Color.LightGray,fontSize=10.sp,maxLines=1,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        }
                        if(loading) Text("LOADING...",color=accent,fontSize=9.sp,fontWeight=FontWeight.Black)
                    }
                    DeckWaveStrip(isA,accent,telemetryFlow,Modifier.fillMaxWidth().height(30.dp)){f->
                        val t=telemetryFlow.value; val duration=if(isA)t.durationA else t.durationB
                        if(duration>0)if(isA)vm.seekA((duration*f).toLong()) else vm.seekB((duration*f).toLong())
                    }
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Text("BPM ${bpm?.let{"%.1f".format(it)} ?: "--.-"}",color=accent,fontWeight=FontWeight.Bold,fontSize=11.sp)
                        TextButton(onClick={vm.tapBpm(isA)}){Text("TAP",fontSize=9.sp)}
                        TextButton(onClick={vm.syncDeck(isA)}){Text("SYNC",fontSize=9.sp)}
                    }
                    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                        Pill("KEY",ds.keyLock,{vm.toggleKeyLock(isA)},theme)
                        Text("PITCH ${"%.2f".format(tempo)}x",color=Color.LightGray,fontSize=10.sp)
                        MiniChip(ds.pitchRange.label,true,accent){vm.cyclePitchRange(isA)}
                    }
                    Slider(value=tempo,onValueChange={if(isA)vm.setTempoA(it) else vm.setTempoB(it)},valueRange=(1f-ds.pitchRange.maxDelta)..(1f+ds.pitchRange.maxDelta))
                    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(5.dp)) {
                        TextButton(onClick={if(isA)vm.setTempoA(1f) else vm.setTempoB(1f)}){Text("PITCH RESET",fontSize=9.sp)}
                        listOf(-1,1).forEach { dir -> Box(Modifier.size(30.dp,28.dp).clip(RoundedCornerShape(6.dp)).background(Color(0xFF090D14)).pointerInput(isA,dir){detectTapGestures(onPress={vm.setPitchNudge(isA,dir);tryAwaitRelease();vm.setPitchNudge(isA,0)})},contentAlignment=Alignment.Center){Text(if(dir<0)"-" else "+",color=accent,fontWeight=FontWeight.Bold)} }
                    }
                }
            }
            if(panel==DjPanelTab.MIX) {
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceEvenly,verticalAlignment=Alignment.Top) {
                    listOf("HIGH","MID","LOW","FILTER").forEach { name ->
                        val value=when(name){"HIGH"->ds.highEq;"MID"->ds.midEq;"LOW"->ds.lowEq;else->ds.filter}
                        val range=when(name){"LOW"->-24f..6f;"MID","HIGH"->-18f..6f;else->-1f..1f}
                        val killed=when(name){"LOW"->ds.killLow;"MID"->ds.killMid;"HIGH"->ds.killHigh;else->false}
                        Column(Modifier.weight(1f),horizontalAlignment=Alignment.CenterHorizontally) {
                            RotaryKnob(name,value,if(killed)Color.Gray else accent,Modifier.size(62.dp),range.start,range.endInclusive){v->when(name){"HIGH"->vm.setHighEq(isA,v);"MID"->vm.setMidEq(isA,v);"LOW"->vm.setLowEq(isA,v);else->vm.setFilter(isA,v)}}
                            if(name!="FILTER")MiniChip("KILL",killed,if(killed)theme.deckB else Color.LightGray){vm.toggleEqKill(isA,when(name){"LOW"->0;"MID"->1;else->2})}
                        }
                    }
                }
            } else if(panel==DjPanelTab.FX) StereoFxRack(isA,ds,vm,accent)
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp),verticalAlignment=Alignment.CenterVertically) {
                Button(onClick={if(isA)vm.playA() else vm.playB()},modifier=Modifier.weight(1f)){Text(if(playing)"PAUSE" else "PLAY")}
                Box(Modifier.weight(1f).height(42.dp).clip(RoundedCornerShape(8.dp)).background(accent.copy(.18f)).pointerInput(isA){detectTapGestures(onPress={vm.previewCueStart(isA);tryAwaitRelease();vm.previewCueRelease(isA)})},contentAlignment=Alignment.Center){Text("CUE",color=accent,fontWeight=FontWeight.Bold)}
                TextButton(onClick={if(isA)vm.setCueA() else vm.setCueB()}){Text("SET CUE")}
            }
            if(panel==DjPanelTab.MIX) {
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(4.dp)){listOf("CUES","LOOP","JUMP").forEach{mode->MiniChip(mode,padMode==mode,accent){padMode=mode}}}
                when(padMode) {
                    "CUES" -> Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(5.dp)){val colors=listOf(theme.deckA,theme.master,Color(0xFFFFC107),Color(0xFFE040FB));repeat(4){pad->Pad("CUE ${pad+1}",colors[pad],Modifier.weight(1f),{vm.hotCue(isA,pad)},{vm.clearHotCue(isA,pad)},ds.hotCuesActive.getOrElse(pad){false})}}
                    "LOOP" -> Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                        val active=ds.activeLoopBeatsFloat
                        val activeLabel=when(active){0f->"";0.25f->"1/4";0.5f->"1/2";1f->"1";2f->"2";4f->"4";8f->"8";16f->"16";else->"${active}B"}
                        listOf("4B","8B","1/2x","2x","EXIT").forEach{label->MiniChip(if(active>0f&&(label=="4B"||label=="8B"))"${label} · ${activeLabel}" else label,active>0f&&((label=="4B"&&active==4f)||(label=="8B"&&active==8f)),accent,Modifier.weight(1f)){when(label){"4B"->vm.loop(isA,4);"8B"->vm.loop(isA,8);"1/2x"->vm.halveLoop(isA);"2x"->vm.doubleLoop(isA);else->vm.exitLoop(isA)}}}
                    }
                    "JUMP" -> Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(5.dp)){listOf(-4f,-1f,1f,4f).forEach{beats->MiniChip(if(beats>0)"+${beats.toInt()}" else beats.toInt().toString(),false,accent,Modifier.weight(1f)){vm.beatJump(isA,beats)}}}
                }
            }
        }
    }
}

@Composable private fun StereoFxRack(isA:Boolean,ds:DeckState,vm:DjMixerViewModel,accent:Color) {
    val haptic = LocalHapticFeedback.current
    var latch by remember(isA) { mutableStateOf(false) }
    val currentLatch by rememberUpdatedState(latch)
    val currentType by rememberUpdatedState(ds.fxType)
    val currentParam by rememberUpdatedState(ds.fxParam)
    val setType by rememberUpdatedState<(DjEffectType)->Unit>({ vm.setFxType(isA, it) })
    val setPad by rememberUpdatedState<(Float,Float)->Unit>({ x, y ->
        if (currentType == DjEffectType.NONE) setType(DjEffectType.ECHO)
        vm.setFxPad(isA, x, y)
    })
    Column(verticalArrangement=Arrangement.spacedBy(6.dp)) {
        Text("STEREO FX RACK",color=accent,fontWeight=FontWeight.Black,fontSize=10.sp)
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(3.dp)) {
            listOf(DjEffectType.ECHO,DjEffectType.REVERB,DjEffectType.FLANGER,DjEffectType.BEAT_ROLL,DjEffectType.GATE,DjEffectType.BITCRUSH).forEach { type ->
                val active = ds.fxType == type
                Box(Modifier.weight(1f).clip(RoundedCornerShape(7.dp)).background(if(active)accent.copy(.24f) else Color(0xFF090D14)).clickable { if(active)vm.clearFx(isA) else vm.setFxType(isA,type) }.padding(vertical=7.dp,horizontal=2.dp),contentAlignment=Alignment.Center) {
                    Text(type.label,color=if(active)accent else Color.LightGray,fontSize=8.sp,fontWeight=FontWeight.Bold,maxLines=1)
                }
            }
        }
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(3.dp)) {
            BeatDivision.entries.forEach { division ->
                val active = ds.beatDivision == division
                Box(Modifier.weight(1f).clip(RoundedCornerShape(7.dp)).background(if(active)accent.copy(.2f) else Color(0xFF090D14)).clickable { vm.setFxBeatDivision(isA,division) }.padding(vertical=7.dp,horizontal=2.dp),contentAlignment=Alignment.Center) {
                    Text(division.label,color=if(active)accent else Color.LightGray,fontSize=9.sp)
                }
            }
            Box(Modifier.weight(1f).clip(RoundedCornerShape(7.dp)).background(if(latch)accent.copy(.24f) else Color(0xFF090D14)).clickable {
                latch = !latch
                if (!latch) vm.setFxPad(isA,ds.fxParam,0f)
            }.padding(vertical=7.dp,horizontal=2.dp),contentAlignment=Alignment.Center) {
                Text(if(latch)"LATCH" else "HOLD",color=if(latch)accent else Color.LightGray,fontSize=9.sp,fontWeight=FontWeight.Bold)
            }
        }
        Box(Modifier.fillMaxWidth().height(108.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFF05080D))) {
            Canvas(Modifier.fillMaxSize().pointerInput(isA) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    var lastX = (down.position.x / size.width).coerceIn(0f, 1f)
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    if (currentType == DjEffectType.NONE) setType(DjEffectType.ECHO)
                    fun applyPoint(point: Offset) {
                        lastX = (point.x / size.width).coerceIn(0f, 1f)
                        setPad(lastX,(1f-point.y/size.height).coerceIn(0f,1f))
                    }
                    applyPoint(down.position)
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull() ?: break
                        applyPoint(change.position)
                        change.consume()
                        if (!change.pressed) break
                    }
                    if (!currentLatch) vm.setFxPad(isA,lastX,0f)
                }
            }) {
                val grid=Color(0xFF263241)
                for(i in 1..3) {
                    val x=size.width*i/4f; val y=size.height*i/4f
                    drawLine(grid,Offset(x,0f),Offset(x,size.height),1.dp.toPx())
                    drawLine(grid,Offset(0f,y),Offset(size.width,y),1.dp.toPx())
                }
                val px=size.width*ds.fxParam.coerceIn(0f,1f); val py=size.height*(1f-ds.fxWet.coerceIn(0f,1f))
                drawLine(accent.copy(.55f),Offset(px,0f),Offset(px,size.height),1.dp.toPx())
                drawLine(accent.copy(.55f),Offset(0f,py),Offset(size.width,py),1.dp.toPx())
                drawCircle(accent.copy(.18f),18.dp.toPx(),Offset(px,py)); drawCircle(accent,7.dp.toPx(),Offset(px,py)); drawCircle(Color.White,2.dp.toPx(),Offset(px,py))
            }
            Text("X: PARAM",Modifier.align(Alignment.TopStart).padding(5.dp),color=Color.LightGray,fontSize=8.sp)
            Text("Y: WET",Modifier.align(Alignment.BottomEnd).padding(5.dp),color=Color.LightGray,fontSize=8.sp)
        }
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
            Button(onClick={vm.triggerVinylBrake(isA)},modifier=Modifier.weight(1f),colors=ButtonDefaults.buttonColors(containerColor=if(ds.isTransitionFxActive)accent.copy(.32f) else Color(0xFF202A38)),contentPadding=PaddingValues(vertical=8.dp)) {
                Text("VINYL BRAKE",fontSize=9.sp,color=if(ds.isTransitionFxActive)accent else Color.White)
            }
            Button(onClick={vm.triggerEchoOut(isA)},modifier=Modifier.weight(1f),colors=ButtonDefaults.buttonColors(containerColor=if(ds.isTransitionFxActive)accent.copy(.32f) else Color(0xFF202A38)),contentPadding=PaddingValues(vertical=8.dp)) {
                Text("ECHO OUT",fontSize=9.sp,color=if(ds.isTransitionFxActive)accent else Color.White)
            }
        }
    }
}

@Composable private fun Pad(label:String,accent:Color,modifier:Modifier,onTap:()->Unit,onLong:()->Unit,active:Boolean=false) {
    Box(modifier.clip(RoundedCornerShape(7.dp)).background(if(active)accent.copy(.32f) else accent.copy(.12f)).pointerInput(label){detectTapGestures(onTap={onTap()},onLongPress={onLong()})}.padding(vertical=12.dp),contentAlignment=Alignment.Center){Text(label,color=accent,fontSize=9.sp,fontWeight=FontWeight.Bold)}
}

@Composable private fun JogWheel(isA:Boolean,accent:Color,playing:Boolean,tempo:Float,artworkUrl:String?,isEmpty:Boolean,telemetryFlow:StateFlow<DjLiveTelemetry>,partyLightsEnabled:Boolean,modifier:Modifier,onEmptyTap:()->Unit,onBend:(Float)->Unit,onEnd:()->Unit,onScratch:(Long)->Unit,onScratchStart:()->Unit,onScratchEnd:()->Unit) {
    val rotationState=remember { mutableFloatStateOf(0f) }
    val rotationAccumulator=remember { floatArrayOf(0f) }
    LaunchedEffect(playing,tempo) {
        if(!playing) return@LaunchedEffect
        var last=0L
        while(isActive) withFrameNanos { now ->
            if(last!=0L) { rotationAccumulator[0]=(rotationAccumulator[0]+(now-last)/1_000_000_000f*200f*tempo)%360f; rotationState.floatValue=rotationAccumulator[0] }
            last=now
        }
    }
    val scratchStart by rememberUpdatedState(onScratchStart);val scratchEnd by rememberUpdatedState(onScratchEnd)
    val bend by rememberUpdatedState(onBend);val bendEnd by rememberUpdatedState(onEnd);val scratch by rememberUpdatedState(onScratch)
    Box(modifier.then(if(isEmpty) Modifier.clickable(onClick=onEmptyTap) else Modifier),contentAlignment=Alignment.Center) {
        Canvas(Modifier.fillMaxSize().pointerInput(Unit){
            var scratching=false
            detectDragGestures(onDragStart={point->scratching=(point-Offset(size.width/2f,size.height/2f)).getDistance()<=minOf(size.width,size.height)*.38f;if(scratching)scratchStart()},
                onDrag={change,drag->val edge=(change.position-Offset(size.width/2f,size.height/2f)).getDistance()>minOf(size.width,size.height)*.38f;if(edge)bend(drag.x/size.width*.035f) else { val t=telemetryFlow.value; val duration=if(isA)t.durationA else t.durationB; val position=if(isA)t.positionA else t.positionB; if(duration>0)scratch((position+drag.x/size.width*duration*.1f).toLong().coerceIn(0L,duration)) }},
                onDragEnd={if(scratching)scratchEnd();bendEnd()},onDragCancel={if(scratching)scratchEnd();bendEnd()})
        }) {
            val r=size.minDimension/2;val center=Offset(size.width/2,size.height/2);val rotation=rotationState.floatValue
            drawCircle(Color(0xFF030508),r);drawCircle(Color(0xFF242B36),r*.91f)
            for(i in 0 until 64){val a=(i*360f/64+rotation)*PI.toFloat()/180f;drawLine(Color(0xFF59616D),Offset(center.x+cos(a)*r*.65f,center.y+sin(a)*r*.65f),Offset(center.x+cos(a)*r*.86f,center.y+sin(a)*r*.86f),1.dp.toPx())}
            drawCircle(accent.copy(.3f),r*.96f,style=Stroke(3.dp.toPx()))
            drawArc(accent.copy(alpha=if(playing)0.95f else 0.45f),-115f+rotation*.18f,105f,false,topLeft=Offset(center.x-r*.98f,center.y-r*.98f),size=androidx.compose.ui.geometry.Size(r*1.96f,r*1.96f),style=Stroke(2.dp.toPx(),cap=StrokeCap.Round))
        }
        if(partyLightsEnabled&&playing) BassHaloOverlay(isA,telemetryFlow,accent,Modifier.fillMaxSize())
        Box(Modifier.size(48.dp).clip(CircleShape).graphicsLayer{rotationZ=rotationState.floatValue},contentAlignment=Alignment.Center) {
            if(!artworkUrl.isNullOrBlank()) AsyncImage(model=artworkUrl,contentDescription=null,contentScale=ContentScale.Crop,modifier=Modifier.fillMaxSize())
            else Box(Modifier.fillMaxSize().background(Color(0xFF0B1019)),contentAlignment=Alignment.Center){Text("DJvault",color=Color.White,fontSize=7.sp,fontWeight=FontWeight.Black)}
        }
        Canvas(Modifier.fillMaxSize()){val center=Offset(size.width/2f,size.height/2f);drawCircle(Color(0xFF05080D),3.dp.toPx(),center);drawCircle(Color.White,1.2.dp.toPx(),center);drawLine(Color.White.copy(alpha=.9f),Offset(center.x,center.y-size.minDimension*.31f),Offset(center.x,center.y-size.minDimension*.43f),1.5.dp.toPx(),StrokeCap.Round)}
    }
}
@Composable private fun BassHaloOverlay(isA:Boolean,telemetryFlow:StateFlow<DjLiveTelemetry>,accent:Color,modifier:Modifier) {
    val t by telemetryFlow.collectAsState()
    Canvas(modifier) {
        val r=size.minDimension/2f
        val level=(if(isA)t.levelA else t.levelB).coerceIn(0f,1f)
        drawCircle(accent.copy(alpha=.12f+level*.38f),r*.99f,style=Stroke(8.dp.toPx()))
        drawCircle(accent.copy(alpha=.30f+level*.62f),r*.96f,style=Stroke(2.5.dp.toPx()))
    }
}



@Composable private fun RotaryKnob(label:String,value:Float,accent:Color,modifier:Modifier,minValue:Float,maxValue:Float,onChange:(Float)->Unit) {
    val h=LocalHapticFeedback.current
    val currentVal by rememberUpdatedState(value)
    val normalized=(((value-minValue)/(maxValue-minValue))*2f-1f).coerceIn(-1f,1f)
    val valueLabel=if(label=="FILTER"){if(kotlin.math.abs(value)<0.03f)"OFF" else "${(value*100).toInt()}%"} else "${value.toInt()}dB"
    Column(modifier,horizontalAlignment=Alignment.CenterHorizontally) {
        Canvas(Modifier.weight(1f).fillMaxWidth()
            .pointerInput(Unit){detectTapGestures(onDoubleTap={onChange(0f.coerceIn(minValue,maxValue));h.performHapticFeedback(HapticFeedbackType.TextHandleMove)})}
            .pointerInput(Unit){detectDragGestures{_,drag->onChange((currentVal-drag.y/150f*(maxValue-minValue)).coerceIn(minValue,maxValue))}}) {
            val r=size.minDimension*.38f; val c=Offset(size.width/2f,size.height*.43f)
            drawCircle(Color(0xFF070B12),r); drawCircle(Color(0xFF303B4A),r,style=Stroke(3.dp.toPx()))
            drawArc(accent,-225f,270f,false,topLeft=Offset(c.x-r,c.y-r),size=androidx.compose.ui.geometry.Size(r*2,r*2),style=Stroke(3.dp.toPx(),cap=StrokeCap.Round))
            val angle=(-90f+normalized*135f)*PI.toFloat()/180f
            drawLine(Color.White,c,Offset(c.x+cos(angle)*r*.75f,c.y+sin(angle)*r*.75f),2.dp.toPx(),StrokeCap.Round)
        }
        Text(label,color=Color.LightGray,fontSize=9.sp,fontWeight=FontWeight.Bold)
        Text(valueLabel,color=accent,fontSize=9.sp)
    }
}

@Composable private fun MixerSurface(s:DjMixerState,vm:DjMixerViewModel,panel:DjPanelTab,theme:DjBoothTheme,onOpenCrate:()->Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(theme.plate).padding(10.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
        Text("MASTER MIXER",color=theme.master,fontWeight=FontWeight.Black)
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
            MixerFader("CH A",s.deckAState.channelVolume,theme.deckA,Modifier.weight(1f)){vm.setChannelVolume(true,it)}
            MixerFader("CH B",s.deckBState.channelVolume,theme.deckB,Modifier.weight(1f)){vm.setChannelVolume(false,it)}
            MixerFader("MASTER",s.masterVolume,theme.master,Modifier.weight(1f)){vm.setMasterVolume(it)}
        }
        Text("CROSSFADER · A  |  B",color=Color.LightGray,fontSize=10.sp)
        val haptic=LocalHapticFeedback.current
        Slider(value=s.crossfader,onValueChange={v->vm.setCrossfader(v);if(kotlin.math.abs(v)<0.025f)haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)},valueRange=-1f..1f)
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp),verticalAlignment=Alignment.CenterVertically) {
            MiniChip("A",false,theme.deckA,Modifier.weight(1f)){vm.setCrossfader(-1f)}
            MiniChip("●",kotlin.math.abs(s.crossfader)<0.025f,theme.master,Modifier.weight(1f)){vm.setCrossfader(0f);haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)}
            MiniChip("B",false,theme.deckB,Modifier.weight(1f)){vm.setCrossfader(1f)}
        }
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically){Text("BLEND");Switch(checked=s.cutCurve,onCheckedChange=vm::setCutCurve);Text("CUT")}
        MiniChip("SPLIT CUE · L:PFL | R:MST",s.splitCueEnabled,theme.deckA,Modifier.fillMaxWidth()){vm.toggleSplitCue()}
        if(panel==DjPanelTab.FX) {
            HorizontalDivider(color=Color(0xFF303B4A))
            val haptic=LocalHapticFeedback.current
            Text("PARTY HYPE SOUNDBOARD",color=theme.master,fontWeight=FontWeight.Black,fontSize=10.sp)
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                HypeSound.entries.forEach { sound ->
                    Box(Modifier.weight(1f).clip(RoundedCornerShape(7.dp)).background(theme.master.copy(alpha=0.13f))
                        .clickable { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove);vm.triggerHype(sound) }
                        .padding(vertical=12.dp,horizontal=2.dp),contentAlignment=Alignment.Center) {
                        Text(sound.label,color=theme.master,fontSize=8.sp,fontWeight=FontWeight.Black,maxLines=1)
                    }
                }
            }
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                Text("HYPE VOL",color=Color.LightGray,fontSize=9.sp,fontWeight=FontWeight.Bold)
                Slider(value=s.hypeVolume,onValueChange=vm::setHypeVolume,modifier=Modifier.weight(1f),colors=SliderDefaults.colors(thumbColor=theme.master,activeTrackColor=theme.master))
                Text("${(s.hypeVolume*100).toInt()}%",color=theme.master,fontSize=9.sp,fontWeight=FontWeight.Bold)
            }
        }
        if(panel==DjPanelTab.AUTO_MIX){
            HorizontalDivider(color=Color(0xFF303B4A));Text("AUTO-MIX",color=theme.master,fontWeight=FontWeight.Black)
            Row(Modifier.fillMaxWidth()){Pill(if(s.autoMixEnabled)"AUTO-MIX ON" else "AUTO-MIX OFF",s.autoMixEnabled,{vm.toggleAutoMix()},theme)}
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(4.dp)){AutoMixDuration.entries.forEach{d->Pill("${d.seconds}s",s.autoMixDuration==d,{vm.setAutoMixDuration(d)},theme)}}
            Pill("BASS SWAP",s.autoBassSwap,{vm.toggleAutoBassSwap()},theme)
            Text("NEXT TRACK",color=Color.LightGray,fontSize=9.sp,fontWeight=FontWeight.Bold)
            Text(s.queue.firstOrNull()?.title ?: "QUEUE EMPTY",color=Color.White,fontWeight=FontWeight.SemiBold,maxLines=2)
            Text("QUEUE · ${s.queue.size} TRACKS",color=Color.LightGray,fontSize=10.sp)
            Button(onClick=onOpenCrate,modifier=Modifier.fillMaxWidth()){Text("OPEN CRATE")}
        }
    }
}
@Composable private fun MixerFader(label:String,value:Float,color:Color,modifier:Modifier,onChange:(Float)->Unit){
    Column(modifier,horizontalAlignment=Alignment.CenterHorizontally){
        Text("${(value*100).toInt()}%",color=color,fontSize=10.sp,fontWeight=FontWeight.Bold)
        Slider(value=value,onValueChange=onChange,modifier=Modifier.fillMaxWidth(),valueRange=0f..1f,colors=SliderDefaults.colors(thumbColor=color,activeTrackColor=color,inactiveTrackColor=color.copy(alpha=.2f)))
        Text(label,color=Color.LightGray,fontSize=9.sp,fontWeight=FontWeight.Bold)
    }
}
@Composable private fun MiniChip(label:String,active:Boolean,color:Color,modifier:Modifier=Modifier,onClick:()->Unit){
    Box(modifier.clip(RoundedCornerShape(6.dp)).background(if(active)color.copy(.2f) else Color(0xFF090D14)).clickable(onClick=onClick).padding(horizontal=7.dp,vertical=5.dp),contentAlignment=Alignment.Center){Text(label,color=if(active)color else Color.LightGray,fontSize=8.sp,fontWeight=FontWeight.Bold,maxLines=1)}
}
internal object DjMixerNavigation { const val routeKey="dj_mixer"; var isOpen by mutableStateOf(true); private set; fun open(){isOpen=true};fun close(){isOpen=false} }
internal object DjMixerSession {
    var pendingDeckA:com.metrolist.shared.model.SongItem?=null; var pendingDeckB:com.metrolist.shared.model.SongItem?=null
    val pendingQueue=mutableListOf<com.metrolist.shared.model.SongItem>()
    fun loadA(song:com.metrolist.shared.model.SongItem){pendingDeckA=song};fun loadB(song:com.metrolist.shared.model.SongItem){pendingDeckB=song}
    fun enqueue(song:com.metrolist.shared.model.SongItem){synchronized(pendingQueue){pendingQueue+=song}}
}
