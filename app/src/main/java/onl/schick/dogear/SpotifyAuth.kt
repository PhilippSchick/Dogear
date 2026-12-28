package onl.schick.dogear

import android.content.Context
import android.net.Uri
import android.util.Base64
import androidx.annotation.StringRes
import androidx.core.content.edit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom

const val REDIRECT_URI = "onl.schick.dogear://callback"

/** An error whose text is shown to the user and can be translated. */
open class AppException(@param:StringRes val textRes: Int, vararg val args: Any) : IOException()

class LoginRequiredException(@StringRes textRes: Int) : AppException(textRes)

/** The client ID without surrounding spaces, or null if [input] cannot be one. */
fun parseClientId(input: String): String? = input.trim().takeIf { Regex("[0-9a-fA-F]{32}").matches(it) }

/** Login via Authorization Code with PKCE, without a client secret. */
class SpotifyAuth(context: Context) {
    private val prefs = context.getSharedPreferences("tokens", Context.MODE_PRIVATE)
    private val refreshLock = Mutex()

    /** Entered by the user, because Spotify allows only five users per client ID; empty before the setup. */
    val clientId get() = prefs.getString("client_id", null).orEmpty()

    // Versions up to 1.1 had a built-in client ID, so their login exists without a saved one.
    val isLoggedIn get() = clientId.isNotEmpty() && prefs.contains("refresh")

    /** Saves [clientId] and returns the URL of the login page. Verifier and state survive a process restart. */
    fun loginUri(clientId: String): Uri {
        val verifier = randomString()
        val state = randomString()
        prefs.edit(commit = true) {
            // Tokens belong to the client ID they were issued for.
            if (clientId != this@SpotifyAuth.clientId) clear()
            putString("client_id", clientId)
            putString("verifier", verifier)
            putString("state", state)
        }
        val challenge = base64Url(
            MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII))
        )
        return Uri.parse("https://accounts.spotify.com/authorize").buildUpon()
            .appendQueryParameter("client_id", clientId)
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("redirect_uri", REDIRECT_URI)
            .appendQueryParameter("code_challenge_method", "S256")
            .appendQueryParameter("code_challenge", challenge)
            .appendQueryParameter("state", state)
            .appendQueryParameter(
                "scope",
                "user-read-playback-state user-modify-playback-state app-remote-control"
            )
            .build()
    }

    suspend fun handleCallback(uri: Uri) {
        val verifier = prefs.getString("verifier", null)
        val state = prefs.getString("state", null)
        if (verifier == null || state == null || uri.getQueryParameter("state") != state) {
            throw AppException(R.string.error_no_pending_login)
        }
        prefs.edit { remove("verifier").remove("state") }
        uri.getQueryParameter("error")?.let { throw AppException(R.string.error_reported, it) }
        val code = uri.getQueryParameter("code") ?: throw AppException(R.string.error_no_code)
        store(
            requestToken(
                "grant_type" to "authorization_code",
                "code" to code,
                "redirect_uri" to REDIRECT_URI,
                "client_id" to clientId,
                "code_verifier" to verifier,
            )
        )
    }

    /** Valid access token; [rejected] is a token Spotify has just refused. */
    suspend fun accessToken(rejected: String? = null): String = refreshLock.withLock {
        val current = prefs.getString("access", null)
        val stillValid = System.currentTimeMillis() < prefs.getLong("expires", 0) - 60_000
        if (current != null && stillValid && current != rejected) return@withLock current

        val refresh = prefs.getString("refresh", null)
            ?: throw LoginRequiredException(R.string.error_not_logged_in)
        // Spotify may replace the refresh token, so a cancelled caller must not lose the response.
        withContext(NonCancellable) {
            val response = requestToken(
                "grant_type" to "refresh_token",
                "refresh_token" to refresh,
                "client_id" to clientId,
            )
            // Logged out during the request, perhaps already logged in again: do not store the old login.
            if (prefs.getString("refresh", null) != refresh) {
                throw LoginRequiredException(R.string.error_not_logged_in)
            }
            store(response)
            response.getString("access_token")
        }
    }

    /** Deletes only the login, not the client ID; [AppState.logout] also deletes the library and positions. */
    fun logout() {
        val id = clientId
        prefs.edit { clear().putString("client_id", id) }
    }

    private fun store(response: JSONObject) = prefs.edit {
        putString("access", response.getString("access_token"))
        putLong("expires", System.currentTimeMillis() + response.getLong("expires_in") * 1000)
        // If the field is missing, the current refresh token stays valid.
        response.optString("refresh_token").takeIf { it.isNotEmpty() }?.let { putString("refresh", it) }
    }

    private suspend fun requestToken(vararg form: Pair<String, String>): JSONObject =
        withContext(Dispatchers.IO) {
            val connection =
                URL("https://accounts.spotify.com/api/token").openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = 15_000
                connection.readTimeout = 15_000
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                val body = form.joinToString("&") { (key, value) -> "$key=${Uri.encode(value)}" }
                connection.outputStream.use { it.write(body.toByteArray()) }

                val status = connection.responseCode
                if (status == 200) {
                    return@withContext JSONObject(
                        connection.inputStream.bufferedReader().use { it.readText() })
                }
                val text = connection.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                val error = runCatching { JSONObject(text).optString("error") }.getOrDefault("")
                if (error == "invalid_grant") {
                    logout()
                    throw LoginRequiredException(R.string.error_login_expired)
                }
                throw AppException(R.string.error_login_server, status, error)
            } finally {
                connection.disconnect()
            }
        }

    private fun randomString() = base64Url(ByteArray(48).also { SecureRandom().nextBytes(it) })

    private fun base64Url(bytes: ByteArray) =
        Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
}
