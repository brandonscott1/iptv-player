package com.bscott.glasstv

/**
 * Used only by the screenshot tests: no real playback, and the video area
 * shows a still image so screens can be rendered off-device.
 */
object PreviewMode {
    @Volatile var enabled = false
    @Volatile var video: String? = null
    /** Crash tests: what a text box "types" (the test tool can't run a real one inside a dialog). */
    @Volatile var typed: String? = null
}
