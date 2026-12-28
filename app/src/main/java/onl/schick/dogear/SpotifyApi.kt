package onl.schick.dogear

import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.io.Serializable
import java.net.HttpURLConnection
import java.net.URL

class ApiException(val status: Int, message: String) : IOException("HTTP $status $message".trim())

/** An album; Spotify does not mark audiobooks and radio plays as such. */
data class Book(
    val uri: String,
    val title: String,
    val people: String,
    val parts: Int,
    val coverUrl: String? = null,
) : Serializable

/** [index] counts from 0, the UI shows it from 1. Spotify has locked chapters that are not [playable]. */
data class Chapter(
    val index: Int,
    val uri: String,
    val title: String,
    val durationMs: Long,
    val playable: Boolean,
) : Serializable

/** [nextOffset] is where the missing chapters start, or null if all are loaded. */
data class Album(val book: Book, val chapters: List<Chapter>, val nextOffset: Int?) : Serializable

class SearchPage(val books: List<Book>, val hasMore: Boolean)

fun spotifyId(uri: String) = uri.substringAfterLast(':')

class SpotifyApi(private val auth: SpotifyAuth, private val store: PositionStore) {

    suspend fun search(query: String, offset: Int): SearchPage {
        val page = get("/search?q=${Uri.encode(query)}&type=album&limit=$SEARCH_LIMIT&offset=$offset")
            .getJSONObject("albums")
        val books = page.getJSONArray("items").objects().filterNotNull().map { parseBook(it) }
        return SearchPage(books, !page.isNull("next") && offset + 2 * SEARCH_LIMIT <= 1000)
    }

    /** The album already contains its first 50 tracks, so most books need only one request. */
    suspend fun album(uri: String): Album {
        val json = get("/albums/${spotifyId(uri)}")
        val album = Album(parseBook(json), emptyList(), 0)
        return json.optJSONObject("tracks")?.let { album.plus(it, 0) } ?: album
    }

    /** Adds the next up to 50 chapters. */
    suspend fun moreChapters(album: Album): Album {
        val offset = album.nextOffset ?: return album
        return album.plus(get("/albums/${spotifyId(album.book.uri)}/tracks?limit=50&offset=$offset"), offset)
    }

    private fun Album.plus(page: JSONObject, offset: Int): Album {
        val items = page.getJSONArray("items").objects()
        val added = items.mapIndexedNotNull { i, item ->
            if (item == null) null else Chapter(
                index = offset + i,
                uri = item.getString("uri"),
                title = item.optString("name"),
                durationMs = item.optLong("duration_ms"),
                playable = item.optBoolean("is_playable", true),
            )
        }
        val hasMore = items.isNotEmpty() && !page.isNull("next")
        return copy(chapters = chapters + added, nextOffset = if (hasMore) offset + items.size else null)
    }

    /** ID of the playback device: preferably a smartphone, otherwise the active device. */
    suspend fun playbackDevice(): String? {
        val devices = get("/me/player/devices").getJSONArray("devices").objects().filterNotNull()
            .filter { !it.isNull("id") && !it.optBoolean("is_restricted") }
            .sortedByDescending { it.optBoolean("is_active") }
        val device = devices.firstOrNull { it.optString("type").equals("Smartphone", true) }
            ?: devices.firstOrNull()
        return device?.getString("id")
    }

    suspend fun play(bookUri: String, chapterUri: String, positionMs: Long, deviceId: String) {
        val body = JSONObject().put("context_uri", bookUri)
            .put("offset", JSONObject().put("uri", chapterUri))
            .put("position_ms", positionMs)
        request("PUT", "/me/player/play?device_id=${Uri.encode(deviceId)}", body)
    }

    private fun parseBook(json: JSONObject) = Book(
        uri = json.getString("uri"),
        title = json.optString("name"),
        people = json.optJSONArray("artists")?.objects().orEmpty()
            .filterNotNull().joinToString { it.optString("name") },
        parts = json.optInt("total_tracks"),
        // Usually 640, 300 and 64 pixels wide; the middle one suits lists and the book page.
        coverUrl = json.optJSONArray("images")?.objects().orEmpty().filterNotNull().let { images ->
            images.filter { it.optInt("width") >= 200 }.minByOrNull { it.optInt("width") }
                ?: images.firstOrNull()
        }?.getString("url"),
    )

    private suspend fun get(path: String) = JSONObject(request("GET", path))

    private suspend fun request(method: String, path: String, body: JSONObject? = null): String {
        // Spotify limits groups of endpoints separately without publishing them; this split keeps
        // playback working while albums or the search have to wait.
        val group = path.split('/', '?')[1]
        val waitMs = store.blockedUntil(group) - System.currentTimeMillis()
        if (waitMs > 0) throw AppException(R.string.error_rate_limited, (waitMs + 59_999) / 60_000)
        val token = auth.accessToken()
        return try {
            send(method, path, group, body, token)
        } catch (e: ApiException) {
            if (e.status != 401) throw e
            send(method, path, group, body, auth.accessToken(rejected = token))
        }
    }

    private suspend fun send(method: String, path: String, group: String, body: JSONObject?, token: String): String =
        withContext(Dispatchers.IO) {
            val connection =
                URL("https://api.spotify.com/v1$path").openConnection() as HttpURLConnection
            try {
                connection.requestMethod = method
                connection.connectTimeout = 15_000
                connection.readTimeout = 15_000
                connection.setRequestProperty("Authorization", "Bearer $token")
                if (body != null) {
                    connection.doOutput = true
                    connection.setRequestProperty("Content-Type", "application/json")
                    connection.outputStream.use { it.write(body.toString().toByteArray()) }
                }
                val status = connection.responseCode
                if (status in 200..299) {
                    return@withContext connection.inputStream.bufferedReader().use { it.readText() }
                }
                val text = connection.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                val error = runCatching { JSONObject(text).optJSONObject("error") }.getOrNull()
                val retryAfter = connection.getHeaderField("Retry-After")
                if (status == 429) retryAfter?.toLongOrNull()?.let {
                    store.block(group, System.currentTimeMillis() + it * 1000)
                }
                val wait = retryAfter?.let { "(retry after $it s)" }
                throw ApiException(
                    status,
                    listOfNotNull(error?.optString("message"), error?.optString("reason"), wait)
                        .filter { it.isNotEmpty() }.joinToString(" ")
                )
            } finally {
                connection.disconnect()
            }
        }

    private fun JSONArray.objects(): List<JSONObject?> = List(length()) { optJSONObject(it) }

    companion object {
        const val SEARCH_LIMIT = 10
    }
}
