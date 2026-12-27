package com.bscott.glasstv.data

import android.os.Process
import android.view.Choreographer
import com.bscott.glasstv.GlassApp
import com.bscott.glasstv.player.PlayerController
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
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

    /** One low-priority thread for updating the library while you have one to use already. */
    val refreshDispatcher: CoroutineDispatcher = Executors.newSingleThreadExecutor { r ->
        Thread({ Process.setThreadPriority(Process.THREAD_PRIORITY_LOWEST); r.run() }, "halo-refresh").apply { isDaemon = true }
    }.asCoroutineDispatcher()

    @Volatile var lastInputAt = 0L
    @Volatile var paused = false
    /** Halo is on screen (not behind another app or the Fire TV home screen). */
    @Volatile var foreground = false
    /** When Halo last came on screen: nothing heavy in the first minute and a half after that. */
    @Volatile private var startedAt = System.currentTimeMillis()

    fun opened() {
        startedAt = System.currentTimeMillis()
        foreground = true
    }

    /**
     * For Home's extras (Up Next, Because you watched, artwork look-ups): lets the first screen
     * settle before starting them. Returns straight away once Halo has been open a few seconds.
     */
    suspend fun settle(ms: Long = SETTLE_MS) {
        if (com.bscott.glasstv.PreviewMode.enabled) return
        val left = startedAt + ms - System.currentTimeMillis()
        if (left > 0) delay(left)
    }

    /**
     * Waits for a good moment to update a library that's [ageMs] old. Updating means reading 140,000
     * titles again, so it must not land while you're finding something to watch.
     */
    suspend fun awaitRefreshMoment(ageMs: Long) {
        val waitingSince = System.currentTimeMillis()
        while (true) {
            val now = System.currentTimeMillis()
            val idle = now - maxOf(lastInputAt, startedAt)
            if (refreshMoment(ageMs + (now - waitingSince), now - startedAt, idle, playbackActive(), foreground)) return
            delay(2_000)
        }
    }

    internal fun refreshMoment(ageMs: Long, openMs: Long, idleMs: Long, playing: Boolean, onScreen: Boolean): Boolean = when {
        playing -> false
        !onScreen -> openMs > 5_000
        ageMs > 2 * DAY_MS -> openMs >= 60_000 && idleMs >= 5_000
        ageMs > DAY_MS -> openMs >= 90_000 && idleMs >= 10_000
        else -> openMs >= 150_000 && idleMs >= 30_000
    }

    /**
     * Waits until it's a good moment: the remote has been still for a few seconds, nothing is
     * playing or buffering (video always gets the whole CPU and network), and memory isn't tight.
     * Never forces garbage collection: a forced collection pauses every thread, including the
     * picture, and was making playback stutter when memory sat above the limit.
     */
    suspend fun awaitQuiet() {
        while (true) {
            val now = System.currentTimeMillis()
            val idle = now - lastInputAt
            val playing = GlassApp.playback.session.value?.status.let {
                it == PlayerController.Status.LOADING || it == PlayerController.Status.PLAYING
            }
            val rt = Runtime.getRuntime()
            val memoryTight = (rt.totalMemory() - rt.freeMemory()) > rt.maxMemory() * 0.75
            paused = idle < QUIET_MS || playing || now - startedAt < START_DELAY_MS || memoryTight
            if (!paused) return
            delay(if (playing) 5_000 else 1_000)
        }
    }

    /** True while a video or channel is open in the player (loading or playing). */
    fun playbackActive(): Boolean =
        GlassApp.playback.session.value?.let { it.status != PlayerController.Status.FAILED } == true

    /**
     * Library refreshes (re-downloading and re-merging every channel, film, series and the guide)
     * briefly need a second copy of the whole library in memory. On a big provider that's more
     * than the Fire Stick can spare next to a playing video, so they wait until playback stops.
     */
    suspend fun awaitNoPlayback() {
        var logged = false
        while (playbackActive()) {
            if (!logged) { Diag.log("Library", "Update waiting until playback stops"); logged = true }
            delay(5_000)
        }
    }

    /** Runs [work], but cancels it the moment playback starts. True if it finished. */
    suspend fun unlessPlaybackStarts(work: suspend () -> Unit): Boolean = kotlinx.coroutines.coroutineScope {
        val job = async { work() }
        // On another thread: the update may be busy on this one. Told the moment play is pressed.
        val watch = launch(kotlinx.coroutines.Dispatchers.Default) {
            GlassApp.playback.session.first { it != null && it.status != PlayerController.Status.FAILED }
            job.cancel()
        }
        try {
            job.await()
            true
        } catch (e: kotlinx.coroutines.CancellationException) {
            ensureActive() // cancelled from outside (a newer refresh): pass that on
            false
        } finally {
            watch.cancel()
        }
    }

    /** Pause between batches: slower while something is playing. */
    fun pace(): Long =
        if (GlassApp.playback.session.value?.status == PlayerController.Status.PLAYING) 1_500 else 600

    private const val QUIET_MS = 4_000L
    private const val START_DELAY_MS = 90_000L
    private const val SETTLE_MS = 5_000L
    private const val DAY_MS = 24 * 60 * 60 * 1000L
}

/**
 * Lag monitor: watches every frame of the interface. Freezes are logged to Diagnostics with the
 * screen they happened on, and the share of slow frames in the last minute is shown there.
 */
object Smoothness {
    @Volatile var screen: String = "Start"
        set(value) {
            if (field == value) return
            field = value
            com.bscott.glasstv.CrashGuard.onScreen(GlassApp.instance, value)
        }
    private var started = false
    private var last = 0L
    private val window = ArrayDeque<Pair<Long, Boolean>>() // (time, slow)
    private var lastLogged = 0L

    fun start() {
        if (started) return
        started = true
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

/**
 * Freeze detector: if the interface thread doesn't respond for 4 seconds, records where it's
 * stuck (shown in Diagnostics and on the next start).
 */
object Watchdog {
    private var started = false

    fun start() {
        if (started) return
        started = true
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        Thread({
            var reported = false
            while (true) {
                val ran = java.util.concurrent.atomic.AtomicBoolean(false)
                main.post { ran.set(true) }
                Thread.sleep(4_000)
                if (ran.get()) { reported = false; continue }
                if (reported) continue
                reported = true
                val trace = android.os.Looper.getMainLooper().thread.stackTrace
                val app = trace.filter { it.className.startsWith("com.bscott") }.take(5)
                val where = (trace.take(2) + app).distinct().joinToString(" < ") { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" }
                val text = "Froze on ${Smoothness.screen} · $where"
                Diag.recordProblem(text)
                Diag.log("Frozen", text)
            }
        }, "halo-watchdog").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }.start()
    }
}
