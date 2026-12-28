package onl.schick.dogear

import android.net.Uri
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import onl.schick.dogear.ui.theme.DogearTheme

@Composable
fun LoginScreen(appState: AppState, openLink: (Uri) -> Unit) {
    Surface(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .safeDrawingPadding()
                .padding(32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.displaySmall)
            Text(stringResource(R.string.login_intro), style = MaterialTheme.typography.bodyLarge)
            if (BuildConfig.SPOTIFY_CLIENT_ID.isEmpty()) {
                Text(stringResource(R.string.client_id_missing), color = MaterialTheme.colorScheme.error)
            } else {
                Button(onClick = { openLink(appState.loginUri()) }) { Text(stringResource(R.string.login)) }
            }
            appState.message?.let { Text(it) }
        }
    }
}

@Composable
fun MessageCard(appState: AppState, message: String) {
    Card(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
        ),
    ) {
        Text(message, Modifier.padding(start = 16.dp, top = 16.dp, end = 16.dp))
        Row(Modifier.align(Alignment.End)) {
            if (!appState.connected) {
                TextButton(onClick = appState::connect) { Text(stringResource(R.string.connect)) }
            }
            TextButton(onClick = appState::dismissMessage) { Text(stringResource(R.string.close)) }
        }
    }
}

// --- Library and search ---

@Composable
fun LibraryScreen(
    appState: AppState,
    listState: LazyListState,
    finishedOpen: Boolean,
    onToggleFinished: () -> Unit,
    onSearch: () -> Unit,
) {
    if (appState.library.isEmpty()) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(stringResource(R.string.library_empty))
            Button(onClick = onSearch) { Text(stringResource(R.string.search)) }
        }
        return
    }
    val (finished, unfinished) = appState.library.partition(appState::isFinished)
    LazyColumn(Modifier.fillMaxSize(), listState) {
        // No keys: otherwise the list would scroll along when a started book moves to the top.
        items(unfinished) { uri ->
            val position = appState.savedPosition(uri)
            val progress = appState.libraryProgress(uri)
            BookRow(
                book = appState.libraryBooks[uri],
                position = when {
                    position == null -> stringResource(R.string.not_started)
                    progress == null -> stringResource(
                        R.string.saved_position, position.chapterIndex + 1, formatTime(position.positionMs)
                    )
                    else -> stringResource(
                        R.string.library_position,
                        position.chapterIndex + 1,
                        formatTime(position.positionMs),
                        progress.percent,
                        progress.heardMs / 60_000,
                        progress.totalMs / 60_000,
                    )
                },
                onClick = { appState.openFromLibrary(uri) },
            )
        }
        if (finished.isNotEmpty()) {
            item { FinishedHeader(finished.size, finishedOpen, onToggleFinished) }
        }
        if (finishedOpen) {
            items(finished) { uri ->
                val minutes = (appState.libraryProgress(uri)?.totalMs ?: 0) / 60_000
                BookRow(
                    book = appState.libraryBooks[uri],
                    position = stringResource(R.string.book_finished, minutes),
                    onClick = { appState.openFromLibrary(uri) },
                )
            }
        }
    }
}

@Composable
private fun FinishedHeader(count: Int, open: Boolean, onToggle: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(
                onClickLabel = stringResource(if (open) R.string.collapse else R.string.expand),
                onClick = onToggle,
            )
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.finished_books, count),
            Modifier.weight(1f),
            style = MaterialTheme.typography.titleMedium,
        )
        Icon(painterResource(R.drawable.ic_expand), null, Modifier.rotate(if (open) 180f else 0f))
    }
}

