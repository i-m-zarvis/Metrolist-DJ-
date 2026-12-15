package com.metrolist.android.dj

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.roundToInt

/** Deezer metadata lookup with a deterministic offline onset-energy fallback. */
internal class BpmLookupService(
    private val client: OkHttpClient = OkHttpClient.Builder().connectTimeout(5,TimeUnit.SECONDS).readTimeout(5,TimeUnit.SECONDS).callTimeout(8,TimeUnit.SECONDS).build(),
) {
    private val cache=ConcurrentHashMap<String,Float>()
    suspend fun lookup(videoId:String,artist:String,title:String,pcmFallback:()->FloatArray?={null}):Float? {
        if(videoId.isBlank()) return null
        cache[videoId]?.let{return it}
        val remote=withContext(Dispatchers.IO) { runCatching {
            val a=cleanMetadata(artist); val t=cleanMetadata(title)
            if(t.isBlank()) null else {
                val q=buildString { if(a.isNotBlank()) append("artist:\"").append(a).append("\" "); append("track:\"").append(t).append("\"") }
                val url="https://api.deezer.com/search?q="+URLEncoder.encode(q,Charsets.UTF_8.name())+"&limit=1"
                val id=getJson(url).optJSONArray("data")?.optJSONObject(0)?.optLong("id")?:0L
                if(id<=0L) null else getJson("https://api.deezer.com/track/$id").optDouble("bpm",0.0).toFloat().takeIf{it.isFinite()&&it>0f}
            }
        }.getOrNull() }
        val result=remote ?: withContext(Dispatchers.Default) { pcmFallback()?.let(::estimateBpm) }
        if(result!=null && result.isFinite() && result>0f) cache[videoId]=result
        return result
    }
    fun cached(videoId:String)=cache[videoId]
    private fun estimateBpm(samples:FloatArray):Float? {
        if(samples.size<250) return null
        val rate=11_025.0
        val frame=256
        val energies=DoubleArray(samples.size/frame)
        for(i in energies.indices) { var e=0.0; for(j in 0 until frame) { val x=samples[i*frame+j].toDouble(); e+=x*x }; energies[i]=kotlin.math.sqrt(e/frame) }
        val flux=DoubleArray(energies.size); for(i in 1 until energies.size) flux[i]=(energies[i]-energies[i-1]).coerceAtLeast(0.0)
        val minLag=(rate/frame*60.0/165.0).roundToInt().coerceAtLeast(1)
        val maxLag=(rate/frame*60.0/75.0).roundToInt().coerceAtMost(flux.size/2)
        var bestLag=0; var best=-1.0
        for(lag in minLag..maxLag) { var score=0.0; for(i in lag until flux.size) score+=flux[i]*flux[i-lag]; if(score>best){best=score;bestLag=lag} }
        if(bestLag==0 || best<=0.0) return null
        var bpm=(rate/frame*60.0/bestLag).toFloat()
        while(bpm<75f) bpm*=2f
        while(bpm>165f) bpm/=2f
        return bpm.takeIf{it in 75f..165f && abs(it-120f)>0.01f || it in 75f..165f}
    }
    private fun getJson(url:String):JSONObject {
        val req=Request.Builder().url(url).header("User-Agent","Metrolist-DJ/1.0").get().build()
        client.newCall(req).execute().use { r->check(r.isSuccessful){"Deezer HTTP ${r.code}"}; return JSONObject(checkNotNull(r.body).string()) }
    }
    private fun cleanMetadata(value:String)=value
        .replace(Regex("\\s*[([][^)\\]]*(?:official(?: music)? video|lyrics|audio|video|visualizer|4k|hd)[^)\\]]*[)\\]]",RegexOption.IGNORE_CASE)," ")
        .replace(Regex("\\s+(?:ft\\.?|feat\\.?|featuring)\\s+.*$",RegexOption.IGNORE_CASE),"")
        .replace(Regex("\\s+")," ").trim()
}
