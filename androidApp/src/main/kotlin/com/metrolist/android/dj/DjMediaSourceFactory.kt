/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.android.dj

import android.content.Context
import androidx.media3.exoplayer.source.MediaSource
import com.metrolist.android.playback.buildAudioMediaSource
import com.metrolist.innertubex.sabr.ExperimentalSabrApi
import com.metrolist.shared.playback.SeekableMediaSource
import com.metrolist.shared.youtube.playback.PlaybackResource
import io.ktor.client.HttpClient

/**
 * Creates independent audio MediaSources through the same path as normal playback.
 *
 * In particular, this deliberately delegates SABR, range requests, direct-stream fallback,
 * cache capture, extractors, and recovery policy to ExoPlaybackPlayer's existing source builder.
 * Each call creates a fresh source; callers must own and close any SeekableMediaSource delivered
 * through [onSourceOpened] when the deck is released.
 */
@OptIn(ExperimentalSabrApi::class)
internal class DjMediaSourceFactory(
    context: Context,
    private val httpClient: HttpClient,
) {
    private val appContext = context.applicationContext

    fun createSabrMediaSource(
        resource: PlaybackResource,
        onResponseStatus: (Int) -> Unit = {},
        onSourceOpened: (SeekableMediaSource) -> Unit = {},
        deferStart: Boolean = false,
        initialPositionMs: Long = 0L,
    ): MediaSource =
        buildAudioMediaSource(
            context = appContext,
            resource = resource,
            httpClient = httpClient,
            onResponseStatus = onResponseStatus,
            onAudioSourceOpened = onSourceOpened,
            deferStart = deferStart,
            initialPositionMs = initialPositionMs,
        )
}