@Composable
fun SearchField(query: String, onQueryChange: (String) -> Unit, onSearch: () -> Unit) {
    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    TextField(
        value = query,
        onValueChange = onQueryChange,
        placeholder = { Text(stringResource(R.string.search_hint)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = {
            focusManager.clearFocus()
            onSearch()
        }),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = Color.Transparent,
            unfocusedContainerColor = Color.Transparent,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .focusRequester(focusRequester),
    )
    // Not when returning from a book to the results.
    LaunchedEffect(Unit) { if (query.isEmpty()) focusRequester.requestFocus() }
}

@Composable
fun SearchScreen(appState: AppState, listState: LazyListState) {
    val results = appState.results
    LazyColumn(Modifier.fillMaxSize(), listState) {
        if (results != null && results.isEmpty()) {
            item { Text(stringResource(R.string.no_results), Modifier.padding(16.dp)) }
        }
        items(results.orEmpty(), key = { it.uri }) { book ->
            BookRow(book, position = null, onClick = { appState.open(book) })
        }
        if (appState.searching) item { Loading() }
        if (results != null && appState.hasMore && !appState.searching) {
            item {
                TextButton(onClick = appState::loadMore, Modifier.padding(horizontal = 8.dp)) {
                    Text(stringResource(R.string.load_more))
                }
            }
        }
    }
}

/** [book] is null while its title is not loaded. */
@Composable
private fun BookRow(book: Book?, position: String?, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Cover(book?.coverUrl, 64.dp)
        Column {
            Text(
                book?.title ?: stringResource(R.string.saved_book),
                style = MaterialTheme.typography.titleMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (book != null) {
                Text(
                    pluralStringResource(R.plurals.author_and_parts, book.parts, book.people, book.parts),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (position != null) {
                Text(
                    position,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

@Composable
private fun Loading() {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) { CircularProgressIndicator() }
}

// --- Book page ---

@Composable
fun BookScreen(appState: AppState, book: Book) {
    val chapters = appState.openChapters
    val current = appState.openPosition?.chapterIndex
    val listState = rememberLazyListState()
    var scrolled by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(chapters) {
        if (chapters == null || scrolled) return@LaunchedEffect
        scrolled = true
        // The header is item 0, so this leaves one chapter visible above the current one.
        val row = chapters.indexOfFirst { it.index == current }
        if (row > 2) listState.scrollToItem(row)
    }

    LazyColumn(Modifier.fillMaxSize(), listState) {
        item { BookHeader(appState, book) }
        if (chapters == null) {
            item {
                if (appState.openLoading) {
                    Loading()
                } else {
                    Column(Modifier.padding(16.dp)) {
                        Text(stringResource(R.string.chapters_unavailable))
                        TextButton(onClick = { appState.open(book) }) { Text(stringResource(R.string.retry)) }
                    }
                }
            }
        }
        items(chapters.orEmpty(), key = { it.index }) { chapter ->
            ChapterRow(
                chapter = chapter,
                progress = appState.openProgress[chapter.index],
                current = chapter.index == current,
                enabled = chapter.playable && !appState.starting,
                // Earlier chapters always count as finished, so there is nothing to choose.
                onMark = if (chapter.index < (current ?: 0)) null else { finished ->
                    appState.markFinished(chapter, finished)
                },
                onClick = { appState.play(chapter) },
            )
        }
    }
}

@Composable
private fun BookHeader(appState: AppState, book: Book) {
    val chapters = appState.openChapters
    val position = appState.openPosition
    val first = chapters?.firstOrNull { it.playable }
    val saved = book.uri in appState.library
    Column(
        Modifier
            .fillMaxWidth()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Cover(book.coverUrl, 120.dp)
            Column {
                Text(book.title, style = MaterialTheme.typography.titleLarge)
                Text(
                    pluralStringResource(R.plurals.author_and_parts, book.parts, book.people, book.parts),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (appState.isPlaying && appState.isActive(book.uri)) {
            Button(onClick = { appState.pause() }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.pause)) }
        } else {
            Button(
                onClick = { if (position != null) appState.resumeOpenBook() else first?.let(appState::play) },
                enabled = first != null && !appState.starting,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    if (position == null) stringResource(R.string.play)
                    else stringResource(R.string.resume_at, position.chapterIndex + 1, formatTime(position.positionMs))
                )
            }
        }
        OutlinedButton(
            onClick = { if (saved) appState.removeFromLibrary(book.uri) else appState.addToLibrary(book.uri) },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(if (saved) R.string.library_remove else R.string.library_add)) }
    }
}

@Composable
private fun ChapterRow(
    chapter: Chapter,
    progress: Long?,
    current: Boolean,
    enabled: Boolean,
    onMark: ((finished: Boolean) -> Unit)?,
    onClick: () -> Unit,
) {
    val duration = formatTime(chapter.durationMs)
    val started = progress != null && progress != FINISHED
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(
                enabled = enabled,
                onClickLabel = stringResource(if (started) R.string.resume else R.string.play),
                onClick = onClick,
            )
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(36.dp, 24.dp), contentAlignment = Alignment.Center) {
            if (progress == FINISHED) {
                // The text below already says "finished".
                Icon(painterResource(R.drawable.ic_check), null, tint = MaterialTheme.colorScheme.primary)
            } else {
                Text("${chapter.index + 1}", style = MaterialTheme.typography.bodyMedium, maxLines = 1)
            }
        }
        Column(Modifier.weight(1f)) {
            Text(
                chapter.title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            )
            Text(
                when {
                    !chapter.playable -> stringResource(R.string.chapter_locked, duration)
                    progress == null -> duration
                    progress == FINISHED -> stringResource(R.string.chapter_finished, duration)
                    else -> stringResource(R.string.chapter_started, formatTime(progress), duration)
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (progress != null && started) {
                ChapterProgress(
                    progress, chapter,
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                )
            }
        }
        if (onMark != null) ChapterMenu(chapter, finished = progress == FINISHED, onMark)
    }
}

@Composable
private fun ChapterMenu(chapter: Chapter, finished: Boolean, onMark: (finished: Boolean) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(painterResource(R.drawable.ic_more), stringResource(R.string.chapter_menu, chapter.index + 1))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(if (finished) R.string.mark_unfinished else R.string.mark_finished)) },
                onClick = { open = false; onMark(!finished) },
            )
        }
    }
}

