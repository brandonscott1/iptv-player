package com.bscott.glasstv.player

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Pauses playback after 30/60/90/120 minutes (falling asleep in front of the TV). */
object SleepTimer {
    private val MINUTES = listOf(0, 30, 60, 90, 120)
    private val _endsAt = MutableStateFlow<Long?>(null)
    val endsAt: StateFlow<Long?> = _endsAt
    internal var warned = false

    /** Off → 30 → 60 → 90 → 120 → Off. Returns what it's now set to, for a notice. */
    fun cycle(now: Long = System.currentTimeMillis()): String {
        val current = _endsAt.value?.let { ((it - now) / 60_000).toInt() } ?: 0
        // The next step up from what's left (so pressing again adds time sensibly).
        val next = MINUTES.firstOrNull { it > current + 1 } ?: 0
        _endsAt.value = if (next == 0) null else now + next * 60_000L
        warned = false
        return label(now)
    }

    fun cancel() { _endsAt.value = null; warned = false }

    fun label(now: Long = System.currentTimeMillis()): String {
        val end = _endsAt.value ?: return "Sleep timer: off"
        val mins = ((end - now + 59_999) / 60_000).coerceAtLeast(1)
        return "Sleep timer: $mins min"
    }
}
