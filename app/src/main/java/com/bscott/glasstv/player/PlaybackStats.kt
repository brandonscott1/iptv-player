package com.bscott.glasstv.player

import androidx.media3.common.Format
import androidx.media3.common.Player
import androidx.media3.exoplayer.analytics.AnalyticsListener
import com.bscott.glasstv.data.Diag

/**
 * What the player is actually doing, for Diagnostics: pauses to buffer (network too slow),
 * dropped video frames (decoder/CPU can't keep up) and audio underruns (sound starved, which
 * also stalls the picture). Each kind of stutter has a different cause, so these say which.
 */
object PlaybackStats {
    @Volatile var rebuffers = 0; private set
    @Volatile var rebufferMs = 0L; private set
    @Volatile var droppedFrames = 0; private set
    @Volatile var audioUnderruns = 0; private set
    @Volatile var videoDecoder = ""; private set
    @Volatile var audioDecoder = ""; private set
    @Volatile var video = ""; private set
    @Volatile var audio = ""; private set
    @Volatile var since = 0L; private set

    private var bufferingAt = 0L
    private var lastDropLog = 0L
    private var lastUnderrunLog = 0L
    private var playedOnce = false

    fun reset() {
        rebuffers = 0; rebufferMs = 0; droppedFrames = 0; audioUnderruns = 0
        videoDecoder = ""; audioDecoder = ""; video = ""; audio = ""
        since = System.currentTimeMillis(); bufferingAt = 0; playedOnce = false
    }

    val listener = object : AnalyticsListener {
        override fun onPlaybackStateChanged(eventTime: AnalyticsListener.EventTime, state: Int) {
            val now = System.currentTimeMillis()
            when (state) {
                Player.STATE_READY -> {
                    if (bufferingAt > 0 && playedOnce) {
                        val ms = now - bufferingAt
                        rebuffers++; rebufferMs += ms
                        if (ms >= 300) Diag.log("Playback", "Paused to buffer for %.1fs (stream arriving slower than it plays)".format(ms / 1000.0))
                    }
                    bufferingAt = 0
                    playedOnce = true
                }
                Player.STATE_BUFFERING -> if (bufferingAt == 0L) bufferingAt = now
                Player.STATE_IDLE, Player.STATE_ENDED -> { bufferingAt = 0; playedOnce = false }
            }
        }

        override fun onPositionDiscontinuity(
            eventTime: AnalyticsListener.EventTime, oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int,
        ) {
            // Buffering straight after a seek isn't a stutter.
            if (reason == Player.DISCONTINUITY_REASON_SEEK) playedOnce = false
        }

        override fun onDroppedVideoFrames(eventTime: AnalyticsListener.EventTime, count: Int, elapsedMs: Long) {
            droppedFrames += count
            val now = System.currentTimeMillis()
            if (count >= 5 && now - lastDropLog > 10_000) {
                lastDropLog = now
                Diag.log("Playback", "Dropped $count video frames in ${elapsedMs / 1000.0}s (decoder or TV mode couldn't keep up)")
            }
        }

        override fun onAudioUnderrun(eventTime: AnalyticsListener.EventTime, bufferSize: Int, bufferSizeMs: Long, elapsedSinceLastFeedMs: Long) {
            audioUnderruns++
            val now = System.currentTimeMillis()
            if (now - lastUnderrunLog > 10_000) {
                lastUnderrunLog = now
                Diag.log("Playback", "Sound ran dry (audio underrun, ${elapsedSinceLastFeedMs}ms since last fed)")
            }
        }

        override fun onVideoDecoderInitialized(eventTime: AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) {
            videoDecoder = decoderName
        }

        override fun onAudioDecoderInitialized(eventTime: AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) {
            audioDecoder = decoderName
        }

        override fun onVideoInputFormatChanged(eventTime: AnalyticsListener.EventTime, format: Format, decoderReuseEvaluation: androidx.media3.exoplayer.DecoderReuseEvaluation?) {
            val fps = if (format.frameRate > 0) " @ %.3g fps".format(format.frameRate) else ""
            val rate = if (format.bitrate > 0) " · %.1f Mbps".format(format.bitrate / 1_000_000.0) else ""
            video = "${format.width}×${format.height}$fps · ${format.sampleMimeType?.substringAfter('/') ?: "?"}$rate"
        }

        override fun onAudioInputFormatChanged(eventTime: AnalyticsListener.EventTime, format: Format, decoderReuseEvaluation: androidx.media3.exoplayer.DecoderReuseEvaluation?) {
            audio = "${format.sampleMimeType?.substringAfter('/') ?: "?"} · ${format.channelCount}ch · ${format.sampleRate} Hz"
        }
    }

    /** One line for Diagnostics. */
    fun summary(): String? {
        if (since == 0L) return null
        val mins = ((System.currentTimeMillis() - since) / 60_000).coerceAtLeast(0)
        return "Last ${mins}m: $rebuffers buffering pauses (%.1fs) · $droppedFrames dropped frames · $audioUnderruns sound dropouts".format(rebufferMs / 1000.0)
    }
}
