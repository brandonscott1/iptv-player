package com.bscott.glasstv

/**
 * Used only by the screenshot tests: no real playback, and the video area
 * shows a still image so screens can be rendered off-device.
 */
object PreviewMode {
    @Volatile var enabled = false
    @Volatile var video: String? = null
}
