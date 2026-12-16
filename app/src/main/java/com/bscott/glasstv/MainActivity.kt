package com.bscott.glasstv

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.bscott.glasstv.ui.GlassTvApp

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent { GlassTvApp() }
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
