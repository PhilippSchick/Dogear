package onl.schick.dogear

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PositionsTest {
    private val chapters = listOf(
        Chapter(0, "spotify:track:aaa", "Part 1", 60_000, true),
        Chapter(1, "spotify:track:bbb", "Part 2", 60_000, true),
    )

    @Test
    fun `Music does not belong to the book`() {
        assertNull(findChapter(chapters, "spotify:track:zzz", "Song", 60_000))
        assertNull(findChapter(chapters, "spotify:track:zzz", "Part 1", 200_000))
        assertNull(findChapter(chapters, null, null, 0))
    }

    @Test
    fun `Chapter is recognized by its URI`() {
        assertEquals(0, findChapter(chapters, "spotify:track:aaa", null, 0)?.index)
        assertEquals(1, findChapter(chapters, "spotify:track:bbb", null, 0)?.index)
    }

    @Test
    fun `Another version is recognized by title and length`() {
        assertEquals(1, findChapter(chapters, "spotify:track:zzz", "Part 2", 60_900)?.index)
        val ambiguous = chapters + chapters[1].copy(index = 2, uri = "spotify:track:ccc")
        assertNull(findChapter(ambiguous, "spotify:track:zzz", "Part 2", 60_000))
    }

    @Test
    fun `Old paused state does not count as arrived`() {
        assertFalse(isAtTarget(67_828, paused = true, targetMs = 67_828))
        assertFalse(isAtTarget(300, paused = false, targetMs = 67_828))
        assertTrue(isAtTarget(68_100, paused = false, targetMs = 67_828))
    }

    @Test
    fun `Library starts with the albums that already have a position`() {
        val keys = setOf("active", "pos:spotify:album:a", "pos:spotify:show:b")
        assertEquals(listOf("spotify:album:a"), libraryFrom(null, keys))
        assertEquals(listOf("spotify:album:c", "spotify:album:d"), libraryFrom("spotify:album:c spotify:album:d", keys))
        // Removing the last book must not bring the old ones back.
        assertEquals(emptyList<String>(), libraryFrom("", keys))
    }

    @Test
    fun `Car shows the active book first and only once`() {
        val a = Book("a", "A", "", 1)
        val b = Book("b", "B", "", 1)
        val known = mapOf("a" to a, "b" to b)
        assertEquals(listOf(b, a), carBooks(b, listOf("a", "b", "untitled"), known))
        assertEquals(listOf(a), carBooks(null, listOf("a"), known))
        // Removed from the library but still the book to resume.
        assertEquals(listOf(b, a), carBooks(b, listOf("a"), known))
    }

    @Test
    fun `Skipping chapters leaves out locked ones and stops at the ends`() {
        val locked = Chapter(2, "spotify:track:ccc", "Locked", 60_000, false)
        val last = Chapter(3, "spotify:track:ddd", "Last", 60_000, true)
        val all = chapters + locked + last
        fun at(index: Int, ms: Long) = Position(index, "", ms)
        assertEquals(1, nextChapter(all, at(0, 10_000))?.index)
        assertEquals(3, nextChapter(all, at(1, 10_000))?.index)
        assertNull(nextChapter(all, at(3, 10_000)))
        assertEquals(3, previousChapter(all, at(3, 10_000))?.index)
        assertEquals(1, previousChapter(all, at(3, 1_000))?.index)
        assertNull(previousChapter(all, at(0, 1_000)))
    }

    @Test
    fun `Book progress adds up all chapters`() {
        val more = chapters + Chapter(2, "spotify:track:ccc", "Part 3", 120_000, true)
        assertEquals(BookProgress(0, 240_000), bookProgress(more, emptyMap()))
        val heard = bookProgress(more, mapOf(0 to FINISHED, 1 to 30_000L))
        assertEquals(BookProgress(90_000, 240_000), heard)
        assertEquals(37, heard.percent)
        assertEquals(100, bookProgress(more, mapOf(0 to FINISHED, 1 to FINISHED, 2 to FINISHED)).percent)
        assertEquals(0, bookProgress(emptyList(), emptyMap()).percent)
    }

    @Test
    fun `Progress is derived from the old position only until it is saved`() {
        val position = Position(2, "spotify:track:ccc", 5_000)
        assertEquals(mapOf(0 to FINISHED, 1 to FINISHED, 2 to 5_000L), progressFrom(null, position))
        assertEquals(mapOf(0 to FINISHED, 2 to 7_000L), progressFrom("0=$FINISHED 2=7000", position))
        // A new book started in the middle.
        assertEquals(emptyMap<Int, Long>(), progressFrom("", position))
        assertEquals(emptyMap<Int, Long>(), progressFrom(null, null))
    }

    @Test
    fun `Chapters before the current one count as finished`() {
        val progress = mapOf(0 to 5_000L, 2 to 7_000L, 3 to 1_000L)
        val shown = withEarlierFinished(progress, Position(2, "spotify:track:ccc", 7_000))
        assertEquals(mapOf(0 to FINISHED, 1 to FINISHED, 2 to 7_000L, 3 to 1_000L), shown)
        assertEquals(progress, withEarlierFinished(progress, Position(0, "spotify:track:aaa", 5_000)))
        assertEquals(progress, withEarlierFinished(progress, null))
    }

    @Test
    fun `Book is finished once all playable chapters are`() {
        val locked = chapters + Chapter(2, "spotify:track:ccc", "Locked", 60_000, false)
        assertFalse(isBookFinished(locked, mapOf(0 to FINISHED, 1 to 30_000L)))
        assertTrue(isBookFinished(locked, mapOf(0 to FINISHED, 1 to FINISHED)))
        assertFalse(isBookFinished(locked.takeLast(1), emptyMap()))
        assertFalse(isBookFinished(emptyList(), emptyMap()))
    }

    @Test
    fun `Chapter is finished near its end and stays finished`() {
        val started = advance(emptyMap(), chapters[0], 30_000)
        assertEquals(mapOf(0 to 30_000L), started)
        val finished = advance(started, chapters[0], 45_000)
        assertEquals(mapOf(0 to FINISHED), finished)
        assertEquals(finished, advance(finished, chapters[0], 1_000))
        val short = Chapter(3, "spotify:track:ddd", "Intro", 10_000, true)
        assertEquals(mapOf(3 to 1_000L), advance(emptyMap(), short, 1_000))
    }

    @Test
    fun `Time is formatted`() {
        assertEquals("0:00", formatTime(0))
        assertEquals("12:30", formatTime(750_999))
        assertEquals("1:02:03", formatTime(3_723_000))
    }
}
