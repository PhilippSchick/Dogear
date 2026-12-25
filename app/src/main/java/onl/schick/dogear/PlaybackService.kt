package onl.schick.dogear

import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import android.os.Looper
import androidx.annotation.OptIn
import androidx.annotation.StringRes
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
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
    private var shownBooks: List<Book>? = null

    override fun onCreate() {
        super.onCreate()
        player = SpotifyPlayer(appState, ::refresh)
        session = MediaLibrarySession.Builder(this, player, LibraryCallback())
            .setSessionActivity(
                PendingIntent.getActivity(
                    this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
                )
            )
            .setMediaButtonPreferences(
                listOf(
                    skipButton(
                        CommandButton.ICON_SKIP_BACK_15, R.string.skip_back,
                        Player.COMMAND_SEEK_BACK, CommandButton.SLOT_BACK,
                    ),
                    skipButton(
                        CommandButton.ICON_SKIP_FORWARD_15, R.string.skip_forward,
                        Player.COMMAND_SEEK_FORWARD, CommandButton.SLOT_FORWARD,
                    ),
                    skipButton(
                        CommandButton.ICON_PREVIOUS, R.string.previous_chapter,
                        Player.COMMAND_SEEK_TO_PREVIOUS, CommandButton.SLOT_OVERFLOW,
                    ),
                    skipButton(
                        CommandButton.ICON_NEXT, R.string.next_chapter,
                        Player.COMMAND_SEEK_TO_NEXT, CommandButton.SLOT_OVERFLOW,
                    ),
                )
            )
            .build()
        // Without this, Media3 shows no notification until a controller connects.
        addSession(session)
    }

    private fun skipButton(icon: Int, @StringRes name: Int, command: Int, slot: Int) =
        CommandButton.Builder(icon)
            .setDisplayName(getString(name))
            .setPlayerCommand(command)
            .setSlots(slot)
            .build()

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        appState.onServiceStarted(::refresh)
        return super.onStartCommand(intent, flags, startId)
    }

    private fun refresh() {
        player.refresh()
        val books = appState.booksForCar()
        if (books == shownBooks) return
        shownBooks = books
        session.notifyChildrenChanged(ROOT_ID, books.size, null)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    override fun onDestroy() {
        scope.cancel()
        appState.onServiceStopped()
        session.release()
        super.onDestroy()
    }

    /** What Android Auto shows: the library, with the active book first. */
    private inner class LibraryCallback : MediaLibrarySession.Callback {

        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): MediaSession.ConnectionResult {
            val known = controller.packageName == packageName || controller.isTrusted ||
                session.isAutoCompanionController(controller)
            if (!known) return MediaSession.ConnectionResult.reject()
            // Media3 offers a search by default. Dogear has none in the car: it would also take voice input,
            // and Spotify's policy forbids voice control.
            val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon()
                .remove(SessionCommand.COMMAND_CODE_LIBRARY_SEARCH)
                .build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session, controller)
                .setAvailableSessionCommands(commands)
                .build()
        }

        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<MediaItem>> =
            Futures.immediateFuture(LibraryResult.ofItem(rootItem(), params))

        // Media3 asks for the root before accepting a subscription; without it, list changes never reach the car.
        override fun onGetItem(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            mediaId: String,
        ): ListenableFuture<LibraryResult<MediaItem>> =
            if (mediaId == ROOT_ID) Futures.immediateFuture(LibraryResult.ofItem(rootItem(), null))
            else super.onGetItem(session, browser, mediaId)

        private fun rootItem() = MediaItem.Builder()
            .setMediaId(ROOT_ID)
            .setMediaMetadata(MediaMetadata.Builder().setIsBrowsable(true).setIsPlayable(false).build())
            .build()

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
                appState.loadForCar()
                player.refresh()
                val books = if (parentId == ROOT_ID && page == 0) appState.booksForCar() else emptyList()
                result.set(LibraryResult.ofItemList(books.map { bookItem(it, browser.packageName) }, params))
            }
            return result
        }

        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: List<MediaItem>,
        ): ListenableFuture<List<MediaItem>> =
            // Voice requests carry no ID of ours; Spotify's policy forbids voice control.
            if (mediaItems.singleOrNull()?.let { appState.canResume(it.mediaId) } == true) {
                Futures.immediateFuture(mediaItems)
            } else {
                Futures.immediateFailedFuture(UnsupportedOperationException())
            }

        private fun bookItem(book: Book, browserPackage: String) = MediaItem.Builder()
            .setMediaId(book.uri)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(book.title)
                    .setArtist(book.people)
                    .setArtworkUri(book.coverUrl?.let { grantCover(it, browserPackage) })
                    .setIsBrowsable(false)
                    .setIsPlayable(true)
                    .build()
            )
            .build()
    }

    private fun grantCover(coverUrl: String, browserPackage: String): Uri {
        val uri = CoverProvider.uriFor(this, coverUrl)
        grantUriPermission(browserPackage, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return uri
    }

    private companion object {
        const val ROOT_ID = "root"
    }
}