@Composable
private fun ChapterProgress(positionMs: Long, chapter: Chapter, modifier: Modifier) = LinearProgressIndicator(
    progress = { (positionMs.toFloat() / chapter.durationMs.coerceAtLeast(1)).coerceAtMost(1f) },
    modifier = modifier,
)

// --- About ---

@Composable
fun AboutScreen(openLink: (Uri) -> Unit) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        Column {
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineMedium)
            Text(
                stringResource(R.string.version, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(stringResource(R.string.login_intro), Modifier.padding(top = 8.dp))
        }
        AboutSection(R.string.about_spotify_title, R.string.about_spotify)
        AboutSection(R.string.about_privacy_title, R.string.about_privacy)
        Column {
            AboutSection(R.string.about_license_title, R.string.about_license)
            TextButton(
                onClick = { openLink("https://www.gnu.org/licenses/gpl-3.0.html".toUri()) },
                contentPadding = PaddingValues(0.dp),
            ) { Text(stringResource(R.string.about_show_license)) }
        }
        AboutSection(R.string.about_libraries_title, R.string.about_libraries)
    }
}

@Composable
private fun AboutSection(@StringRes title: Int, @StringRes text: Int) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(text))
    }
}

@Preview(showBackground = true)
@Composable
private fun AboutPreview() = DogearTheme(dynamicColor = false) { Surface { AboutScreen {} } }

// --- Player ---

/** Player plus the attribution and link that Spotify requires wherever its content is shown. */
@Composable
fun BottomBar(appState: AppState, openLink: (Uri) -> Unit) {
    val book = appState.openBook ?: appState.activeBook
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.navigationBarsPadding()) {
            appState.currentPosition?.let { position ->
                PlayerRow(
                    book = appState.activeBook,
                    chapter = appState.currentChapter,
                    position = position,
                    playing = appState.isPlaying,
                    starting = appState.starting,
                    onOpen = { appState.activeBook?.let(appState::open) },
                    onPlay = { appState.resumeActiveBook() },
                    onPause = { appState.pause() },
                    onSeek = if (appState.canSeek) { ms -> appState.seekTo(ms) } else null,
                )
            }
            Attribution(onOpen = { openLink((book?.uri ?: "https://open.spotify.com").toUri()) })
        }
    }
}

