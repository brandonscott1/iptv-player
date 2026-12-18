package com.bscott.glasstv.data

import android.os.Process
import android.view.Choreographer
import com.bscott.glasstv.GlassApp
import com.bscott.glasstv.player.PlayerController
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import java.util.concurrent.Executors

/**
 * Background library work (kids check, film collections): low-priority threads, and it waits
 * whenever you're using the remote so the interface always comes first.
 */
object Background {
    /** Two low-priority threads: the interface thread always wins the CPU. */
    val dispatcher: CoroutineDispatcher = Executors.newFixedThreadPool(2) { r ->
        Thread({ Process.setThreadPriority(Process.THREAD_PRIORITY_LOWEST); r.run() }, "halo-background").apply { isDaemon = true }
    }.asCoroutineDispatcher()

    @Volatile var lastInputAt = 0L
    @Volatile var paused = false
    /** Nothing heavy in the first minute and a half after Halo opens. */
    private val startedAt = System.currentTimeMillis()

    /** Waits until the remote has been still for a few seconds (and not while video is buffering). */
    suspend fun awaitQuiet() {
        while (true) {
            val now = System.currentTimeMillis()
            val idle = now - lastInputAt
            val loading = GlassApp.playback.session.value?.status == PlayerController.Status.LOADING
            val rt = Runtime.getRuntime()
            val memoryTight = (rt.totalMemory() - rt.freeMemory()) > rt.maxMemory() * 0.75
            if (memoryTight) System.gc()
            paused = idle < QUIET_MS || loading || now - startedAt < START_DELAY_MS || memoryTight
            if (!paused) return
            delay(1_000)
        }
    }

    /** Pause between batches: slower while something is playing. */
    fun pace(): Long =
        if (GlassApp.playback.session.value?.status == PlayerController.Status.PLAYING) 1_500 else 600

    private const val QUIET_MS = 4_000L
    private const val START_DELAY_MS = 90_000L
}

/**
 * Lag monitor: watches every frame of the interface. Freezes are logged to Diagnostics with the
 * screen they happened on, and the share of slow frames in the last minute is shown there.
 */
object Smoothness {
    @Volatile var screen: String = "Start"
    private var last = 0L
    private val window = ArrayDeque<Pair<Long, Boolean>>() // (time, slow)
    private var lastLogged = 0L

    fun start() {
        val ch = Choreographer.getInstance()
        ch.postFrameCallback(object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                val now = frameTimeNanos / 1_000_000
                if (last != 0L) {
                    val gap = now - last
                    // Only count while something is changing on screen (gaps over 2s are just an idle UI).
                    if (gap < 2_000) {
                        synchronized(window) {
                            window.addLast(now to (gap > 50))
                            while (window.isNotEmpty() && now - window.first().first > 60_000) window.removeFirst()
                        }
                        if (gap >= 400 && now - lastLogged > 10_000) {
                            lastLogged = now
                            Diag.log("Lag", "Screen froze for $gap ms on $screen" + if (Background.paused) "" else " (background check running)")
                        }
                    }
                }
                last = now
                ch.postFrameCallback(this)
            }
        })
    }

    /** Slow frames in the last minute, as a percentage; null if nothing moved. */
    fun slowPercent(): Int? = synchronized(window) {
        if (window.size < 30) null else window.count { it.second } * 100 / window.size
    }
}
