package com.nexa.tube.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.nexa.tube.NexaApp
import com.nexa.tube.data.InnerTube
import com.nexa.tube.data.VideoItem
import com.nexa.tube.player.PlayerController
import com.nexa.tube.ui.Nav
import com.nexa.tube.ui.components.*
import com.nexa.tube.util.tr
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

object SearchCache {
    var query by mutableStateOf("")
    var submitted by mutableStateOf("")
    var results by mutableStateOf<List<VideoItem>>(emptyList())
    var continuation: String? = null
    var music by mutableStateOf(false)
}

private val kidsBlockWords = listOf("18+", "adult", "sexy", "xxx", "horror", "murder", "nsfw")

@Composable
fun SearchScreen(contentPadding: PaddingValues) {
    val scope = rememberCoroutineScope()
    val lib by NexaApp.library.state.collectAsState()
    val kids = NexaApp.settings.value.kidsMode
    var suggestions by remember { mutableStateOf<List<String>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var loadingMore by remember { mutableStateOf(false) }
    var moreError by remember { mutableStateOf<String?>(null) }
    val focus = remember { FocusRequester() }
    val kb = LocalSoftwareKeyboardController.current
    val listState = rememberLazyListState()

    fun submit(q: String) {
        val query = q.trim(); if (query.isEmpty()) return
        SearchCache.query = query; SearchCache.submitted = query; suggestions = emptyList(); kb?.hide()
        NexaApp.library.addSearch(query)
        scope.launch {
            loading = true; error = null; moreError = null
            try {
                if (SearchCache.music) { SearchCache.results = InnerTube.musicSearch(query); SearchCache.continuation = null }
                else { val p = InnerTube.search(if (kids) "$query for kids" else query); SearchCache.results = p.items; SearchCache.continuation = p.continuation }
            } catch (e: Exception) { error = com.nexa.tube.util.Net.message(e) }
            loading = false
        }
    }

    LaunchedEffect(Unit) { if (SearchCache.submitted.isEmpty()) runCatching { focus.requestFocus() } }
    LaunchedEffect(SearchCache.query) {
        if (SearchCache.query.isNotBlank() && SearchCache.query != SearchCache.submitted) {
            delay(250); suggestions = InnerTube.suggestions(SearchCache.query)
        } else suggestions = emptyList()
    }
    // 1.0.5: endless results — keeps loading the next page (continuation) near the end; retry row on error.
    fun loadMore() {
        val c = SearchCache.continuation
        if (c == null || loadingMore || loading || SearchCache.music || moreError != null) return
        val q = SearchCache.submitted
        if (q.isEmpty() || SearchCache.query != q) return
        loadingMore = true
        scope.launch {
            try {
                // A page can be all duplicates: read up to 3 pages until something new comes.
                var token: String? = c
                var tries = 0
                while (token != null && tries < 3) {
                    tries++
                    val p = InnerTube.search(q, token)
                    if (SearchCache.submitted != q) return@launch
                    val ids = SearchCache.results.map { it.id }.toHashSet()
                    val fresh = p.items.filter { ids.add(it.id) }
                    SearchCache.continuation = p.continuation
                    token = p.continuation
                    if (fresh.isNotEmpty()) { SearchCache.results = SearchCache.results + fresh; break }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (SearchCache.submitted == q) moreError = com.nexa.tube.util.Net.message(e)
            } finally {
                loadingMore = false
            }
        }
    }
    LoadMoreOnScroll(listState) { loadMore() }

    Column(Modifier.fillMaxSize().padding(top = contentPadding.calculateTopPadding())) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { Nav.back() }) { Icon(Icons.Rounded.ArrowBack, tr("পেছনে", "Back")) }
            OutlinedTextField(
                value = SearchCache.query, onValueChange = { SearchCache.query = it },
                modifier = Modifier.weight(1f).focusRequester(focus), singleLine = true, shape = CircleShape,
                placeholder = { Text(if (SearchCache.music) tr("গান খুঁজুন", "Search songs") else tr("ইউটিউবে খুঁজুন", "Search YouTube")) },
                leadingIcon = { Icon(Icons.Rounded.Search, null) },
                trailingIcon = { if (SearchCache.query.isNotEmpty()) IconButton(onClick = { SearchCache.query = "" }) { Icon(Icons.Rounded.Close, tr("মুছুন", "Clear")) } },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { submit(SearchCache.query) }),
            )
        }
        Row(Modifier.padding(horizontal = 14.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill(tr("ভিডিও", "Videos"), !SearchCache.music, { if (SearchCache.music) { SearchCache.music = false; if (SearchCache.submitted.isNotEmpty()) submit(SearchCache.submitted) } }, Icons.Rounded.SmartDisplay)
            Pill(tr("গান", "Songs"), SearchCache.music, { if (!SearchCache.music) { SearchCache.music = true; if (SearchCache.submitted.isNotEmpty()) submit(SearchCache.submitted) } }, Icons.Rounded.MusicNote)
        }
        LazyColumn(state = listState, contentPadding = PaddingValues(bottom = contentPadding.calculateBottomPadding()), modifier = Modifier.fillMaxSize()) {
            val showResults = SearchCache.submitted.isNotEmpty() && SearchCache.query == SearchCache.submitted
            if (!showResults) {
                val list = if (SearchCache.query.isBlank()) lib.searches else suggestions
                items(list, key = { "s$it" }) { s ->
                    Row(Modifier.fillMaxWidth().clickable { submit(s) }.padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (SearchCache.query.isBlank()) Icons.Rounded.History else Icons.Rounded.Search, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(s, Modifier.weight(1f).padding(horizontal = 16.dp))
                        if (SearchCache.query.isBlank()) IconButton(onClick = { NexaApp.library.removeSearch(s) }, Modifier.size(32.dp)) { Icon(Icons.Rounded.Close, null, Modifier.size(18.dp)) }
                        else IconButton(onClick = { SearchCache.query = s }, Modifier.size(32.dp)) { Icon(Icons.Rounded.NorthWest, null, Modifier.size(18.dp)) }
                    }
                }
                if (SearchCache.query.isBlank() && lib.searches.isNotEmpty()) item {
                    TextButton(onClick = { NexaApp.library.clearSearches() }, modifier = Modifier.padding(start = 10.dp)) { Text(tr("সার্চ ইতিহাস মুছুন", "Clear search history")) }
                }
                if (SearchCache.query.isBlank() && lib.searches.isEmpty() && SearchCache.submitted.isEmpty()) item {
                    EmptyState(Icons.Rounded.Search, tr("কী দেখতে চান?", "What do you want to watch?"), tr("কোনো বিজ্ঞাপন নেই, অ্যাকাউন্ট লাগে না।", "No ads, no account needed."))
                }
            } else when {
                loading -> item { Loading() }
                error != null -> item { ErrorBox(error!!) { submit(SearchCache.submitted) } }
                SearchCache.submitted.isNotEmpty() && SearchCache.results.isEmpty() -> item { EmptyState(Icons.Rounded.SearchOff, tr("কিছু পাওয়া যায়নি", "No results")) }
                else -> {
                    val res = SearchCache.results.filter { it.id !in lib.hiddenIds && (!kids || kidsBlockWords.none { w -> it.title.contains(w, true) }) }
                    items(res, key = { "r" + it.id }) { v ->
                        if (SearchCache.music || v.isShort) VideoRow(v, onClick = { open(v, res) }, onMenu = { Nav.menuFor.value = v }, square = SearchCache.music)
                        else VideoCard(v, onClick = { open(v, res) }, onMenu = { Nav.menuFor.value = v })
                    }
                    if (!SearchCache.music && (loadingMore || moreError != null || SearchCache.continuation != null)) item(key = "more") {
                        FeedFooter(loadingMore, moreError) { moreError = null; loadMore() }
                    }
                }
            }
        }
    }
}

private fun open(v: VideoItem, list: List<VideoItem>) {
    if (v.isMusic) { PlayerController.play(v); Nav.playerExpanded.value = true }
    else if (v.isShort) { com.nexa.tube.ui.screens.ShortsState.start(list.filter { it.isShort }, v); Nav.go(com.nexa.tube.ui.Screen.Shorts) }
    else { PlayerController.play(v); Nav.playerExpanded.value = true }
}
