package com.metrolist.android.dj

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

internal enum class AutoMixDuration(val seconds:Int){FOUR(4),EIGHT(8),TWELVE(12)}
internal class AutoMixController(private val engine:DualDeckEngine,private val scope:CoroutineScope,private val onProgress:(Float)->Unit={}) {
    private var job:Job?=null
    var autoBassSwap=true
    fun start(duration:AutoMixDuration=AutoMixDuration.EIGHT,preloadIncoming:suspend()->Unit={},outgoingBpm:()->Float?={null},incomingBpm:()->Float?={null}) {
        stop();job=scope.launch {
            val out=engine.deckA;val inc=engine.deckB
            while(isActive&&out.duration>0L&&out.duration-out.currentPosition>22_000L)delay(250L)
            preloadIncoming()
            val source=incomingBpm();val target=outgoingBpm()
            if(source!=null&&target!=null)engine.autoSyncBToA(source.toDouble(),target.toDouble())
            if(autoBassSwap)engine.setEq(false,low=-20f)
            inc.play()
            val total=duration.seconds*1000L;val frame=1000L/60L;var elapsed=0L;var swapped=false
            while(isActive&&elapsed<total) {
                val p=(elapsed.toFloat()/total).coerceIn(0f,1f)
                if(autoBassSwap&&!swapped&&p>=.5f){engine.setEq(true,low=-20f);engine.setEq(false,low=0f);swapped=true}
                val angle=p*(PI.toFloat()/2f);out.volume=cos(angle);inc.volume=sin(angle);onProgress(p)
                delay(frame);elapsed+=frame
            }
            out.volume=0f;inc.volume=1f;out.pause();if(autoBassSwap)engine.setEq(true,low=0f);onProgress(1f)
        }
    }
    fun stop(){job?.cancel();job=null}
}
