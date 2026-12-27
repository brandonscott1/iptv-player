package com.bscott.glasstv.player

import android.content.Context
import android.util.Log
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory
import com.bscott.glasstv.data.DEFAULT_USER_AGENT
import com.bscott.glasstv.data.StreamSource
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.plus
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import com.bscott.glasstv.GlassApp

/**
 * One ExoPlayer for the whole app, with multi-provider failover:
 * if the current source errors or stalls, the same channel/film is
 * started from the next provider in priority order.
 */
class PlayerController(context: Context) {

    enum class Status { LOADING, PLAYING, FAILED }

    data class Session(
        val id: String,             // channel key or VOD key
        val title: String,
        val live: Boolean,
        val sources: List<StreamSource>,
        val index: Int,
        val status: Status,
        /** How many times every source has been tried; a second pass covers short outages. */
        val round: Int = 0,
        /** Quick retries of the current source (connection-limit errors clear in a second). */
        val sameRetries: Int = 0,
        /** What the server last said, for the error screen (e.g. "HTTP 403 · Max connections reached"). */
        val lastError: String? = null,
        /** Which player identity (user agent) is being tried for the current source. */
        val uaIndex: Int = 0,
        val userAgent: String = "",
    ) {
        val current: StreamSource? get() = sources.getOrNull(index)
    }

    private val scope = MainScope() + com.bscott.glasstv.data.Diag.coroutineHandler("Playback")
    private val extractors = DefaultExtractorsFactory()
        .setTsExtractorFlags(DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES)

    val player: ExoPlayer = ExoPlayer.Builder(
        context,
        object : androidx.media3.exoplayer.DefaultRenderersFactory(context) {
            // A longer sound buffer (0.75-1.5s instead of ~0.25s): a brief hiccup elsewhere in the
            // app no longer runs the sound dry, which also stalls the picture.
            override fun buildAudioSink(
                context: android.content.Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean,
            ): androidx.media3.exoplayer.audio.AudioSink =
                androidx.media3.exoplayer.audio.DefaultAudioSink.Builder(context)
                    .setEnableFloatOutput(enableFloatOutput)
                    .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                    .setAudioTrackBufferSizeProvider(
                        androidx.media3.exoplayer.audio.DefaultAudioTrackBufferSizeProvider.Builder()
                            .setMinPcmBufferDurationUs(750_000)
                            .setMaxPcmBufferDurationUs(1_500_000)
                            .build(),
                    )
                    .build()
        // If the hardware decoder can't start (busy, or an odd stream), try the next one instead of failing.
        }.setEnableDecoderFallback(true),
    )
        .setLoadControl(
            DefaultLoadControl.Builder()
                .setBufferDurationsMs(15_000, 50_000, 1_500, 3_000)
                // At most ~48 MB of video waiting in memory (still 15-40s for most streams). The
                // default ~130 MB doesn't fit next to a big library in the Stick's 384 MB.
                .setTargetBufferBytes(48 * 1024 * 1024)
                .build()
        )
        .build()
        .apply {
            setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            setHandleAudioBecomingNoisy(true)
            setWakeMode(C.WAKE_MODE_NETWORK)
        }

    private val _session = MutableStateFlow<Session?>(null)
    val session: StateFlow<Session?> = _session

    /** Short user-facing notices, e.g. "Provider A failed – switched to Provider B". */
    private val _notices = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val notices: SharedFlow<String> = _notices

    /** A short on-screen message (top-right), e.g. "Press Back again to exit". */
    fun notify(message: String) { _notices.tryEmit(message) }

    private var stallJob: Job? = null

