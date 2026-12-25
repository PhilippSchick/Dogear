package onl.schick.dogear

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import onl.schick.dogear.ui.theme.DogearTheme

class MainActivity : ComponentActivity() {
    private val appState by lazy { AppState.get(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) handleIntent(intent)
        setContent {
            DogearTheme {
                Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
                    MainScreen(
                        appState = appState,
                        openLink = ::openLink,
                        modifier = Modifier
                            .padding(innerPadding)
                            .consumeWindowInsets(innerPadding)
                            .imePadding(),
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        appState.onStart()
    }

    override fun onStop() {
        appState.onStop()
        super.onStop()
    }

    private fun handleIntent(intent: Intent) {
        val uri = intent.data ?: return
        if (uri.scheme == "onl.schick.dogear" && uri.host == "callback") appState.handleCallback(uri)
    }

    private fun openLink(uri: Uri) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, R.string.no_app_found, Toast.LENGTH_LONG).show()
        }
    }
}

@Composable
private fun MainScreen(appState: AppState, openLink: (Uri) -> Unit, modifier: Modifier = Modifier) {
    var query by rememberSaveable { mutableStateOf("") }
    var startText by rememberSaveable { mutableStateOf("0:00") }
    val book = appState.openBook

    val searchOpen = appState.searching || appState.results != null
    BackHandler(enabled = book != null || searchOpen) {
        if (book != null) appState.closeBook() else appState.closeSearch()
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineMedium) }
        appState.message?.let { item { Text(it, color = MaterialTheme.colorScheme.error) } }

        if (!appState.loggedIn) {
            item {
                if (BuildConfig.SPOTIFY_CLIENT_ID.isEmpty()) {
                    Text(stringResource(R.string.client_id_missing))
                } else {
                    Button(onClick = { openLink(appState.loginUri()) }) { Text(stringResource(R.string.login)) }
                }
            }
        } else {
            item { ConnectionRow(appState) }
            item { PlaybackCard(appState) }
            if (book == null) {
                searchItems(
                    appState = appState,
                    query = query,
                    onQueryChange = { query = it },
                )
                if (!searchOpen) libraryItems(appState)
            } else {
                bookItems(appState, book, startText, { startText = it }, openLink)
            }
        }

        item {
            HorizontalDivider()
            Text(stringResource(R.string.diagnostics), style = MaterialTheme.typography.labelLarge)
            appState.diagnostics.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
            Text(stringResource(R.string.content_by_spotify), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun ConnectionRow(appState: AppState) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            stringResource(if (appState.connected) R.string.spotify_connected else R.string.spotify_not_connected),
            modifier = Modifier.weight(1f),
        )
        if (!appState.connected) TextButton(onClick = appState::connect) { Text(stringResource(R.string.connect)) }
        TextButton(onClick = appState::logout) { Text(stringResource(R.string.logout)) }
    }
}

@Composable
private fun PlaybackCard(appState: AppState) {
    val position = appState.activePosition
    val live = appState.live
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (position == null) {
                Text(stringResource(R.string.no_position))
            } else {
                Text(appState.activeBook?.title ?: stringResource(R.string.saved_book))
                Text(stringResource(R.string.saved_position, position.chapterIndex + 1, formatTime(position.positionMs)))
            }
            Text(
                when {
                    appState.starting -> stringResource(R.string.now_starting)
                    live == null -> stringResource(R.string.now_unknown)
                    live.chapter == null -> stringResource(R.string.now_other)
                    else -> stringResource(
                        if (live.paused) R.string.now_paused else R.string.now_playing,
                        live.chapter.index + 1,
                        formatTime(live.positionMs),
                    )
                }
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { appState.resumeActiveBook() },
                    enabled = position != null && appState.connected && !appState.starting,
                ) { Text(stringResource(R.string.resume)) }
                OutlinedButton(
                    onClick = { appState.pause() },
                    enabled = live != null && !live.paused && !appState.starting,
                ) { Text(stringResource(R.string.pause)) }
            }
        }
    }
}

