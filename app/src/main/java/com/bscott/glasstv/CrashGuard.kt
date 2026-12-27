package com.bscott.glasstv

import android.app.Activity
import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Process
import com.bscott.glasstv.data.Background
import com.bscott.glasstv.data.Diag
import com.bscott.glasstv.data.Smoothness
import java.io.File

/**
 * The last line of defence. If something unexpected does get through, Halo writes down what and
 * where, then opens itself again instead of dropping back to the Fire TV home screen. A second
 * crash within a minute closes normally, so it can never go round in circles.
 *
 * It also asks Android why Halo last closed: a freeze or running out of memory ends an app without
 * giving it a chance to write anything down itself.
 */
object CrashGuard {
    private const val MIN_GAP_MS = 60_000L
    private const val RESTART = ":restart"

    private fun prefs(context: Context) = context.getSharedPreferences("halo-crash", Context.MODE_PRIVATE)

    /** True in the tiny helper process that reopens Halo (it loads none of the app). */
    fun isRestartProcess(): Boolean = runCatching {
        (if (Build.VERSION.SDK_INT >= 28) android.app.Application.getProcessName()
        else File("/proc/self/cmdline").readText().substringBefore('\u0000')).endsWith(RESTART)
    }.getOrDefault(false)

    fun install(app: GlassApp) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            runCatching {
                val text = "Closed unexpectedly on ${Smoothness.screen}: ${Diag.describe(e)} · ${memory()}"
                Diag.recordProblem(text)
                Diag.log("Crash", text)
            }
            if (reopen(app)) {
                // The helper ends this process as it starts; this is only in case it doesn't.
                runCatching { Thread.sleep(3_000) }
                Process.killProcess(Process.myPid())
            }
            previous?.uncaughtException(thread, e)
        }
    }

    private fun memory(): String {
        val rt = Runtime.getRuntime()
        return "memory ${(rt.totalMemory() - rt.freeMemory()) / 1_048_576} of ${rt.maxMemory() / 1_048_576} MB"
    }

    /** Whether a crash now may reopen Halo: only while it's on screen, and not twice in a minute. */
    internal fun mayReopen(foreground: Boolean, lastAt: Long, now: Long): Boolean =
        foreground && (now - lastAt > MIN_GAP_MS || lastAt > now)

    private fun reopen(app: GlassApp): Boolean = runCatching {
        if (PreviewMode.enabled || Build.FINGERPRINT.contains("robolectric")) return false
        val p = prefs(app)
        val now = System.currentTimeMillis()
        if (!mayReopen(Background.foreground, p.getLong("reopenedAt", 0L), now)) return false
        p.edit().putLong("reopenedAt", now).commit()
        app.startActivity(
            Intent(app, RestartActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                .putExtra("pid", Process.myPid()),
        )
        true
    }.getOrDefault(false)

    /** Remembers the screen you're on, so a freeze or a memory kill can be traced to it. */
    fun onScreen(context: Context, name: String) {
        runCatching { prefs(context).edit().putString("screen", name).apply() }
    }

    /** Looks up (once) how Halo last ended, and records it if Android closed it for a problem. */
    fun checkLastExit(context: Context) {
        if (Build.VERSION.SDK_INT < 30 || PreviewMode.enabled) return
        runCatching {
            val am = context.getSystemService(ActivityManager::class.java) ?: return
            val exit = am.getHistoricalProcessExitReasons(context.packageName, 0, 8)
                .firstOrNull { it.processName == context.packageName } ?: return
            val p = prefs(context)
            if (exit.timestamp <= p.getLong("exitSeen", 0L)) return
            p.edit().putLong("exitSeen", exit.timestamp).apply()
            val onScreen = exit.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE
            val why = exitReason(exit.reason, onScreen) ?: return
            val text = "$why · last screen ${p.getString("screen", "?")} · using ${exit.pss / 1024} MB in total" +
                (exit.description?.takeIf { it.isNotBlank() }?.let { " · ${it.take(140)}" } ?: "")
            Diag.log("Closed", text)
            // Halo's own note (with the exact line of code) is better when there is one.
            if (!Diag.hasProblemSince(exit.timestamp - 60_000)) Diag.recordProblem(text)
        }
    }

    /** What an Android exit reason means, or null for a normal close (Home, an update, Force stop). */
    internal fun exitReason(reason: Int, onScreen: Boolean): String? = when (reason) {
        ApplicationExitInfo.REASON_ANR -> "Android closed Halo because it stopped responding"
        ApplicationExitInfo.REASON_CRASH -> "Halo crashed"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "The video player or Android crashed underneath Halo"
        ApplicationExitInfo.REASON_LOW_MEMORY -> if (onScreen) "Android closed Halo because the Fire Stick ran out of memory" else null
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "Android closed Halo for using too much"
        ApplicationExitInfo.REASON_SIGNALED -> if (onScreen) "Android ended Halo while it was open" else null
        else -> null
    }
}

/** Runs in its own small process for a moment: ends the crashed Halo, opens a fresh one, and goes. */
class RestartActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pid = intent.getIntExtra("pid", 0)
        if (pid > 0 && pid != Process.myPid()) Process.killProcess(pid)
        startActivity(
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
        )
        finish()
        Runtime.getRuntime().exit(0)
    }
}
