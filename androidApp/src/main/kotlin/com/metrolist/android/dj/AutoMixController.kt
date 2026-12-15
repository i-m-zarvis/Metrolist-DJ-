package com.metrolist.android.dj
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal enum class AutoMixDuration(val seconds:Int){FOUR(4),EIGHT(8),TWELVE(12)}
internal class AutoMixController(private val engine:DualDeckEngine,private val scope:CoroutineScope,private val onProgress:(Float)->Unit={}) {
    private var job:Job?=null
    var autoBassSwap=true
    fun start(duration:AutoMixDuration=AutoMixDuration.EIGHT,preloadIncoming:suspend(isA:Boolean)->Unit={},outgoingBpm:(Boolean)->Float?={null},incomingBpm:(Boolean)->Float?={null},hasNext:()->Boolean={false},consumeNext:()->Unit={},enabled:()->Boolean={true}) {
        stop()
        job=scope.launch {
            while(isActive && enabled()) {
                val outgoingA=engine.crossfader<=0f
                val incomingA=!outgoingA
                val out=if(outgoingA)engine.deckA else engine.deckB
                val inc=if(incomingA)engine.deckA else engine.deckB
                if(!hasNext()) break
                while(isActive && enabled() && (out.duration<=0L || !out.isPlaying)) delay(200L)
                if(!isActive || !enabled() || !hasNext()) break
                while(isActive && enabled() && out.duration-out.currentPosition>22_000L) delay(200L)
                if(!isActive || !enabled() || !hasNext()) break
                preloadIncoming(incomingA)
                val fadeWindowMs=duration.seconds*1_000L
                while(isActive && enabled() && out.duration-out.currentPosition>fadeWindowMs) delay(100L)
                if(!isActive || !enabled()) break
                val source=incomingBpm(incomingA); val target=outgoingBpm(outgoingA)
                if(source!=null && target!=null) engine.autoSyncDeck(incomingA,source.toDouble(),target.toDouble())
                if(autoBassSwap) engine.setEq(incomingA,low=-20f)
                inc.play()
                var elapsed=0L; var swapped=false
                while(isActive && enabled() && elapsed<fadeWindowMs) {
                    val p=(elapsed.toFloat()/fadeWindowMs).coerceIn(0f,1f)
                    engine.setCrossfader(if(outgoingA)p*2f-1f else 1f-p*2f)
                    if(autoBassSwap && !swapped && p>=.5f) { engine.setEq(outgoingA,low=-20f); engine.setEq(incomingA,low=0f); swapped=true }
                    onProgress(p); delay(16L); elapsed+=16L
                }
                if(!isActive || !enabled()) break
                engine.setCrossfader(if(incomingA)-1f else 1f)
                out.pause()
                if(autoBassSwap) engine.setEq(outgoingA,low=0f)
                consumeNext(); onProgress(1f)
            }
        }
    }
    fun stop(){job?.cancel();job=null}
}