    init {
        // Memory guard while something plays: drop cached posters (not needed full-screen) and log
        // it, so the picture never has to fight the rest of the app for memory.
        // Sleep timer: a minute's warning, then pause.
        scope.launch {
            while (true) {
                kotlinx.coroutines.delay(5_000)
                val end = SleepTimer.endsAt.value ?: continue
                val left = end - System.currentTimeMillis()
                if (_session.value == null) continue
                if (left <= 0) {
                    SleepTimer.cancel()
                    player.pause()
                    notify("Sleep timer: paused")
                } else if (left <= 60_000 && !SleepTimer.warned) {
                    SleepTimer.warned = true
                    notify("Sleep timer: pausing in a minute")
                }
            }
        }
        scope.launch {
            var warnedAt = 0L
            while (true) {
                kotlinx.coroutines.delay(10_000)
                if (_session.value == null) continue
                val rt = Runtime.getRuntime()
                val used = rt.totalMemory() - rt.freeMemory()
                if (used > rt.maxMemory() * 0.80) {
                    GlassApp.freeImageMemory()
                    val now = System.currentTimeMillis()
                    if (now - warnedAt > 60_000) {
                        warnedAt = now
                        com.bscott.glasstv.data.Diag.log("Memory", "High during playback: ${used / 1_048_576} of ${rt.maxMemory() / 1_048_576} MB – cleared cached pictures")
                    }
                }
            }
        }
    }

    /** The user agent that last worked for a provider (persisted by the app). */
    var savedUserAgent: (providerId: String) -> String? = { null }
    var rewriteUrl: (providerId: String, url: String) -> String = { _, u -> u }
    var onUserAgentWorked: (providerId: String, ua: String) -> Unit = { _, _ -> }

    /**
     * Player identities to try. Many providers only accept the apps they recommend,
     * and refuse others (often with HTTP 401/403/511) even though the login is fine.
     */
    private fun userAgents(src: StreamSource): List<String> = listOfNotNull(
        savedUserAgent(src.providerId),
        src.userAgent.ifBlank { null },
        DEFAULT_USER_AGENT,
        "IPTVSmartersPlayer",
        "TiviMate/4.7.0 (Android 11)",
        "okhttp/4.12.0",
        "Lavf/58.76.100",
    ).distinct()

    private fun uaLabel(ua: String) = when {
        ua.startsWith("IPTVSmarters") -> "IPTV Smarters"
        ua.startsWith("TiviMate") -> "TiviMate"
        ua.startsWith("VLC") -> "VLC"
        ua.startsWith("okhttp") -> "a generic Android player"
        ua.startsWith("Lavf") -> "a media-player library"
        else -> "another player"
    }
    private var resumeOnForeground = false

