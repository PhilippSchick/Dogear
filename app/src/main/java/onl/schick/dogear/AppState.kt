package onl.schick.dogear

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.spotify.protocol.types.PlayerState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException

/** What Spotify currently reports. [chapter] is null if anything but the active book is playing. */
data class Live(val chapter: Chapter?, val positionMs: Long, val paused: Boolean)

/**
 * App state, one per process, shared by the UI and [PlaybackService]. Use from the main thread only.
 *
 * Spotify is reached in two ways: [SpotifyRemote] reports what is playing, pauses and seeks;
 * [SpotifyApi] searches, loads books and starts playback right at a position.
 *
 * Starting a chapter turns tracking off, sends the start command and waits until Spotify really plays
 * the target. Only then is tracking turned on again, so a failed start never overwrites a saved
 * position. While tracking, [ensureLoop] polls Spotify every second and [track] saves the position.
 */
class AppState private constructor(private val app: Context) {
    private val scope = MainScope()
    private val auth = SpotifyAuth(app)
    private val store = PositionStore(app)
    private val api = SpotifyApi(auth, store)
    private val cache = BookCache(File(app.cacheDir, "books"))
    private val bookLock = Mutex()
    private val remote = SpotifyRemote(app, auth::clientId, ::onRemoteChange)

