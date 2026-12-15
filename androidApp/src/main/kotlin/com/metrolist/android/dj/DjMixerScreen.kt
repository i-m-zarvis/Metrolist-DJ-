package com.metrolist.android.dj

import android.content.pm.ActivityInfo

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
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
import androidx.compose.ui.platform.LocalContext
import com.metrolist.android.extensions.findActivity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.isActive
import org.koin.compose.viewmodel.koinViewModel
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private val Chassis=Color(0xFF080A0F); private val Plate=Color(0xFF141B27); private val Cyan=Color(0xFF00E5FF); private val Coral=Color(0xFFFF7043); private val Green=Color(0xFF00E676)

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
    var crate by remember { mutableStateOf(false) }
    var auto by remember { mutableStateOf(false) }
    BoxWithConstraints(Modifier.fillMaxSize().background(Chassis).systemBarsPadding().padding(10.dp)) {
        val tablet=maxWidth>=600.dp
        Column(Modifier.fillMaxSize().then(if(tablet) Modifier else Modifier.verticalScroll(rememberScrollState())),verticalArrangement=Arrangement.spacedBy(10.dp)) {
            if (tablet) {
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween) {
                    Column { Text("DJ CONSOLE",color=Cyan,fontSize=20.sp,fontWeight=FontWeight.Black); Text("DUAL DECK PERFORMANCE SYSTEM",color=Color.LightGray,fontSize=9.sp) }
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        MasterVu(s.deckAState.level,s.deckBState.level,Modifier.width(64.dp).height(28.dp))
                        TextButton(onClick={crate=true}) { Text("SEARCH / CRATE · ${s.queue.size}") }
                        TextButton(onClick=viewModel::stopDecks) { Text("STOP DECKS",color=Coral) }
                        TextButton(onClick=onClose) { Text("LIBRARY") }
                        TextButton(onClick={toggleOrientation()}) { Text(if(landscape) "PORTRAIT" else "LANDSCAPE") }
                    }
                }
            } else {
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween) {
                    Text("DJ CONSOLE",color=Cyan,fontSize=18.sp,fontWeight=FontWeight.Black)
                    MasterVu(s.deckAState.level,s.deckBState.level,Modifier.width(64.dp).height(26.dp))
                    TextButton(onClick=onClose) { Text("LIBRARY") }
                }
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween) {
                    TextButton(onClick={crate=true}) { Text("SEARCH / CRATE · ${s.queue.size}") }
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        TextButton(onClick={toggleOrientation()}) { Text(if(landscape) "PORTRAIT" else "LANDSCAPE") }
                        TextButton(onClick=viewModel::stopDecks) { Text("STOP DECKS",color=Coral) }
                    }
                }
            }
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                Pill("AUTO-MIX",s.autoMixEnabled,{viewModel.toggleAutoMix()})
                AutoMixDuration.entries.forEach { d -> Pill("${d.seconds}s",s.autoMixDuration==d,{viewModel.setAutoMixDuration(d)}) }
                Pill("BASS SWAP",s.autoBassSwap,{viewModel.toggleAutoBassSwap()})
            }
            if(tablet) Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.Top) {
                Column(Modifier.weight(1f)){ DeckSurface(true,s,viewModel) }
                Column(Modifier.weight(.72f)){ MixerSurface(s,viewModel) }
                Column(Modifier.weight(1f)){ DeckSurface(false,s,viewModel) }
            } else {
                DeckSurface(true,s,viewModel); MixerSurface(s,viewModel); DeckSurface(false,s,viewModel)
            }
            s.error?.let { Text(it,color=Coral) }
        }
    }
    if(crate) DjCrateBottomSheet(onDismiss={crate=false},vm=viewModel)
}

@Composable private fun Pill(label:String,active:Boolean,onClick:()->Unit) {
    TextButton(onClick=onClick,modifier=Modifier.clip(RoundedCornerShape(8.dp)).background(if(active) Cyan.copy(.18f) else Plate)) { Text(label,color=if(active) Cyan else Color.LightGray,fontSize=10.sp,fontWeight=FontWeight.Bold) }
}

@Composable private fun MasterVu(a:Float,b:Float,modifier:Modifier=Modifier) {
    Canvas(modifier) {
        val gap=3.dp.toPx(); val rows=2; val bars=8; val barW=(size.width-gap*(bars-1))/bars
        listOf(a,b).forEachIndexed { row,level -> repeat(bars) { i ->
            val active=i < (level.coerceIn(0f,1f)*bars).toInt()
            val c=if(i>=6) Coral else if(i>=4) Color.Yellow else Green
            drawRoundRect(if(active)c else c.copy(alpha=.16f),Offset(i*(barW+gap),row*(size.height/2)),androidx.compose.ui.geometry.Size(barW,size.height/2-gap))
        } }
    }
}

