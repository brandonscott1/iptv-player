package com.bscott.glasstv

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.bscott.glasstv.data.Net
import com.bscott.glasstv.data.Repository
import com.bscott.glasstv.player.PlayerController

class GlassApp : Application(), ImageLoaderFactory {

    lateinit var repository: Repository
        private set
    lateinit var player: PlayerController
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        com.bscott.glasstv.data.Diag.init(this)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching {
                val where = e.stackTrace.filter { it.className.startsWith("com.bscott") }.take(4).ifEmpty { e.stackTrace.take(4).toList() }
                    .joinToString(" < ") { "${it.fileName}:${it.lineNumber}" }
                val text = "Closed unexpectedly on ${com.bscott.glasstv.data.Smoothness.screen}: ${e.javaClass.simpleName}${e.message?.let { ": " + it.take(120) } ?: ""} · $where"
                com.bscott.glasstv.data.Diag.recordProblem(text)
                com.bscott.glasstv.data.Diag.log("Crash", text)
            }
            previous?.uncaughtException(t, e)
        }
        repository = Repository(this)
        com.bscott.glasstv.data.Diag.secrets = { repository.store.providers.value.flatMap { listOf(it.username.trim(), it.password.trim()) } }
        player = PlayerController(this)
        player.savedUserAgent = { repository.store.workingUserAgent(it) }
        player.rewriteUrl = { id, url -> repository.rewriteStreamUrl(id, url) }
        player.onUserAgentWorked = { id, ua -> repository.store.setWorkingUserAgent(id, ua) }
        // The logo index (~9,000 entries) loads off the main thread; the library waits for it.
        Thread({ com.bscott.glasstv.data.ChannelLogos.init(this) }, "halo-logos").apply { priority = Thread.MIN_PRIORITY }.start()
        repository.start()
    }

    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .okHttpClient(Net.client)
        // 10% of the app's memory for decoded posters (it was 15%; the library needs the room).
        .memoryCache { MemoryCache.Builder(this).maxSizePercent(0.10).build() }
        .diskCache { DiskCache.Builder().directory(cacheDir.resolve("images")).maxSizeBytes(150L * 1024 * 1024).build() }
        .crossfade(false)
        // Photos/artwork without transparency decode at half the memory (and faster) on the Fire Stick.
        .allowRgb565(true)
        .respectCacheHeaders(false)
        .build()

    /** Android says memory is running low: let go of decoded pictures first. */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            freeImageMemory()
            com.bscott.glasstv.data.Diag.log("Memory", "Android asked Halo to free memory (level $level) – cleared cached pictures")
        }
    }

    companion object {
        /** Drops decoded posters/backdrops from memory (they reload from disk when needed). */
        fun freeImageMemory() {
            runCatching { coil.Coil.imageLoader(instance).memoryCache?.clear() }
            runCatching { instance.repository.trimMemory() }
        }

        lateinit var instance: GlassApp
            private set
        val repo: Repository get() = instance.repository
        val playback: PlayerController get() = instance.player
    }
}
