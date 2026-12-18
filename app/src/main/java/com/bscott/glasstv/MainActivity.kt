package com.bscott.glasstv

import android.os.Bundle
import android.view.KeyEvent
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

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // Background library work waits while the remote is in use.
        com.bscott.glasstv.data.Background.lastInputAt = System.currentTimeMillis()
        return super.dispatchKeyEvent(event)
    }

    override fun onStart() {
        super.onStart()
        GlassApp.playback.onForeground()
    }

    override fun onStop() {
        GlassApp.playback.onBackground()
        super.onStop()
    }
}