private fun LazyListScope.searchItems(
    appState: AppState,
    query: String,
    onQueryChange: (String) -> Unit,
) {
    item {
        val search = { appState.search(query) }
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            label = { Text(stringResource(R.string.search_hint)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { search() }),
            modifier = Modifier.fillMaxWidth(),
        )
        Button(onClick = search, enabled = query.isNotBlank() && !appState.searching) {
            Text(stringResource(R.string.search))
        }
    }
    val results = appState.results
    if (appState.searching || results != null) {
        item { TextButton(onClick = appState::closeSearch) { Text(stringResource(R.string.back_to_library)) } }
    }
    if (results != null && results.isEmpty()) item { Text(stringResource(R.string.no_results)) }
    items(results.orEmpty(), key = { it.uri }) { book ->
        Column(
            Modifier
                .fillMaxWidth()
                .clickable { appState.open(book) }
                .padding(vertical = 8.dp)
        ) {
            Text(book.title, style = MaterialTheme.typography.titleMedium)
            Text(
                pluralStringResource(R.plurals.author_and_parts, book.parts, book.people, book.parts),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
    if (appState.searching) item { Text(stringResource(R.string.loading)) }
    if (results != null && appState.hasMore && !appState.searching) {
        item { TextButton(onClick = appState::loadMore) { Text(stringResource(R.string.load_more)) } }
    }
}

private fun LazyListScope.libraryItems(appState: AppState) {
    item { Text(stringResource(R.string.library), style = MaterialTheme.typography.titleLarge) }
    if (appState.library.isEmpty()) item { Text(stringResource(R.string.library_empty)) }
    items(appState.library, key = { it }) { uri ->
        val book = appState.libraryBooks[uri]
        val position = appState.savedPosition(uri)
        Column(
            Modifier
                .fillMaxWidth()
                .clickable { appState.openFromLibrary(uri) }
                .padding(vertical = 8.dp)
        ) {
            Text(book?.title ?: stringResource(R.string.saved_book), style = MaterialTheme.typography.titleMedium)
            if (book != null) {
                Text(
                    pluralStringResource(R.plurals.author_and_parts, book.parts, book.people, book.parts),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            Text(
                if (position == null) stringResource(R.string.not_started)
                else stringResource(R.string.saved_position, position.chapterIndex + 1, formatTime(position.positionMs)),
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

private fun LazyListScope.bookItems(
    appState: AppState,
    book: Book,
    startText: String,
    onStartTextChange: (String) -> Unit,
    openLink: (Uri) -> Unit,
) {
    val startMs = parseTime(startText)
    val chapters = appState.openChapters
    item {
        TextButton(onClick = appState::closeBook) { Text(stringResource(R.string.back)) }
        Text(book.title, style = MaterialTheme.typography.titleLarge)
        Text(book.people)
        TextButton(onClick = { openLink(Uri.parse(book.uri)) }) {
            Text(stringResource(R.string.open_in_spotify))
        }
        val saved = book.uri in appState.library
        TextButton(
            onClick = { if (saved) appState.removeFromLibrary(book.uri) else appState.addToLibrary(book.uri) },
        ) { Text(stringResource(if (saved) R.string.library_remove else R.string.library_add)) }
        appState.openPosition?.let { position ->
            Button(
                onClick = appState::resumeOpenBook,
                enabled = appState.connected && !appState.starting && chapters != null,
            ) {
                Text(stringResource(R.string.resume_at, position.chapterIndex + 1, formatTime(position.positionMs)))
            }
        }
        OutlinedTextField(
            value = startText,
            onValueChange = onStartTextChange,
            label = { Text(stringResource(R.string.start_position)) },
            isError = startMs == null,
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
    }
    if (chapters == null) item { Text(stringResource(R.string.chapters_unavailable)) }
    items(chapters.orEmpty(), key = { it.index }) { chapter ->
        val enabled = startMs != null && appState.connected && !appState.starting
        val progress = appState.openProgress[chapter.index]
        val duration = formatTime(chapter.durationMs)
        Column(Modifier.fillMaxWidth()) {
            Text("${chapter.index + 1}. ${chapter.title}")
            Text(
                when {
                    !chapter.playable -> stringResource(R.string.chapter_locked, duration)
                    progress == null -> duration
                    progress == FINISHED -> stringResource(R.string.chapter_finished, duration)
                    else -> stringResource(R.string.chapter_started, formatTime(progress), duration)
                },
                style = MaterialTheme.typography.bodySmall,
            )
            if (progress != null) {
                LinearProgressIndicator(
                    // FINISHED is larger than any duration and therefore fills the bar.
                    progress = { (progress.toFloat() / chapter.durationMs.coerceAtLeast(1)).coerceAtMost(1f) },
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                )
            }
            OutlinedButton(
                onClick = { startMs?.let { appState.play(chapter, it) } },
                enabled = enabled,
            ) { Text(stringResource(R.string.play)) }
        }
    }
}
