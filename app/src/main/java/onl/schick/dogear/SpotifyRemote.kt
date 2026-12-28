package onl.schick.dogear

import android.content.Context
import com.spotify.android.appremote.api.ConnectionParams
import com.spotify.android.appremote.api.Connector
import com.spotify.android.appremote.api.SpotifyAppRemote
import com.spotify.protocol.client.CallResult
import com.spotify.protocol.types.PlayerState
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Controls the installed Spotify app through the App Remote SDK. */
class SpotifyRemote(
    private val context: Context,
    private val clientId: () -> String,
    private val onChange: (connected: Boolean, error: Throwable?) -> Unit,
) {
    private var remote: SpotifyAppRemote? = null
    private var connecting = false
    private var wanted = false

    /** [askUser] lets Spotify show a consent dialog. */
    fun connect(askUser: Boolean) {
        wanted = true
        // An explicit tap may replace an attempt that hangs.
        if (remote?.isConnected == true || (connecting && !askUser)) return
        connecting = true
        val params = ConnectionParams.Builder(clientId())
            .setRedirectUri(REDIRECT_URI)
            .showAuthView(askUser)
            .build()
        SpotifyAppRemote.connect(context, params, object : Connector.ConnectionListener {
            override fun onConnected(appRemote: SpotifyAppRemote) {
                connecting = false
                if (!wanted || remote?.isConnected == true) {
                    SpotifyAppRemote.disconnect(appRemote)
                    return
                }
                remote = appRemote
                onChange(true, null)
            }

            // Also called when an established connection drops.
            override fun onFailure(error: Throwable) {
                connecting = false
                if (remote?.isConnected == true) return
                remote = null
                onChange(false, error)
            }
        })
    }

    fun disconnect() {
        wanted = false
        remote?.let { SpotifyAppRemote.disconnect(it) }
        remote = null
        onChange(false, null)
    }

    suspend fun state(): PlayerState = call { playerApi.playerState }

    suspend fun pause() {
        call { playerApi.pause() }
    }

    suspend fun seekTo(positionMs: Long) {
        call { playerApi.seekTo(positionMs) }
    }

    suspend fun play(bookUri: String, chapterIndex: Int) {
        call { playerApi.skipToIndex(bookUri, chapterIndex) }
    }

    suspend fun shuffleOff() {
        call { playerApi.setShuffle(false) }
    }

    private suspend fun <T : Any> call(block: SpotifyAppRemote.() -> CallResult<T>): T {
        val current = remote?.takeIf { it.isConnected } ?: throw AppException(R.string.error_not_connected)
        // If the connection drops mid-call, the SDK may never call back.
        return withTimeoutOrNull(10_000) {
            suspendCancellableCoroutine { continuation ->
                val result = current.block()
                result.setResultCallback { if (continuation.isActive) continuation.resume(it) }
                result.setErrorCallback { if (continuation.isActive) continuation.resumeWithException(it) }
            }
        } ?: throw AppException(R.string.error_no_answer)
    }
}
