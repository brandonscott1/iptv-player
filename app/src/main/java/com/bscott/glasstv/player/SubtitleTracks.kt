@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.bscott.glasstv.player

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.Tracks

/** A subtitle track inside the video. [group] and [index] say where the player keeps it. */
data class TextTrack(
    val group: Int,
    val index: Int,
    val language: String?,
    val label: String?,
    /** Only foreign speech and signs, not all the dialogue. */
    val partial: Boolean,
    val hearing: Boolean,
    val commentary: Boolean,
)

/**
 * Chooses between the subtitle tracks inside a video.
 *
 * Films often carry two in English: the full one, and a "forced" one that only covers foreign
 * speech. The forced one is usually marked as the default, and the player library puts "default"
 * first, so Halo showed that one and most lines never appeared.
 */
object SubtitleTracks {
    private val PARTIAL = Regex("""(?i)\b(forced|foreign|signs?|songs?)\b""")
    private val HEARING = Regex("""(?i)\b(sdh|cc|hearing|closed captions?)\b""")
    private val COMMENTARY = Regex("""(?i)comment""")

    fun of(format: Format, group: Int, index: Int): TextTrack? {
        val label = format.label?.trim()?.takeIf { it.isNotEmpty() }
        val language = format.language?.takeIf { it.isNotBlank() && it != C.LANGUAGE_UNDETERMINED }
        // .ts files always list a closed-caption track, whether or not there are any captions.
        val captions = format.sampleMimeType == MimeTypes.APPLICATION_CEA608 || format.sampleMimeType == MimeTypes.APPLICATION_CEA708
        if (captions && language == null && label == null) return null
        return TextTrack(
            group, index, language, label,
            partial = format.selectionFlags and C.SELECTION_FLAG_FORCED != 0 || label?.let(PARTIAL::containsMatchIn) == true,
            hearing = format.roleFlags and (C.ROLE_FLAG_CAPTION or C.ROLE_FLAG_DESCRIBES_MUSIC_AND_SOUND) != 0 || label?.let(HEARING::containsMatchIn) == true,
            commentary = format.roleFlags and C.ROLE_FLAG_COMMENTARY != 0 || label?.let(COMMENTARY::containsMatchIn) == true,
        )
    }

    fun read(tracks: Tracks): List<TextTrack> = tracks.groups.flatMapIndexed { g, group ->
        if (group.type != C.TRACK_TYPE_TEXT) emptyList()
        else (0 until group.length).filter { group.isTrackSupported(it) }.mapNotNull { of(group.getTrackFormat(it), g, it) }
    }

    private fun matches(t: TextTrack, language: String): Boolean {
        val want = language.lowercase().substringBefore('-')
        if (t.language != null) return t.language.lowercase().substringBefore('-') == want
        val name = java.util.Locale(want).getDisplayLanguage(java.util.Locale.ENGLISH)
        return t.label?.contains(name, ignoreCase = true) == true
    }

    /** The track with all the dialogue in [language], or null if the video hasn't got one. */
    fun full(tracks: List<TextTrack>, language: String): TextTrack? =
        tracks.filter { matches(it, language) && !it.partial && !it.commentary }.minByOrNull { if (it.hearing) 1 else 0 }

    /** Better than nothing, when no full subtitles turn up: one without a language, or the partial one. */
    fun fallback(tracks: List<TextTrack>, language: String): TextTrack? =
        tracks.firstOrNull { it.language == null && !it.partial && !it.commentary && !matches(it, language) }
            ?: tracks.firstOrNull { matches(it, language) && !it.commentary }

    /**
     * Whether a track turned out to be partial without saying so: it showed [shown] lines while the
     * full subtitles found online had [expected].
     */
    fun missingLines(shown: Int, expected: Int): Boolean = expected >= 6 && shown < expected * 0.5

    /** So few lines that it's worth comparing with the full subtitles. */
    fun quiet(shown: Int, windowMs: Long): Boolean = shown < windowMs / 60_000.0 * 5

    fun describe(tracks: List<TextTrack>): String =
        if (tracks.isEmpty()) "none in the video"
        else "in the video: " + tracks.joinToString { t ->
            (t.label ?: t.language ?: "unnamed") + listOfNotNull(t.language?.takeIf { t.label != null }, "some lines only".takeIf { t.partial }, "SDH".takeIf { t.hearing }).let { if (it.isEmpty()) "" else it.joinToString(prefix = " [", postfix = "]") }
        }
}
