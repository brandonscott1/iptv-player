package com.bscott.glasstv

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.bscott.glasstv.ui.GlassTvApp

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { GlassTvApp() }
        com.bscott.glasstv.data.Smoothness.start()
        com.bscott.glasstv.data.Watchdog.start()
    }

    /**
     * Every button press comes through here. If handling one fails (a row being replaced under the
     * highlight, a stream address Android can't read), that press does nothing, and Halo stays open.
     */
    @android.annotation.SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean = try {
        super.dispatchKeyEvent(event)
    } catch (t: Throwable) {
        com.bscott.glasstv.data.Diag.unexpected("Button press on ${com.bscott.glasstv.data.Smoothness.screen}", t)
        true
    }

    override fun onUserInteraction() {
        // Background library work waits while the remote is in use.
        com.bscott.glasstv.data.Background.lastInputAt = System.currentTimeMillis()
        super.onUserInteraction()
    }

    override fun onStart() {
        super.onStart()
        com.bscott.glasstv.data.Background.opened()
        GlassApp.playback.onForeground()
        GlassApp.repo.refreshIfDue()
    }

    override fun onStop() {
        com.bscott.glasstv.data.Background.foreground = false
        GlassApp.playback.onBackground()
        super.onStop()
    }
}