/** Mirrors the Spotify app's playback for Android; Dogear itself produces no audio. */
@OptIn(UnstableApi::class)
private class SpotifyPlayer(
    private val appState: AppState,
    private val onTick: () -> Unit,
) : SimpleBasePlayer(Looper.getMainLooper()) {
    /** Book chosen in Android Auto, started by the play command that follows. */
    private var selectedUri: String? = null

    fun refresh() = invalidateState()

    override fun getState(): State {
        val builder = State.Builder().setAvailableCommands(
            // Without COMMAND_GET_TIMELINE, or Android Auto shows a queue button for the single chapter.
            Player.Commands.Builder().addAll(
                COMMAND_PLAY_PAUSE,
                COMMAND_GET_CURRENT_MEDIA_ITEM,
                COMMAND_GET_METADATA,
                COMMAND_SET_MEDIA_ITEM,
                COMMAND_PREPARE,
            )
                .apply {
                    if (appState.canSkip) addAll(
                        COMMAND_SEEK_BACK,
                        COMMAND_SEEK_FORWARD,
                        COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
                        COMMAND_SEEK_TO_PREVIOUS,
                        COMMAND_SEEK_TO_NEXT,
                    )
                }
                .build()
        )
            .setSeekBackIncrementMs(SKIP_MS)
            .setSeekForwardIncrementMs(SKIP_MS)
        val chapter = appState.currentChapter ?: return builder.build()
        val positionMs = appState.currentPosition?.positionMs ?: 0
        val metadata = MediaMetadata.Builder()
            .setTitle(chapter.title)
            .setArtist(appState.activeBook?.title)
            .setArtworkUri(appState.activeBook?.coverUrl?.toUri())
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

    override fun handleSetMediaItems(
        mediaItems: List<MediaItem>,
        startIndex: Int,
        startPositionMs: Long,
    ): ListenableFuture<*> {
        selectedUri = mediaItems.singleOrNull()?.mediaId
        return Futures.immediateVoidFuture()
    }

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
        // The player knows only the current chapter, so its suggested target is useless for other chapters.
        when (seekCommand) {
            COMMAND_SEEK_TO_PREVIOUS -> appState.skipToPreviousChapter()
            COMMAND_SEEK_TO_NEXT -> appState.skipToNextChapter()
            else -> return appState.seekTo(positionMs).asFuture()
        }
        // Not waiting for the start shows the new chapter at once and allows further skips.
        return Futures.immediateVoidFuture()
    }

    // Spotify needs no preparation.
    override fun handlePrepare(): ListenableFuture<*> = Futures.immediateVoidFuture()

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        // Android Auto only binds the service, so onStartCommand has not run yet.
        if (playWhenReady) appState.onServiceStarted(onTick)
        val selected = selectedUri
        selectedUri = null
        val alreadyPlaying = appState.isPlaying && !appState.starting
        val job: Job? = when {
            !playWhenReady -> appState.pause()
            // Even while another book is starting: the last choice wins.
            selected != null && !(alreadyPlaying && appState.isActive(selected)) -> appState.resumeBook(selected)
            appState.starting || appState.isPlaying -> null
            else -> appState.resumeActiveBook()
        }
        return job?.asFuture() ?: Futures.immediateVoidFuture()
    }

    private fun Job.asFuture(): ListenableFuture<*> {
        val done = SettableFuture.create<Unit>()
        invokeOnCompletion { done.set(Unit) }
        return done
    }

    private companion object {
        // Must match the "15" in the button icons and texts.
        const val SKIP_MS = 15_000L
    }
}