@Composable private fun DeckSurface(isA:Boolean,s:DjMixerState,vm:DjMixerViewModel) {
    val accent=if(isA) Cyan else Coral; val song=if(isA)s.deckASong else s.deckBSong
    val pos=if(isA)s.positionA else s.positionB; val dur=if(isA)s.durationA else s.durationB
    val playing=if(isA)s.playingA else s.playingB; val tempo=if(isA)s.tempoA else s.tempoB
    val bpm=if(isA)s.bpmA else s.bpmB; val ds=if(isA)s.deckAState else s.deckBState
    val progress=if(dur>0)pos.toFloat()/dur else 0f
    var pitch by remember(isA){mutableFloatStateOf(tempo)}
    Card(Modifier.fillMaxWidth(),shape=RoundedCornerShape(14.dp),colors=CardDefaults.cardColors(containerColor=Plate)) {
        Column(Modifier.padding(10.dp),verticalArrangement=Arrangement.spacedBy(7.dp)) {
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) { Text(if(isA)"DECK A" else "DECK B",color=accent,fontWeight=FontWeight.Black); Text(if(playing)"PLAYING" else "STANDBY",color=if(playing)Green else Color.Gray,fontSize=10.sp) }
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                JogWheel(accent,playing,tempo,Modifier.size(112.dp),onBend={if(isA)vm.bendA(it) else vm.bendB(it)},onEnd={if(isA)vm.bendA(0f) else vm.bendB(0f)},onScratch={if(isA)vm.seekA(it) else vm.seekB(it)},duration=dur,position=pos)
                Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                    Text(song?.title ?: "NO TRACK LOADED",color=Color.White,fontWeight=FontWeight.Bold,maxLines=2)
                    WaveStrip(progress,accent,ds.waveform,Modifier.fillMaxWidth().height(32.dp)){f->if(dur>0)if(isA)vm.seekA((dur*f).toLong()) else vm.seekB((dur*f).toLong())}
                    Row(verticalAlignment=Alignment.CenterVertically) { Text("BPM ${bpm?.let{"%.1f".format(it)} ?: "--.-"}",color=accent,fontWeight=FontWeight.Bold); TextButton(onClick={vm.tapBpm(isA)}){Text("TAP TEMPO")}; TextButton(onClick={vm.syncDeck(isA)}){Text("SYNC")} }
                    Row(verticalAlignment=Alignment.CenterVertically) { Pill("KEY",ds.keyLock,{vm.toggleKeyLock(isA)}); Text("PITCH ${"%.2f".format(tempo)}x",color=Color.LightGray,fontSize=10.sp) }
                    Slider(value=tempo,onValueChange={if(isA)vm.setTempoA(it) else vm.setTempoB(it)},valueRange=.8f..1.2f)
                    TextButton(onClick={if(isA)vm.setTempoA(1f) else vm.setTempoB(1f)}){Text("PITCH RESET")}
                }
            }
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceEvenly) {
                listOf("HIGH","MID","LOW","FILTER").forEach { name ->
                    val value=when(name){"HIGH"->ds.highEq;"MID"->ds.midEq;"LOW"->ds.lowEq;else->ds.filter}
                    val range=when(name){"LOW"->-24f..6f;"MID","HIGH"->-18f..6f;else->-1f..1f}
                    RotaryKnob(name,value,accent,Modifier.size(62.dp),range.start,range.endInclusive) { v -> when(name){"HIGH"->vm.setHighEq(isA,v);"MID"->vm.setMidEq(isA,v);"LOW"->vm.setLowEq(isA,v);else->vm.setFilter(isA,v)} }
                }
            }
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp),verticalAlignment=Alignment.CenterVertically) {
                Button(onClick={if(isA)vm.playA() else vm.playB()},modifier=Modifier.weight(1f)){Text(if(playing)"PAUSE" else "PLAY")}
                Box(Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(8.dp)).background(accent.copy(.18f)).pointerInput(isA){detectTapGestures(onPress={vm.previewCueStart(isA); tryAwaitRelease(); vm.previewCueRelease(isA)})},contentAlignment=Alignment.Center){Text("CUE",color=accent,fontWeight=FontWeight.Bold)}
                TextButton(onClick={if(isA)vm.setCueA() else vm.setCueB()}){Text("SET CUE")}
            }
            Row(horizontalArrangement=Arrangement.spacedBy(5.dp)) {
                repeat(2){pad->Pad("CUE ${pad+1}",accent,Modifier.weight(1f),{vm.hotCue(isA,pad)},{vm.clearHotCue(isA,pad)},ds.hotCuesActive.getOrElse(pad){false})}
                Pad("LOOP 4",accent,Modifier.weight(1f),{vm.loop(isA,4)},{},ds.activeLoopBeats==4)
                Pad("LOOP 8",accent,Modifier.weight(1f),{vm.loop(isA,8)},{},ds.activeLoopBeats==8)
            }
        }
    }
}