    init {
        player.addAnalyticsListener(PlaybackStats.listener)
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                when (state) {
                    Player.STATE_BUFFERING -> armStallTimer()
                    Player.STATE_READY -> {
                        stallJob?.cancel()
                        _session.value?.let { s ->
                            val src = s.current
                            if (src != null && s.userAgent.isNotBlank() && savedUserAgent(src.providerId) != s.userAgent) {
                                onUserAgentWorked(src.providerId, s.userAgent)
                            }
                        }
                        _session.value?.let { if (it.status != Status.PLAYING || it.round != 0) _session.value = it.copy(status = Status.PLAYING, round = 0) }
                    }
                    Player.STATE_ENDED -> {
                        stallJob?.cancel()
                        // A live stream should never "end": treat it as a failure.
                        if (_session.value?.live == true) failover("stream ended")
                    }
                    Player.STATE_IDLE -> stallJob?.cancel()
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                Log.w(TAG, "Playback error ${error.errorCodeName}", error)
                if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
                    player.seekToDefaultPosition()
                    player.prepare()
                    return
                }
                val httpEx = error.cause as? HttpDataSource.InvalidResponseCodeException
                val http = httpEx?.responseCode
                val detail = describe(error, httpEx)
                Log.w(TAG, "Stream failed: $detail")
                _session.value = _session.value?.copy(lastError = detail)
                com.bscott.glasstv.data.Diag.log("Playback", "${_session.value?.title ?: ""} · ${_session.value?.current?.providerName ?: ""}: $detail")
                val s = _session.value
                val busy = http != null && http in setOf(429, 458, 509)
                // Refused (not missing, not busy): try the same stream as a different player app first.
                val src = s?.current
                if (http != null && s != null && !busy && http != 404 && src != null) {
                    val agents = userAgents(src)
                    if (s.uaIndex + 1 < agents.size) {
                        val nextUa = agents[s.uaIndex + 1]
                        _notices.tryEmit("Stream refused (HTTP $http) – trying as ${uaLabel(nextUa)}")
                        start(s.copy(uaIndex = s.uaIndex + 1, status = Status.LOADING), if (s.live) 0L else player.currentPosition)
                        return
                    }
                }
                // 429/458/509/5xx are usually "too many connections" or a busy server:
                // give the same stream one more go before moving on.
                if (http != null && (busy || http >= 500) && s != null && s.sameRetries < 1) {
                    _notices.tryEmit("${s.current?.providerName ?: "Provider"} busy (HTTP $http) – retrying")
                    val again = s.copy(sameRetries = s.sameRetries + 1, status = Status.LOADING)
                    _session.value = again
                    player.stop()
                    stallJob?.cancel()
                    stallJob = scope.launch {
                        delay(1_500)
                        if (_session.value === again) start(again, if (again.live) 0L else player.currentPosition)
                    }
                    return
                }
                failover(if (http != null) "HTTP $http" else error.errorCodeName.removePrefix("ERROR_CODE_").lowercase().replace('_', ' '))
            }
        })
    }

    fun playLive(id: String, title: String, sources: List<StreamSource>) {
        PlaybackStats.reset()
        GlassApp.freeImageMemory()
        if (_session.value?.id == id && _session.value?.status != Status.FAILED && player.playbackState != Player.STATE_IDLE) return
        start(Session(id, title, live = true, sources = sources, index = 0, status = Status.LOADING), 0L)
    }

    fun playVod(id: String, title: String, sources: List<StreamSource>, startMs: Long) {
        PlaybackStats.reset()
        GlassApp.freeImageMemory()
        start(Session(id, title, live = false, sources = sources, index = 0, status = Status.LOADING), startMs)
    }

    fun retry() {
        val s = _session.value ?: return
        start(s.copy(index = 0, status = Status.LOADING, round = 0, uaIndex = 0, sameRetries = 0), if (s.live) 0L else player.currentPosition)
    }

    fun stop() {
        stallJob?.cancel()
        player.stop()
        player.clearMediaItems()
        _session.value = null
    }

    fun onBackground() {
        resumeOnForeground = _session.value != null
        if (_session.value?.live == true) player.stop() else player.pause()
    }

    fun onForeground() {
        if (!resumeOnForeground) return
        resumeOnForeground = false
        val s = _session.value ?: return
        if (s.live) start(s.copy(status = Status.LOADING), 0L) else player.play()
    }

    private fun start(s: Session, positionMs: Long) {
        stallJob?.cancel()
        val src = s.current
        if (src == null) {
            _session.value = s.copy(status = Status.FAILED)
            com.bscott.glasstv.data.Diag.log("Playback", "${s.title}: no playable source")
            player.stop()
            return
        }
        _session.value = s
        player.stop()
        if (com.bscott.glasstv.PreviewMode.enabled) {
            _session.value = s.copy(status = Status.PLAYING)
            return
        }
        val agents = userAgents(src)
        val ua = agents.getOrElse(s.uaIndex) { agents.first() }
        _session.value = s.copy(userAgent = ua)
        try {
            val dataSource = DefaultHttpDataSource.Factory()
                .setUserAgent(ua)
                .setAllowCrossProtocolRedirects(true)
                .setConnectTimeoutMs(12_000)
                .setReadTimeoutMs(20_000)
            val url = rewriteUrl(src.providerId, src.url)
            val item = MediaItem.Builder()
                .setUri(url)
                .apply { if (url.contains(".m3u8", ignoreCase = true)) setMimeType(MimeTypes.APPLICATION_M3U8) }
                .build()
            val mediaSource = DefaultMediaSourceFactory(dataSource, extractors).createMediaSource(item)
            if (s.live) player.setMediaSource(mediaSource) else player.setMediaSource(mediaSource, positionMs.coerceAtLeast(0L))
            player.prepare()
            player.playWhenReady = true
        } catch (e: Exception) {
            // A stream of a kind Halo has no player for (.mpd, rtsp://…) or a malformed address:
            // this used to close the app. Treat it like any stream that doesn't work.
            com.bscott.glasstv.data.Diag.unexpected("Playback", e)
            _session.value = _session.value?.copy(lastError = "this kind of stream can't be played")
            failover("can't be played")
            return
        }
        armStallTimer()
    }

    private fun armStallTimer() {
        stallJob?.cancel()
        val s = _session.value ?: return
        val timeout = if (s.live) LIVE_STALL_MS else VOD_STALL_MS
        stallJob = scope.launch {
            delay(timeout)
            if (player.playbackState == Player.STATE_BUFFERING) failover("stalled")
        }
    }

    private fun failover(reason: String) {
        val s = _session.value ?: return
        val position = if (s.live) 0L else player.currentPosition
        val nextIndex = s.index + 1
        if (nextIndex < s.sources.size) {
            val from = s.sources[s.index].providerName
            val to = s.sources[nextIndex].providerName
            _notices.tryEmit(if (from == to) "Stream unavailable ($reason) – trying another $to stream" else "$from unavailable ($reason) – switched to $to")
            com.bscott.glasstv.data.Diag.log("Failover", "${s.title}: $from $reason → $to")
            start(s.copy(index = nextIndex, status = Status.LOADING, sameRetries = 0, uaIndex = 0), position)
        } else if (s.round < MAX_ROUNDS) {
            // Every provider failed: wait a moment and go round once more (brief outages recover).
            stallJob?.cancel()
            player.stop()
            _notices.tryEmit("No provider is working right now – trying again…")
            val retry = s.copy(index = 0, status = Status.LOADING, round = s.round + 1, uaIndex = 0, sameRetries = 0)
            _session.value = retry
            stallJob = scope.launch {
                delay(RETRY_DELAY_MS)
                if (_session.value === retry) start(retry, position)
            }
        } else {
            stallJob?.cancel()
            player.stop()
            _session.value = s.copy(status = Status.FAILED)
            com.bscott.glasstv.data.Diag.log("Playback", "${s.title}: every source failed (${s.lastError ?: reason})")
        }
    }

    /** Short human description of a playback error, including the server's own message if it sent one. */
    private fun describe(error: PlaybackException, http: HttpDataSource.InvalidResponseCodeException?): String {
        if (http != null) {
            val body = runCatching { String(http.responseBody, Charsets.UTF_8) }.getOrDefault("")
                .replace(Regex("<[^>]*>"), " ").replace(Regex("\\s+"), " ").trim().take(90)
            val reason = when (http.responseCode) {
                401 -> "login refused"
                403 -> "refused by the provider"
                404 -> "stream not found"
                429, 458, 509 -> "too many connections"
                in 500..599 -> "provider server error"
                else -> "server error"
            }
            return "HTTP ${http.responseCode} · $reason" + if (body.isNotEmpty()) " · \"$body\"" else ""
        }
        val cause = generateSequence(error.cause as Throwable?) { it.cause }.lastOrNull()
        return error.errorCodeName.removePrefix("ERROR_CODE_").lowercase().replace('_', ' ') +
            (cause?.message?.take(80)?.let { " · $it" } ?: "")
    }

    fun release() {
        stallJob?.cancel()
        player.release()
    }

    companion object {
        private const val TAG = "PlayerController"
        const val LIVE_STALL_MS = 10_000L
        const val VOD_STALL_MS = 20_000L
        const val RETRY_DELAY_MS = 4_000L
        const val MAX_ROUNDS = 1
    }
}
