package onl.schick.dogear

import android.app.PendingIntent
import android.content.Intent
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Keeps Dogear alive while listening so the position is saved even when the phone is locked. */
@OptIn(UnstableApi::class)
class PlaybackService : MediaLibraryService() {
    private val appState by lazy { AppState.get(this) }
    private lateinit var player: SpotifyPlayer
    private lateinit var session: MediaLibrarySession
    private val scope = MainScope()

    override fun onCreate() {
        super.onCreate()
        player = SpotifyPlayer(appState)
        session = MediaLibrarySession.Builder(this, player, LibraryCallback())
            .setSessionActivity(
                PendingIntent.getActivity(
                    this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
                )
            )
            .build()
        // Without this, Media3 shows no notification until a controller connects.
        addSession(session)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        appState.onServiceStarted(player::refresh)
        return super.onStartCommand(intent, flags, startId)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    override fun onDestroy() {
        scope.cancel()
        appState.onServiceStopped()
        session.release()
        super.onDestroy()
    }

    /** What Android Auto shows: a single entry that resumes the active book. */
    private inner class LibraryCallback : MediaLibrarySession.Callback {

        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): MediaSession.ConnectionResult {
            val known = controller.packageName == packageName || controller.isTrusted ||
                session.isAutoCompanionController(controller)
            return if (known) super.onConnect(session, controller) else MediaSession.ConnectionResult.reject()
        }

        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<MediaItem>> {
            val metadata = MediaMetadata.Builder().setIsBrowsable(true).setIsPlayable(false).build()
            val root = MediaItem.Builder().setMediaId(ROOT_ID).setMediaMetadata(metadata).build()
            return Futures.immediateFuture(LibraryResult.ofItem(root, params))
        }

        // shortcut: Android Auto is not told when the active book changes, add notifyChildrenChanged with the real library
        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
            val result = SettableFuture.create<LibraryResult<ImmutableList<MediaItem>>>()
            scope.launch {
                val title = if (parentId == ROOT_ID && page == 0) appState.resumableTitle() else null
                player.refresh()
                val items = title?.let { ImmutableList.of(resumeItem(it)) } ?: ImmutableList.of()
                result.set(LibraryResult.ofItemList(items, params))
            }
            return result
        }

        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: List<MediaItem>,
        ): ListenableFuture<List<MediaItem>> =
            // Voice requests carry no ID of ours; Spotify's policy forbids voice control.
            if (mediaItems.singleOrNull()?.mediaId == RESUME_ID) Futures.immediateFuture(mediaItems)
            else Futures.immediateFailedFuture(UnsupportedOperationException())

        private fun resumeItem(title: String) = MediaItem.Builder()
            .setMediaId(RESUME_ID)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(getString(R.string.resume))
                    .setArtist(title)
                    .setIsBrowsable(false)
                    .setIsPlayable(true)
                    .build()
            )
            .build()
    }

    private companion object {
        const val ROOT_ID = "root"
        const val RESUME_ID = "resume"
    }
}

/** Mirrors the Spotify app's playback for Android; Dogear itself produces no audio. */
@OptIn(UnstableApi::class)
private class SpotifyPlayer(private val appState: AppState) : SimpleBasePlayer(Looper.getMainLooper()) {

    fun refresh() = invalidateState()

    override fun getState(): State {
        val builder = State.Builder().setAvailableCommands(
            Player.Commands.Builder().addAll(
                COMMAND_PLAY_PAUSE,
                COMMAND_GET_CURRENT_MEDIA_ITEM,
                COMMAND_GET_TIMELINE,
                COMMAND_GET_METADATA,
                COMMAND_SET_MEDIA_ITEM,
                COMMAND_PREPARE,
            ).build()
        )
        val chapter = appState.currentChapter ?: return builder.build()
        val positionMs = appState.currentPosition?.positionMs ?: 0
        val metadata = MediaMetadata.Builder()
            .setTitle(chapter.title)
            .setArtist(appState.activeBook?.title)
            .build()
        val item = MediaItem.Builder().setMediaId(chapter.uri).setMediaMetadata(metadata).build()
        return builder
            .setPlaylist(
                listOf(
                    MediaItemData.Builder(chapter.uri)
                        .setMediaItem(item)
                        .setDurationUs(chapter.durationMs * 1000)
                        .build()
                )
            )
            .setPlaybackState(if (appState.starting) STATE_BUFFERING else STATE_READY)
            .setPlayWhenReady(
                appState.starting || appState.isPlaying, PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST
            )
            .setContentPositionMs(
                if (appState.isPlaying) PositionSupplier.getExtrapolating(positionMs, 1f)
                else PositionSupplier.getConstant(positionMs)
            )
            .build()
    }

    // Only the active book can be selected, and Spotify needs no preparation.
    override fun handleSetMediaItems(
        mediaItems: List<MediaItem>,
        startIndex: Int,
        startPositionMs: Long,
    ): ListenableFuture<*> = Futures.immediateVoidFuture()

    override fun handlePrepare(): ListenableFuture<*> = Futures.immediateVoidFuture()

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        // Android Auto only binds the service, so onStartCommand has not run yet.
        if (playWhenReady) appState.onServiceStarted(::refresh)
        val job: Job? = when {
            !playWhenReady -> appState.pause()
            appState.starting || appState.isPlaying -> null
            else -> appState.resumeActiveBook()
        }
        val done = SettableFuture.create<Unit>()
        if (job == null) done.set(Unit) else job.invokeOnCompletion { done.set(Unit) }
        return done
    }
}
