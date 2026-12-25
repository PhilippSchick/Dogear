package onl.schick.dogear

import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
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
)

data class Chapter(
    val index: Int,
    val uri: String,
    val title: String,
    val durationMs: Long,
    val playable: Boolean,
)

class SearchPage(val books: List<Book>, val hasMore: Boolean)

fun spotifyId(uri: String) = uri.substringAfterLast(':')

class SpotifyApi(private val auth: SpotifyAuth) {

    suspend fun search(query: String, offset: Int): SearchPage {
        val page = get("/search?q=${Uri.encode(query)}&type=album&limit=$SEARCH_LIMIT&offset=$offset")
            .getJSONObject("albums")
        val books = page.getJSONArray("items").objects().filterNotNull().map { parseBook(it) }
        return SearchPage(books, !page.isNull("next") && offset + 2 * SEARCH_LIMIT <= 1000)
    }

    suspend fun book(uri: String): Book = parseBook(get("/albums/${spotifyId(uri)}"))

    /** The album already contains its first 50 tracks, so most books need only one request. */
    suspend fun bookWithChapters(uri: String): Pair<Book, List<Chapter>> {
        val album = get("/albums/${spotifyId(uri)}")
        return parseBook(album) to chapters(uri, album.optJSONObject("tracks"))
    }

    /** Loads all tracks, even if there are more than 50. */
    suspend fun chapters(bookUri: String, firstPage: JSONObject? = null): List<Chapter> {
        val result = mutableListOf<Chapter>()
        var offset = 0
        do {
            val page = firstPage?.takeIf { offset == 0 }
                ?: get("/albums/${spotifyId(bookUri)}/tracks?limit=50&offset=$offset")
            val items = page.getJSONArray("items").objects()
            items.forEachIndexed { i, item ->
                if (item != null) result += Chapter(
                    index = offset + i,
                    uri = item.getString("uri"),
                    title = item.optString("name"),
                    durationMs = item.optLong("duration_ms"),
                    playable = item.optBoolean("is_playable", true),
                )
            }
            offset += items.size
        } while (items.isNotEmpty() && !page.isNull("next"))
        return result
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
        val token = auth.accessToken()
        return try {
            send(method, path, body, token)
        } catch (e: ApiException) {
            if (e.status != 401) throw e
            send(method, path, body, auth.accessToken(rejected = token))
        }
    }

    private suspend fun send(method: String, path: String, body: JSONObject?, token: String): String =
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
                val wait = connection.getHeaderField("Retry-After")?.let { "(retry after $it s)" }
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
