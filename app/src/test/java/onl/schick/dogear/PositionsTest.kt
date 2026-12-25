package onl.schick.dogear

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PositionsTest {
    private val chapters = listOf(
        Chapter(0, "spotify:track:aaa", "Teil 1", 60_000, true),
        Chapter(1, "spotify:track:bbb", "Teil 2", 60_000, true),
    )

    @Test
    fun `Musik gehoert nicht zum Buch`() {
        assertNull(findChapter(chapters, "spotify:track:zzz", "Lied", 60_000))
        assertNull(findChapter(chapters, "spotify:track:zzz", "Teil 1", 200_000))
        assertNull(findChapter(chapters, null, null, 0))
    }

    @Test
    fun `Kapitel wird an der URI erkannt`() {
        assertEquals(0, findChapter(chapters, "spotify:track:aaa", null, 0)?.index)
        assertEquals(1, findChapter(chapters, "spotify:track:bbb", null, 0)?.index)
    }

    @Test
    fun `Andere Fassung wird an Titel und Laenge erkannt`() {
        assertEquals(1, findChapter(chapters, "spotify:track:zzz", "Teil 2", 60_900)?.index)
        val doppelt = chapters + chapters[1].copy(index = 2, uri = "spotify:track:ccc")
        assertNull(findChapter(doppelt, "spotify:track:zzz", "Teil 2", 60_000))
    }

    @Test
    fun `Alter pausierter Stand gilt nicht als angekommen`() {
        assertFalse(isAtTarget(67_828, paused = true, targetMs = 67_828))
        assertFalse(isAtTarget(300, paused = false, targetMs = 67_828))
        assertTrue(isAtTarget(68_100, paused = false, targetMs = 67_828))
    }

    @Test
    fun `Zeit lesen`() {
        assertEquals(750_000L, parseTime("12:30"))
        assertEquals(3_723_000L, parseTime(" 1:02:03 "))
        listOf("", "12", "1:60", "1:2:3:4", "-1:00", "a:10", "1:").forEach { assertNull(it, parseTime(it)) }
    }

    @Test
    fun `Zeit schreiben`() {
        assertEquals("0:00", formatTime(0))
        assertEquals("12:30", formatTime(750_999))
        assertEquals("1:02:03", formatTime(3_723_000))
    }
}
