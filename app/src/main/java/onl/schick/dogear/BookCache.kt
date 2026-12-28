package onl.schick.dogear

import java.io.File
import java.io.ObjectInputStream
import java.io.ObjectOutputStream

/**
 * Keeps titles and chapter lists on disk to save requests. Only for a week, because the
 * Spotify terms allow storing them temporarily but not permanently.
 */
class BookCache(private val dir: File) {

    /** Null if missing, expired or unreadable, for example after an update changed the classes. */
    fun load(uri: String): Album? = file(uri).takeIf(::isFresh)?.let { file ->
        runCatching {
            ObjectInputStream(file.inputStream().buffered()).use { it.readObject() as Album }
        }.getOrNull()
    }

    /** A failure, such as a full disk, only costs another request later. */
    fun save(album: Album) {
        try {
            dir.mkdirs()
            val file = file(album.book.uri)
            // Adding chapters must not extend the week of those already stored.
            val since = if (isFresh(file)) file.lastModified() else System.currentTimeMillis()
            ObjectOutputStream(file.outputStream().buffered()).use { it.writeObject(album) }
            file.setLastModified(since)
        } catch (_: Exception) {
        }
    }

    fun deleteExpired() {
        dir.listFiles()?.filterNot(::isFresh)?.forEach { it.delete() }
    }

    fun clear() {
        dir.deleteRecursively()
    }

    private fun file(uri: String) = File(dir, spotifyId(uri))

    // A date in the future means the clock was changed, so the age is unknown.
    private fun isFresh(file: File) =
        System.currentTimeMillis() - file.lastModified() in 0 until MAX_AGE_MS

    companion object {
        const val MAX_AGE_MS = 7 * 24 * 60 * 60_000L
    }
}
