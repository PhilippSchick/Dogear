package onl.schick.dogear

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import java.util.Locale
import kotlin.math.abs

data class Position(val chapterIndex: Int, val chapterUri: String, val positionMs: Long)

/**
 * Stores the library and positions permanently, but no titles or covers. Installed apps already hold
 * data in this format, so a change must still read the old one:
 * - `library`: book URIs separated by spaces
 * - `active`: URI of the book most recently started
 * - `tracking`: see [tracking]
 * - `pos:<book URI>`: `chapterIndex|chapterUri|positionMs`
 * - `progress:<book URI>`: `chapterIndex=positionMs` separated by spaces, or [FINISHED] as position
 * - `blocked:<endpoint group>`: end of Spotify's rate limit in ms since 1970
 */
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

    /** URIs of the saved books, most recently added or started first. */
    var library: List<String>
        get() = libraryFrom(prefs.getString("library", null), prefs.all.keys)
        set(value) = prefs.edit { putString("library", value.joinToString(" ")) }

    fun load(bookUri: String): Position? {
        val parts = prefs.getString("pos:$bookUri", null)?.split('|') ?: return null
        return Position(parts[0].toInt(), parts[1], parts[2].toLong())
    }

    /** Last known state per chapter index: a position in ms or [FINISHED]. */
    fun loadProgress(bookUri: String): Map<Int, Long> =
        progressFrom(prefs.getString("progress:$bookUri", null), load(bookUri))

    fun save(bookUri: String, position: Position, progress: Map<Int, Long>) = prefs.edit {
        putString("pos:$bookUri", "${position.chapterIndex}|${position.chapterUri}|${position.positionMs}")
        putProgress(bookUri, progress)
    }

    fun saveProgress(bookUri: String, progress: Map<Int, Long>) = prefs.edit { putProgress(bookUri, progress) }

    private fun SharedPreferences.Editor.putProgress(bookUri: String, progress: Map<Int, Long>) =
        putString("progress:$bookUri", progress.entries.joinToString(" ") { "${it.key}=${it.value}" })

    /** Until when Spotify wants no more requests to this group of endpoints; survives a restart. */
    fun blockedUntil(group: String) = prefs.getLong("blocked:$group", 0)

    fun block(group: String, until: Long) = prefs.edit { putLong("blocked:$group", until) }

    fun clear() = prefs.edit { clear() }
}

/** Before the library existed only positions were saved, so [saved] is null and their albums are used. */
fun libraryFrom(saved: String?, keys: Set<String>): List<String> =
    saved?.split(' ')?.filter { it.isNotEmpty() }
        ?: keys.filter { it.startsWith("pos:spotify:album:") }.map { it.removePrefix("pos:") }

/** The book to resume comes first; books whose title is not [known] are left out. */
fun carBooks(active: Book?, library: List<String>, known: Map<String, Book>): List<Book> =
    listOfNotNull(active) + library.filter { it != active?.uri }.mapNotNull { known[it] }

/** Saved in place of a position, so this value must never change. */
const val FINISHED = Long.MAX_VALUE

// Spotify's crossfade can skip up to the last 12 seconds, and progress is only saved every 5 seconds.
private const val FINISHED_MARGIN_MS = 20_000L

/** Books from before progress was saved have only a [position]; assume everything before it was heard. */
fun progressFrom(saved: String?, position: Position?): Map<Int, Long> = when {
    saved != null -> saved.split(' ').filter { it.isNotEmpty() }.associate {
        val (index, ms) = it.split('=')
        index.toInt() to ms.toLong()
    }
    position != null -> (0 until position.chapterIndex).associateWith { FINISHED } +
        (position.chapterIndex to position.positionMs)
    else -> emptyMap()
}

/**
 * Everything before the current chapter counts as finished. Not saved, so that starting a later
 * chapter by mistake does not overwrite the progress of the earlier ones.
 */
fun withEarlierFinished(progress: Map<Int, Long>, position: Position?): Map<Int, Long> =
    if (position == null) progress
    else progress + (0 until position.chapterIndex).associateWith { FINISHED }

/** A finished chapter stays finished, even when it is played again. */
fun advance(progress: Map<Int, Long>, chapter: Chapter, positionMs: Long): Map<Int, Long> = when {
    progress[chapter.index] == FINISHED -> progress
    // Very short chapters need at least half their length.
    positionMs >= maxOf(chapter.durationMs - FINISHED_MARGIN_MS, chapter.durationMs / 2) ->
        progress + (chapter.index to FINISHED)
    else -> progress + (chapter.index to positionMs)
}

/** Heard and total time of all chapters together. */
data class BookProgress(val heardMs: Long, val totalMs: Long) {
    val percent get() = if (totalMs > 0) (heardMs * 100 / totalMs).toInt() else 0
}

fun bookProgress(chapters: List<Chapter>, progress: Map<Int, Long>) = BookProgress(
    // FINISHED is larger than any duration and therefore counts as the whole chapter.
    heardMs = chapters.sumOf { minOf(progress[it.index] ?: 0, it.durationMs) },
    totalMs = chapters.sumOf { it.durationMs },
)

/** Locked chapters do not count, because nobody could ever finish them. */
fun isBookFinished(chapters: List<Chapter>, progress: Map<Int, Long>): Boolean {
    val playable = chapters.filter { it.playable }
    return playable.isNotEmpty() && playable.all { progress[it.index] == FINISHED }
}

/** Like the previous button of any player: first back to the start of the chapter, then to the one before. */
fun previousChapter(chapters: List<Chapter>, position: Position): Chapter? =
    if (position.positionMs > 3_000) chapters.find { it.index == position.chapterIndex }
    else chapters.lastOrNull { it.index < position.chapterIndex && it.playable }

fun nextChapter(chapters: List<Chapter>, position: Position): Chapter? =
    chapters.firstOrNull { it.index > position.chapterIndex && it.playable }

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
 * Accepts 2 seconds before to 15 seconds after the target, because playback runs on between checks.
 */
fun isAtTarget(positionMs: Long, paused: Boolean, targetMs: Long) =
    !paused && positionMs - targetMs in -2_000..15_000

fun formatTime(ms: Long): String {
    val seconds = ms / 1000
    return if (seconds >= 3600) {
        String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
    } else {
        String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60)
    }
}
