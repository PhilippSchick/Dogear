package onl.schick.dogear

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BookCacheTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val uri = "spotify:album:abc"
    private val data = Album(
        Book(uri, "Book", "Author", 1),
        listOf(Chapter(0, "spotify:track:aaa", "Part 1", 60_000, true)),
        nextOffset = null,
    )

    @Test
    fun `Saved book is returned until it is cleared`() {
        val cache = BookCache(folder.root)
        assertNull(cache.load(uri))
        cache.save(data)
        assertEquals(data, cache.load(uri))
        cache.clear()
        assertNull(cache.load(uri))
    }

    @Test
    fun `Expired book is ignored and deleted`() {
        val cache = BookCache(folder.root)
        cache.save(data)
        val file = folder.root.listFiles()!!.single()
        assertTrue(file.setLastModified(System.currentTimeMillis() - BookCache.MAX_AGE_MS - 1_000))
        assertNull(cache.load(uri))
        cache.deleteExpired()
        assertEquals(0, folder.root.listFiles()!!.size)
    }

    @Test
    fun `Adding chapters does not extend the lifetime`() {
        val cache = BookCache(folder.root)
        cache.save(data.copy(chapters = emptyList(), nextOffset = 0))
        val file = folder.root.listFiles()!!.single()
        val date = System.currentTimeMillis() / 1000 * 1000 - 60_000
        assertTrue(file.setLastModified(date))
        cache.save(data)
        assertEquals(data, cache.load(uri))
        assertEquals(date, file.lastModified())
    }

    @Test
    fun `Damaged file counts as missing`() {
        val cache = BookCache(folder.root)
        cache.save(data)
        folder.root.listFiles()!!.single().writeText("damaged")
        assertNull(cache.load(uri))
    }
}
