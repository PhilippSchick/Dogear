package onl.schick.dogear

import android.content.Context
import androidx.core.content.edit
import java.util.Locale
import kotlin.math.abs

data class Position(val chapterIndex: Int, val chapterUri: String, val positionMs: Long)

/** Stores only ID, chapter number and position per book, no titles or covers. */
class PositionStore(context: Context) {
    private val prefs = context.getSharedPreferences("positions", Context.MODE_PRIVATE)

    /** Book most recently started from this app. */
    var activeBookUri: String?
        get() = prefs.getString("active", null)
        set(value) = prefs.edit { putString("active", value) }

    /**
     * True only if the last start reached the requested position. Otherwise a failed seek would
     * overwrite the saved position with the start of the chapter.
     */
    var tracking: Boolean
        get() = prefs.getBoolean("tracking", false)
        set(value) = prefs.edit { putBoolean("tracking", value) }

    fun load(bookUri: String): Position? {
        val parts = prefs.getString("pos:$bookUri", null)?.split('|') ?: return null
        return Position(parts[0].toInt(), parts[1], parts[2].toLong())
    }

    fun save(bookUri: String, position: Position) = prefs.edit {
        putString("pos:$bookUri", "${position.chapterIndex}|${position.chapterUri}|${position.positionMs}")
    }

    fun clear() = prefs.edit { clear() }
}

/** Chapter for the playing URI, or null if something else such as music is playing. */
fun findChapter(chapters: List<Chapter>, uri: String?, title: String?, durationMs: Long): Chapter? {
    if (uri == null) return null
    return chapters.firstOrNull { it.uri == uri }
        // Spotify may play an equivalent version with another ID; ambiguous matches do not count.
        ?: chapters.singleOrNull {
            it.title.isNotEmpty() && it.title == title && abs(it.durationMs - durationMs) <= 2_000
        }
}

/**
 * Paused does not count: right after the start command Spotify still reports the old state, which
 * is exactly on target when resuming, and only then restarts the chapter from the beginning.
 */
fun isAtTarget(positionMs: Long, paused: Boolean, targetMs: Long) =
    !paused && positionMs - targetMs in -2_000..15_000

/** Parses "mm:ss" or "h:mm:ss"; null if the input is invalid. */
fun parseTime(text: String): Long? {
    val parts = text.trim().split(':').map { it.toLongOrNull() ?: return null }
    if (parts.size !in 2..3 || parts.any { it < 0 || it > 9999 } || parts.drop(1).any { it > 59 }) return null
    return parts.fold(0L) { total, part -> total * 60 + part } * 1000
}

fun formatTime(ms: Long): String {
    val seconds = ms / 1000
    return if (seconds >= 3600) {
        String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
    } else {
        String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60)
    }
}