@Composable private fun Pad(label:String,accent:Color,modifier:Modifier,onTap:()->Unit,onLong:()->Unit,active:Boolean=false) {
    Box(modifier.clip(RoundedCornerShape(7.dp)).background(if(active)accent.copy(.32f) else accent.copy(.12f)).pointerInput(label){detectTapGestures(onTap={onTap()},onLongPress={onLong()})}.padding(vertical=12.dp),contentAlignment=Alignment.Center){Text(label,color=accent,fontSize=9.sp,fontWeight=FontWeight.Bold)}
}

@Composable private fun JogWheel(accent:Color,playing:Boolean,tempo:Float,modifier:Modifier,onBend:(Float)->Unit,onEnd:()->Unit,onScratch:(Long)->Unit,duration:Long,position:Long) {
    var rotation by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(playing,tempo) { var last=0L; while(isActive){ withFrameNanos { now -> if(last!=0L && playing) rotation=(rotation+(now-last)/1_000_000_000f*200f*tempo)%360f; last=now } } }
    val curDuration by rememberUpdatedState(duration)
    val curPosition by rememberUpdatedState(position)
    Canvas(modifier.pointerInput(Unit){detectDragGestures(onDrag={change,drag->
        val edge=(change.position-Offset(size.width/2f,size.height/2f)).let{it.getDistance()>minOf(size.width,size.height)*.38f}
        if(edge)onBend(drag.x/size.width*.035f) else if(curDuration>0)onScratch((curPosition+drag.x/size.width*curDuration*.1f).toLong().coerceIn(0L,curDuration))
    },onDragEnd=onEnd,onDragCancel=onEnd)}) {
        val r=size.minDimension/2; val c=Offset(size.width/2,size.height/2)
        drawCircle(Color(0xFF030508),r); drawCircle(Color(0xFF242B36),r*.91f)
        for(i in 0 until 64){val a=(i*360f/64+rotation)*PI.toFloat()/180f;drawLine(Color(0xFF59616D),Offset(c.x+cos(a)*r*.65f,c.y+sin(a)*r*.65f),Offset(c.x+cos(a)*r*.86f,c.y+sin(a)*r*.86f),1.dp.toPx())}
        drawCircle(accent.copy(.3f),r*.96f,style=Stroke(3.dp.toPx())); drawCircle(Color(0xFF101722),r*.42f);drawCircle(accent,r*.38f,style=Stroke(2.dp.toPx()))
        drawLine(Color.White,Offset(c.x,c.y-r*.7f),Offset(c.x,c.y-r*.93f),2.dp.toPx())
    }
}

@Composable private fun WaveStrip(progress:Float,accent:Color,waveform:FloatArray,modifier:Modifier,onSeek:(Float)->Unit) {
    Canvas(modifier.pointerInput(Unit){detectTapGestures{onSeek((it.x/size.width).coerceIn(0f,1f))}}.pointerInput(Unit){detectDragGestures{change,_->onSeek((change.position.x/size.width).coerceIn(0f,1f))}}){
        repeat(64){i->val x=size.width*i/64f;val level=waveform.getOrElse(i*waveform.size/64){0f}.coerceIn(0f,1f);val h=(.12f+level*.88f)*size.height;drawLine(if(i/64f<=progress)accent else accent.copy(.22f),Offset(x,size.height/2-h/2),Offset(x,size.height/2+h/2),size.width/140f,StrokeCap.Round)}
        val x=size.width*progress.coerceIn(0f,1f);drawLine(Color.White,Offset(x,0f),Offset(x,size.height),1.dp.toPx())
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

@Composable private fun MixerSurface(s:DjMixerState,vm:DjMixerViewModel) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Plate).padding(10.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
        Text("MASTER MIXER",color=Green,fontWeight=FontWeight.Black); Text("CROSSFADER · A  |  B",color=Color.LightGray,fontSize=10.sp)
        val haptic=LocalHapticFeedback.current
        Slider(value=s.crossfader,onValueChange={v->vm.setCrossfader(v);if(kotlin.math.abs(v)<0.025f)haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)},valueRange=-1f..1f)
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically){Text("BLEND");Switch(checked=s.cutCurve,onCheckedChange=vm::setCutCurve);Text("CUT")}
    }
}

internal object DjMixerNavigation { const val routeKey="dj_mixer"; var isOpen by mutableStateOf(true); private set; fun open(){isOpen=true};fun close(){isOpen=false} }
internal object DjMixerSession {
    var pendingDeckA:com.metrolist.shared.model.SongItem?=null; var pendingDeckB:com.metrolist.shared.model.SongItem?=null
    val pendingQueue=mutableListOf<com.metrolist.shared.model.SongItem>()
    fun loadA(song:com.metrolist.shared.model.SongItem){pendingDeckA=song};fun loadB(song:com.metrolist.shared.model.SongItem){pendingDeckB=song}
    fun enqueue(song:com.metrolist.shared.model.SongItem){synchronized(pendingQueue){pendingQueue+=song}}
}