@Composable
private fun PlayerRow(
    book: Book?,
    chapter: Chapter?,
    position: Position,
    playing: Boolean,
    starting: Boolean,
    onOpen: () -> Unit,
    onPlay: () -> Unit,
    onPause: () -> Unit,
    onSeek: ((Long) -> Unit)?,
) {
    // Set only while the finger is on the slider.
    var draggedMs by remember(chapter) { mutableStateOf<Long?>(null) }
    val positionMs = draggedMs ?: position.positionMs
    Column {
        Row(
            Modifier
                .clickable(enabled = book != null, onClick = onOpen)
                .padding(start = 16.dp, top = 8.dp, end = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Cover(book?.coverUrl, 48.dp)
            Column(Modifier.weight(1f)) {
                Text(
                    book?.title ?: stringResource(R.string.saved_book),
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    if (chapter == null) {
                        stringResource(
                            R.string.saved_position, position.chapterIndex + 1, formatTime(position.positionMs)
                        )
                    } else {
                        stringResource(
                            R.string.player_position,
                            position.chapterIndex + 1,
                            formatTime(positionMs),
                            formatTime(chapter.durationMs),
                        )
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                if (starting) {
                    CircularProgressIndicator(Modifier.size(24.dp))
                } else {
                    IconButton(onClick = if (playing) onPause else onPlay) {
                        Icon(
                            painterResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play),
                            stringResource(if (playing) R.string.pause else R.string.resume),
                        )
                    }
                }
            }
        }
        if (chapter != null) {
            val description = stringResource(R.string.position_in_chapter)
            Slider(
                value = positionMs.toFloat(),
                onValueChange = { draggedMs = it.toLong() },
                onValueChangeFinished = {
                    draggedMs?.let { onSeek?.invoke(it) }
                    draggedMs = null
                },
                valueRange = 0f..chapter.durationMs.coerceAtLeast(1).toFloat(),
                enabled = onSeek != null,
                modifier = Modifier
                    .padding(horizontal = 16.dp)
                    .semantics { contentDescription = description },
            )
        }
    }
}

@Composable
private fun Attribution(onOpen: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Spotify allows only black or white on colored backgrounds.
        Image(
            painterResource(R.drawable.ic_spotify_logo),
            stringResource(R.string.content_by_spotify),
            colorFilter = ColorFilter.tint(if (isSystemInDarkTheme()) Color.White else Color.Black),
        )
        Spacer(Modifier.weight(1f))
        TextButton(onClick = onOpen) { Text(stringResource(R.string.open_spotify)) }
    }
}

@Preview(showBackground = true)
@Preview(showBackground = true, uiMode = android.content.res.Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun RowsPreview() {
    val book = Book("a", "A Made-up Book With a Rather Long Title for Testing", "Some Author", 12)
    val chapter = Chapter(2, "c", "Chapter Three", 600_000, true)
    DogearTheme(dynamicColor = false) {
        Surface {
            Column {
                BookRow(book, "Part 3, 5:00 · 42% · 125/298 min") {}
                BookRow(null, "Not started") {}
                FinishedHeader(3, open = false) {}
                ChapterRow(chapter.copy(index = 1, title = "Chapter Two"), FINISHED, current = false, enabled = true, null) {}
                ChapterRow(chapter, 300_000, current = true, enabled = true, {}) {}
                ChapterRow(chapter.copy(index = 103), null, current = false, enabled = true, {}) {}
                Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
                    Column {
                        PlayerRow(book, chapter, Position(2, "c", 300_000), playing = true, starting = false, {}, {}, {}, {})
                        Attribution {}
                    }
                }
            }
        }
    }
}
