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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import onl.schick.dogear.ui.theme.DogearTheme

class MainActivity : ComponentActivity() {
    private val appState by lazy { AppState.get(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) handleIntent(intent)
        setContent {
            DogearTheme {
                if (appState.loggedIn) MainScreen(appState, ::openLink) else LoginScreen(appState, ::openLink)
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

/** Library, search and book page between the title bar and the player. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MainScreen(appState: AppState, openLink: (Uri) -> Unit) {
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    // Kept here so both lists stay where they were while a book is open.
    val libraryList = rememberLazyListState()
    val searchList = rememberLazyListState()
    val book = appState.openBook

    val goBack = {
        if (book != null) {
            appState.closeBook()
        } else {
            appState.closeSearch()
            searchOpen = false
            query = ""
        }
    }
    BackHandler(enabled = book != null || searchOpen, onBack = goBack)

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    when {
                        book != null -> Text(book.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        searchOpen -> SearchField(query, { query = it }) { appState.search(query) }
                        else -> Text(stringResource(R.string.app_name))
                    }
                },
                navigationIcon = {
                    if (book != null || searchOpen) {
                        IconButton(onClick = goBack) {
                            Icon(painterResource(R.drawable.ic_back), stringResource(R.string.back))
                        }
                    }
                },
                actions = {
                    if (book == null && !searchOpen) {
                        IconButton(onClick = { searchOpen = true }) {
                            Icon(painterResource(R.drawable.ic_search), stringResource(R.string.search))
                        }
                        MainMenu(appState)
                    }
                },
            )
        },
        bottomBar = { BottomBar(appState, openLink) },
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .consumeWindowInsets(padding)
                .imePadding()
        ) {
            appState.message?.let { MessageCard(appState, it) }
            when {
                book != null -> key(book.uri) { BookScreen(appState, book) }
                searchOpen -> SearchScreen(appState, searchList)
                else -> LibraryScreen(appState, libraryList, onSearch = { searchOpen = true })
            }
        }
    }
}

@Composable
private fun MainMenu(appState: AppState) {
    var menuOpen by remember { mutableStateOf(false) }
    var diagnosticsOpen by rememberSaveable { mutableStateOf(false) }
    var logoutOpen by rememberSaveable { mutableStateOf(false) }

    IconButton(onClick = { menuOpen = true }) {
        Icon(painterResource(R.drawable.ic_more), stringResource(R.string.menu))
    }
    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
        if (!appState.connected) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.connect)) },
                onClick = { menuOpen = false; appState.connect() },
            )
        }
        DropdownMenuItem(
            text = { Text(stringResource(R.string.diagnostics)) },
            onClick = { menuOpen = false; diagnosticsOpen = true },
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.logout)) },
            onClick = { menuOpen = false; logoutOpen = true },
        )
    }

    if (diagnosticsOpen) {
        AlertDialog(
            onDismissRequest = { diagnosticsOpen = false },
            title = { Text(stringResource(R.string.diagnostics)) },
            text = { Text(appState.diagnostics.joinToString("\n")) },
            confirmButton = {
                TextButton(onClick = { diagnosticsOpen = false }) { Text(stringResource(R.string.close)) }
            },
        )
    }
    if (logoutOpen) {
        AlertDialog(
            onDismissRequest = { logoutOpen = false },
            title = { Text(stringResource(R.string.logout_question)) },
            text = { Text(stringResource(R.string.logout_warning)) },
            confirmButton = { TextButton(onClick = appState::logout) { Text(stringResource(R.string.logout)) } },
            dismissButton = {
                TextButton(onClick = { logoutOpen = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}