    var loggedIn by mutableStateOf(auth.isLoggedIn)
        private set
    var connected by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)
        private set
    var starting by mutableStateOf(false)
        private set
    var live by mutableStateOf<Live?>(null)
        private set

    var searching by mutableStateOf(false)
        private set
    var results by mutableStateOf<List<Book>?>(null)
        private set
    var hasMore by mutableStateOf(false)
        private set
    private var lastSearch = ""
    private var searchOffset = 0
    private var searchJob: Job? = null

    /** URIs of the saved books; their titles arrive later in [libraryBooks]. */
    var library by mutableStateOf(store.library)
        private set
    val libraryBooks = mutableStateMapOf<String, Book>()
    /** Only books whose chapters are all loaded. */
    private val libraryChapters = mutableStateMapOf<String, List<Chapter>>()
    private var libraryJob: Job? = null

    /** Book open in the UI, not necessarily the one playing. */
    var openBook by mutableStateOf<Book?>(null)
        private set
    var openChapters by mutableStateOf<List<Chapter>?>(null)
        private set
    var openPosition by mutableStateOf<Position?>(null)
        private set
    var openProgress by mutableStateOf<Map<Int, Long>>(emptyMap())
        private set
    var openLoading by mutableStateOf(false)
        private set
    private var openJob: Job? = null

    /** Book whose position is being tracked. */
    var activeBook by mutableStateOf<Book?>(null)
        private set
    var activePosition by mutableStateOf<Position?>(null)
        private set
    // Without a saved position there is nothing to resume.
    private var activeUri: String? = store.activeBookUri?.takeIf { store.load(it) != null }
    private var activeChapters: List<Chapter> = emptyList()
    private var activeJob: Job? = null

    private var startJob: Job? = null
    private var startTarget: Position? = null
    private var lastSaved = 0L

    private val serviceIntent = Intent(app, PlaybackService::class.java)
    private var visible = false
    private var serviceActive = false
    private var onTick: (() -> Unit)? = null
    private var loopJob: Job? = null
    private var lastBusy = 0L
    private var reconnectTried = false

    /** The active book is playing and being tracked. */
    val isPlaying get() = live?.let { it.chapter != null && !it.paused } == true && store.tracking

    /** Chapter and position for the media controls; already the target while starting. */
    val currentPosition: Position?
        get() = if (starting) startTarget else live?.let { now ->
            now.chapter?.let { Position(it.index, it.uri, now.positionMs) }
        } ?: activePosition
    val currentChapter: Chapter?
        get() = currentPosition?.let { position -> activeChapters.find { it.index == position.chapterIndex } }

    init {
        activePosition = activeUri?.let(store::load)
        scope.launch(Dispatchers.IO) { cache.deleteExpired() }
        if (loggedIn) loadActiveBook()
    }

    // --- Login ---

    val clientId get() = auth.clientId

    fun loginUri(clientId: String): Uri = auth.loginUri(clientId)

    fun handleCallback(uri: Uri) {
        scope.launch {
            attempt("Login", R.string.login_failed) {
                auth.handleCallback(uri)
                loggedIn = true
                message = null
                log("Login: ok")
                remote.connect(askUser = false)
                loadActiveBook()
                loadLibrary()
            }
        }
    }

    fun logout() {
        listOf(searchJob, libraryJob, openJob, activeJob, startJob).forEach { it?.cancel() }
        stopService()
        remote.disconnect()
        auth.logout()
        store.clear()
        // The lock waits for a book that is just being saved.
        scope.launch { bookLock.withLock { withContext(Dispatchers.IO) { cache.clear() } } }
        loggedIn = false
        starting = false
        searching = false
        results = null
        hasMore = false
        library = emptyList()
        libraryBooks.clear()
        libraryChapters.clear()
        openBook = null
        openChapters = null
        openPosition = null
        openProgress = emptyMap()
        activeBook = null
        activePosition = null
        activeUri = null
        activeChapters = emptyList()
        message = app.getString(R.string.logged_out)
    }

    // --- Connection to the Spotify app ---

    fun onStart() {
        visible = true
        ensureLoop()
        if (loggedIn) {
            remote.connect(askUser = false)
            loadLibrary()
        }
    }

    fun onStop() {
        visible = false
        live?.let { track(it, force = true) }
    }

    fun onServiceStarted(onTick: () -> Unit) {
        serviceActive = true
        this.onTick = onTick
        ensureLoop()
    }

    fun onServiceStopped() {
        serviceActive = false
        onTick = null
    }

    private fun startService() {
        if (serviceActive) return
        serviceActive = true
        app.startService(serviceIntent)
    }

    private fun stopService() {
        serviceActive = false
        app.stopService(serviceIntent)
    }

    /** Polls Spotify while the app is visible or the service is running, then disconnects. */
    private fun ensureLoop() {
        lastBusy = SystemClock.elapsedRealtime()
        if (loopJob?.isActive == true) return
        loopJob = scope.launch {
            while (visible || serviceActive) {
                tick()
                delay(1000)
            }
            // Let Spotify shut down once Dogear no longer needs it.
            remote.disconnect()
        }
    }

    /** Unfinished books for Android Auto, as far as their titles are loaded. */
    fun booksForCar(): List<Book> {
        if (!loggedIn) return emptyList()
        val active = activeUri?.takeIf { activePosition != null }?.let { activeBook ?: untitled(it) }
        return carBooks(active, library, libraryBooks).filterNot { isFinished(it.uri) }
    }

    /** In the car the app may never have been opened, so nothing has loaded the titles yet. */
    suspend fun loadForCar() {
        if (!loggedIn) return
        loadLibrary()
        activeJob?.join()
        libraryJob?.join()
    }

    fun isActive(uri: String) = uri == activeUri

    fun canResume(uri: String) = loggedIn && (uri == activeUri || uri in library)

    /** In the car playback may start while the app was never opened. */
    private suspend fun ensureConnected() {
        if (connected) return
        if (!loggedIn) throw LoginRequiredException(R.string.error_not_logged_in)
        remote.connect(askUser = false)
        withTimeoutOrNull(15_000) {
            while (!connected) delay(200)
        } ?: throw AppException(R.string.error_not_connected)
    }

    private suspend fun tick() {
        if (connected) {
            try {
                update(remote.state())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log("Position: ${e.javaClass.simpleName}")
                live = null
            }
        }
        onTick?.invoke()
        val now = SystemClock.elapsedRealtime()
        if (visible || starting || isPlaying) lastBusy = now
        if (visible && isPlaying) startService()
        if (now - lastBusy > IDLE_TIMEOUT_MS) stopService()
    }

    fun connect() {
        message = null
        remote.connect(askUser = true)
    }

    private fun onRemoteChange(isConnected: Boolean, error: Throwable?) {
        connected = isConnected
        live = null
        if (error != null) {
            log("App Remote: ${error.javaClass.simpleName}")
            message = app.getString(R.string.connection_failed, error.javaClass.simpleName)
            // Only once: do not keep reopening Spotify after the user has closed it.
            if (serviceActive && !reconnectTried) {
                reconnectTried = true
                scope.launch {
                    delay(10_000)
                    if (serviceActive && !connected) remote.connect(askUser = false)
                }
            }
        }
        if (isConnected) {
            log("App Remote: connected")
            message = null
            reconnectTried = false
        }
    }

    private fun update(state: PlayerState) {
        val previous = live
        val current = Live(
            chapter = playingChapter(state),
            positionMs = state.playbackPosition,
            paused = state.isPaused,
        )
        live = current
        val changed = previous?.paused != current.paused || previous.chapter != current.chapter
        track(current, force = changed)
    }

    private fun playingChapter(state: PlayerState) = state.track?.let {
        findChapter(activeChapters, it.uri, it.name, it.duration)
    }

    /** Saves progress, but only for the active book and never while starting. */
    private fun track(current: Live, force: Boolean) {
        val uri = activeUri ?: return
        val chapter = current.chapter ?: return
        if (starting || !store.tracking) return
        val now = SystemClock.elapsedRealtime()
        if (!force && now - lastSaved < SAVE_INTERVAL_MS) return
        lastSaved = now
        savePosition(
            uri,
            Position(chapter.index, chapter.uri, current.positionMs),
            advance(store.loadProgress(uri), chapter, current.positionMs),
        )
    }

    private fun savePosition(uri: String, position: Position, progress: Map<Int, Long>) {
        store.save(uri, position, progress)
        activePosition = position
        if (openBook?.uri == uri) {
            openPosition = position
            openProgress = shownProgress(uri)
        }
    }

    private fun shownProgress(uri: String) = withEarlierFinished(store.loadProgress(uri), store.load(uri))

    /**
     * Marks a chapter of the open book. One marked as not finished starts from the beginning when
     * tapped; the book's saved position stays, so "Resume" still continues there.
     */
    fun markFinished(chapter: Chapter, finished: Boolean) {
        val uri = openBook?.uri ?: return
        val progress = store.loadProgress(uri)
        store.saveProgress(uri, if (finished) progress + (chapter.index to FINISHED) else progress - chapter.index)
        openProgress = shownProgress(uri)
    }

    // --- Search and chapters ---

    fun search(query: String) {
        lastSearch = query.trim()
        searchOffset = 0
        results = null
        loadResults()
    }

    fun loadMore() = loadResults()

    private fun loadResults() {
        val query = lastSearch
        if (query.isEmpty()) return
        val label = "Search"
        searchJob?.cancel()
        searchJob = scope.launch {
            searching = true
            attempt(label, R.string.search_failed) {
                val page = api.search(query, searchOffset)
                searchOffset += SpotifyApi.SEARCH_LIMIT
                results = (results.orEmpty() + page.books).distinctBy { it.uri }
                hasMore = page.hasMore
                log("$label: ok, ${page.books.size} results")
            }
            searching = false
        }
    }

    fun closeSearch() {
        searchJob?.cancel()
        searching = false
        results = null
        hasMore = false
    }

    // --- Library ---

    /** Adds the book or moves it to the front. */
    fun addToLibrary(uri: String) {
        updateLibrary(listOf(uri) + (library - uri))
        loadLibrary()
    }

    /** Keeps the position, so adding the book again resumes where it stopped. */
    fun removeFromLibrary(uri: String) = updateLibrary(library - uri)

    private fun updateLibrary(uris: List<String>) {
        store.library = uris
        library = uris
    }

    fun savedPosition(uri: String): Position? {
        // Read first so the UI also updates while the active book is playing.
        val active = activePosition
        return if (uri == activeUri) active else store.load(uri)
    }

    /** Null until the chapter lengths are loaded. */
    fun libraryProgress(uri: String): BookProgress? {
        // Read first for the same reason as in savedPosition().
        activePosition
        return libraryChapters[uri]?.let { bookProgress(it, shownProgress(uri)) }
    }

    /** False until the chapters are loaded. */
    fun isFinished(uri: String): Boolean {
        // Read first for the same reason as in savedPosition().
        activePosition
        return libraryChapters[uri]?.let { isBookFinished(it, shownProgress(uri)) } == true
    }

    /**
     * Asks Spotify only for books that are neither loaded nor cached. One at a time, so that the
     * active book is not requested twice at launch. Every step is cached, so that an interrupted
     * book continues where it stopped.
     */
    private suspend fun loadAlbum(uri: String, allChapters: Boolean = true): Album = bookLock.withLock {
        val book = libraryBooks[uri]
        val chapters = libraryChapters[uri]
        if (book != null && chapters != null) return@withLock Album(book, chapters, null)
        var album = withContext(Dispatchers.IO) { cache.load(uri) } ?: api.album(uri).also { save(it) }
        libraryBooks[uri] = album.book
        while (allChapters && album.nextOffset != null) {
            album = api.moreChapters(album).also { save(it) }
        }
        if (album.nextOffset == null) libraryChapters[uri] = album.chapters
        album
    }

    private suspend fun save(album: Album) = withContext(Dispatchers.IO) { cache.save(album) }

    /** Loads the missing titles, and for started books all chapter lengths to show the progress. */
    // shortcut: at least one request per book and week, load only visible rows once libraries get large
    private fun loadLibrary() {
        // A running job also picks up books added meanwhile.
        if (libraryJob?.isActive == true) return
        libraryJob = scope.launch {
            attempt("Library", R.string.library_failed) {
                val tried = mutableSetOf<String>()
                while (true) {
                    val uri = library.firstOrNull { it !in tried && isMissing(it) } ?: break
                    tried += uri
                    try {
                        loadAlbum(uri, allChapters = isStarted(uri))
                    } catch (e: ApiException) {
                        // One withdrawn album must not hide the others.
                        if (e.status != 404) throw e
                    }
                }
            }
        }
    }

    /** Playing or marking a chapter as finished both count. */
    private fun isStarted(uri: String) = store.load(uri) != null || store.loadProgress(uri).isNotEmpty()

    private fun isMissing(uri: String) =
        uri !in libraryBooks || (isStarted(uri) && uri !in libraryChapters)

    /** Without a loaded title the book still opens, so it can be removed. */
    fun openFromLibrary(uri: String) =
        open(libraryBooks[uri] ?: untitled(uri))

    private fun untitled(uri: String) = Book(uri, app.getString(R.string.saved_book), "", 0)

    fun open(book: Book) {
        openBook = book
        openChapters = null
        openPosition = store.load(book.uri)
        openProgress = shownProgress(book.uri)
        openJob?.cancel()
        openLoading = true
        openJob = scope.launch {
            val label = "Chapters"
            attempt(label, R.string.chapters_failed) {
                val chapters = loadAlbum(book.uri).chapters
                openChapters = chapters
                log("$label: ok, ${chapters.size} loaded, ${chapters.count { !it.playable }} locked")
            }
            openLoading = false
        }
    }

    fun closeBook() {
        openJob?.cancel()
        openBook = null
    }

    /** Only the position is stored permanently, so title and chapters are loaded after launch. */
    private fun loadActiveBook() {
        val uri = activeUri ?: return
        activeJob?.cancel()
        activeJob = scope.launch {
            attempt("Saved book", R.string.saved_book_failed) {
                val (book, chapters) = loadAlbum(uri)
                activeChapters = chapters
                activeBook = book
                log("Saved book: ok")
            }
        }
    }

    // --- Playback ---

    /** Continues a started chapter; new and finished ones play from the beginning. */
    fun play(chapter: Chapter) {
        val book = openBook ?: return
        // Not openProgress: going back after skipping ahead by mistake continues where it stopped.
        val positionMs = store.loadProgress(book.uri)[chapter.index]?.takeIf { it != FINISHED } ?: 0
        start(book.uri, Position(chapter.index, chapter.uri, positionMs)) {
            activeJob?.cancel()
            activeBook = book
            activeChapters = openChapters.orEmpty()
        }
    }

    fun resumeOpenBook() {
        val book = openBook ?: return
        val position = openPosition ?: return
        val chapters = openChapters ?: return
        start(book.uri, position) {
            activeJob?.cancel()
            activeBook = book
            activeChapters = chapters
        }
    }

    fun resumeActiveBook(): Job? {
        val uri = activeUri ?: return null
        val position = activePosition ?: return null
        if (activeChapters.isEmpty() && activeJob?.isActive != true) loadActiveBook()
        return start(uri, position) {}
    }

    /** Resumes a saved book that is not open in the UI; a new one starts at its first playable chapter. */
    fun resumeBook(uri: String): Job {
        if (uri == activeUri) resumeActiveBook()?.let { return it }
        startJob?.cancel()
        starting = true
        startTarget = activePosition
        return scope.launch {
            var begin: (() -> Unit)? = null
            attempt("Book", R.string.playback_failed) {
                val (book, chapters) = loadAlbum(uri)
                val position = store.load(uri)
                    ?: chapters.firstOrNull { it.playable }?.let { Position(it.index, it.uri, 0) }
                    ?: throw AppException(R.string.error_not_playing)
                begin = {
                    start(uri, position) {
                        activeJob?.cancel()
                        activeBook = book
                        activeChapters = chapters
                    }
                }
            }
            // Reset first: start() saves the previous book's position only while nothing is starting.
            starting = false
            begin?.invoke()
        }.also { startJob = it }
    }

    private fun start(bookUri: String, target: Position, activate: () -> Unit): Job {
        // Save the position of the previous book before it is replaced.
        live?.let { track(it, force = true) }
        startJob?.cancel()
        starting = true
        startTarget = target
        store.tracking = false
        store.activeBookUri = bookUri
        activeUri = bookUri
        activate()
        activePosition = store.load(bookUri)
        addToLibrary(bookUri)
        // Right away, while the app is still visible: Android forbids the start from the background.
        startService()

        return scope.launch {
            message = null
            val label = "Playback"
            attempt(label, R.string.playback_failed) {
                ensureConnected()
                // After a relaunch the chapter list is needed to recognize the chapter.
                activeJob?.join()
                // Otherwise an album jumps to a random track after the chapter.
                try {
                    remote.shuffleOff()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    log("Shuffle: ${describe(e)}")
                }
                // Only the Web API starts right at the position; App Remote briefly plays the beginning.
                try {
                    val device = api.playbackDevice() ?: throw AppException(R.string.error_no_device)
                    api.play(bookUri, target.chapterUri, target.positionMs, device)
                } catch (e: LoginRequiredException) {
                    throw e
                } catch (e: IOException) {
                    log("Direct start: ${describe(e)}")
                    remote.play(bookUri, target.chapterIndex)
                }
                awaitTarget(target)
                savePosition(bookUri, target, store.loadProgress(bookUri))
                store.tracking = true
                log("$label: ok")
            }
            starting = false
        }.also { startJob = it }
    }

    /**
     * Waits until the requested chapter is really playing and only then seeks. Seeking too early
     * would hit the previous track.
     */
    private suspend fun awaitTarget(target: Position) {
        var sawTarget = false
        var hits = 0
        var misses = 0
        var otherChapter: Chapter? = null
        repeat(ATTEMPTS) {
            val state = remote.state()
            val uri = state.track?.uri
            val isTarget = uri == target.chapterUri ||
                playingChapter(state)?.index == target.chapterIndex
            if (isTarget) {
                sawTarget = true
                if (isAtTarget(state.playbackPosition, state.isPaused, target.positionMs)) {
                    // A stale playing state may match by chance, so check twice.
                    if (++hits == 2) return
                } else if (!state.isPaused) {
                    hits = 0
                    // Do not seek on every pass, Spotify needs a moment.
                    if (++misses % 4 == 2) remote.seekTo(target.positionMs)
                }
            } else {
                hits = 0
                otherChapter = playingChapter(state)
            }
            delay(300)
        }
        if (sawTarget) {
            // Do not silently keep playing at the wrong position.
            remote.pause()
            throw AppException(R.string.error_wrong_position)
        }
        otherChapter?.let {
            // For locked chapters Spotify plays an unlocked one instead, e.g. the sample.
            remote.pause()
            val locked = activeChapters.find { c -> c.index == target.chapterIndex }?.playable == false
            throw AppException(
                if (locked) R.string.error_chapter_locked else R.string.error_wrong_chapter,
                it.index + 1,
                target.chapterIndex + 1,
            )
        }
        throw AppException(R.string.error_not_playing)
    }

    fun pause(): Job = scope.launch {
        attempt("Pause", R.string.pause_failed) {
            remote.pause()
            update(remote.state())
        }
    }

    /** Only within the active book, so music is never skipped. */
    val canSeek get() = live?.chapter != null && store.tracking && !starting

    /** Also while a chapter is starting, so several can be skipped in a row. */
    val canSkip get() = starting || canSeek

    fun seekTo(positionMs: Long): Job = scope.launch {
        attempt("Seek", R.string.seek_failed) {
            val now = live
            val chapter = now?.chapter
            if (chapter == null || !canSeek) return@attempt
            // Just before the end, so Spotify itself moves on to the next chapter.
            val target = positionMs.coerceAtMost(chapter.durationMs - 1_000).coerceAtLeast(0)
            // Shown at once; if the seek fails, the next poll corrects it.
            val moved = now.copy(positionMs = target)
            live = moved
            remote.seekTo(target)
            track(moved, force = true)
        }
    }

    fun skipToNextChapter() = skipTo(::nextChapter)

    fun skipToPreviousChapter() = skipTo(::previousChapter)

    private fun skipTo(choose: (List<Chapter>, Position) -> Chapter?) {
        val uri = activeUri ?: return
        val position = currentPosition ?: return
        if (!canSkip) return
        val chapter = choose(activeChapters, position) ?: return
        if (chapter.index == position.chapterIndex && canSeek) seekTo(0)
        else start(uri, Position(chapter.index, chapter.uri, 0)) {}
    }

    // --- Messages ---

    fun dismissMessage() {
        message = null
    }

    /** [label] goes to the untranslated log, [failed] is shown to the user. */
    private suspend fun attempt(label: String, @StringRes failed: Int, block: suspend () -> Unit) = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        if (e is LoginRequiredException) loggedIn = false
        val reason = if (e is AppException) app.getString(e.textRes, *e.args) else e.message ?: e.javaClass.simpleName
        message = app.getString(failed, reason)
        log("$label: ${describe(e)}")
    }

    /** Unknown error texts might contain content, so only status, type or our own error name. */
    private fun describe(e: Exception) = when (e) {
        is ApiException -> "HTTP ${e.status}"
        is AppException -> (listOf(app.resources.getResourceEntryName(e.textRes)) + e.args).joinToString(" ")
        else -> e.javaClass.simpleName
    }

    private var lastLogged = ""

    /** Visible in Logcat; never log titles, names or other Spotify content. */
    private fun log(line: String) {
        // The poll would otherwise repeat the same error every second.
        if (line == lastLogged) return
        lastLogged = line
        Log.i("Dogear", line)
    }

    companion object {
        private const val SAVE_INTERVAL_MS = 5_000L
        private const val IDLE_TIMEOUT_MS = 10 * 60_000L
        /** Checks in [awaitTarget], 300 ms apart: at least 12 seconds before a start counts as failed. */
        private const val ATTEMPTS = 40

        // Holds only the application context, which lives as long as the process.
        @SuppressLint("StaticFieldLeak")
        private var instance: AppState? = null

        /** Call from the main thread only. */
        fun get(context: Context) =
            instance ?: AppState(context.applicationContext).also { instance = it }
    }
}
