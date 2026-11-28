package com.nexa.tube.data

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class LocalPlaylist(val id: String, val name: String, val items: List<VideoItem>)

data class HistoryEntry(val item: VideoItem, val watchedAt: Long, val positionMs: Long)

data class LibraryState(
    val history: List<HistoryEntry> = emptyList(),
    val favorites: List<VideoItem> = emptyList(),
    val playlists: List<LocalPlaylist> = emptyList(),
    val subscriptions: List<ChannelItem> = emptyList(),
    val searches: List<String> = emptyList(),
    val hiddenIds: Set<String> = emptySet(),
)

/**
 * Everything personal stays on the phone in one private JSON file
 * (app-internal storage, not readable by other apps, never uploaded).
 */
class Library(context: Context) {
    private val file = File(context.filesDir, "library.json")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(load())
    val state: StateFlow<LibraryState> = _state.asStateFlow()

    private fun load(): LibraryState = runCatching {
        if (!file.exists()) return LibraryState()
        val o = JSONObject(file.readText())
        LibraryState(
            history = o.optJSONArray("history").toObjs().mapNotNull { h ->
                VideoItem.fromJson(h.optJSONObject("item") ?: return@mapNotNull null)?.let { HistoryEntry(it, h.optLong("at"), h.optLong("pos")) }
            },
            favorites = o.optJSONArray("favorites").toObjs().mapNotNull { VideoItem.fromJson(it) },
            playlists = o.optJSONArray("playlists").toObjs().map { p ->
                LocalPlaylist(p.optString("id"), p.optString("name"), p.optJSONArray("items").toObjs().mapNotNull { VideoItem.fromJson(it) })
            },
            subscriptions = o.optJSONArray("subscriptions").toObjs().mapNotNull { ChannelItem.fromJson(it) },
            searches = o.optJSONArray("searches")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList(),
            hiddenIds = o.optJSONArray("hidden")?.let { a -> (0 until a.length()).map { a.optString(it) }.toSet() } ?: emptySet(),
        )
    }.getOrDefault(LibraryState())

    private fun JSONArray?.toObjs(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

    private fun save(s: LibraryState) {
        scope.launch {
            val o = JSONObject()
            o.put("history", JSONArray().apply { s.history.forEach { put(JSONObject().put("item", it.item.toJson()).put("at", it.watchedAt).put("pos", it.positionMs)) } })
            o.put("favorites", JSONArray().apply { s.favorites.forEach { put(it.toJson()) } })
            o.put("playlists", JSONArray().apply { s.playlists.forEach { p -> put(JSONObject().put("id", p.id).put("name", p.name).put("items", JSONArray().apply { p.items.forEach { put(it.toJson()) } })) } })
            o.put("subscriptions", JSONArray().apply { s.subscriptions.forEach { put(it.toJson()) } })
            o.put("searches", JSONArray(s.searches))
            o.put("hidden", JSONArray(s.hiddenIds.toList()))
            synchronized(this@Library) {
                val tmp = File(file.parentFile, "library.json.tmp")
                tmp.writeText(o.toString())
                tmp.renameTo(file)
            }
        }
    }

    private fun update(f: (LibraryState) -> LibraryState) {
        synchronized(this) {
            val n = f(_state.value); _state.value = n; save(n)
        }
    }

    // history
    fun addHistory(item: VideoItem, positionMs: Long = 0) = update { s ->
        val old = s.history.firstOrNull { it.item.id == item.id }
        val e = HistoryEntry(item, System.currentTimeMillis(), if (positionMs > 0) positionMs else old?.positionMs ?: 0)
        s.copy(history = (listOf(e) + s.history.filter { it.item.id != item.id }).take(1000))
    }
    fun savePosition(id: String, positionMs: Long) = update { s ->
        s.copy(history = s.history.map { if (it.item.id == id) it.copy(positionMs = positionMs) else it })
    }
    fun positionOf(id: String): Long = _state.value.history.firstOrNull { it.item.id == id }?.positionMs ?: 0
    fun removeHistory(id: String) = update { s -> s.copy(history = s.history.filter { it.item.id != id }) }
    fun clearHistory() = update { it.copy(history = emptyList()) }

    // favorites
    fun isFavorite(id: String) = _state.value.favorites.any { it.id == id }
    fun toggleFavorite(item: VideoItem) = update { s ->
        if (s.favorites.any { it.id == item.id }) s.copy(favorites = s.favorites.filter { it.id != item.id })
        else s.copy(favorites = listOf(item) + s.favorites)
    }

    // playlists
    fun createPlaylist(name: String, first: VideoItem? = null): String {
        val id = UUID.randomUUID().toString()
        update { s -> s.copy(playlists = s.playlists + LocalPlaylist(id, name.trim().ifEmpty { "Playlist" }, listOfNotNull(first))) }
        return id
    }
    fun renamePlaylist(id: String, name: String) = update { s -> s.copy(playlists = s.playlists.map { if (it.id == id) it.copy(name = name) else it }) }
    fun deletePlaylist(id: String) = update { s -> s.copy(playlists = s.playlists.filter { it.id != id }) }
    fun addToPlaylist(id: String, item: VideoItem) = update { s ->
        s.copy(playlists = s.playlists.map { if (it.id == id && it.items.none { v -> v.id == item.id }) it.copy(items = it.items + item) else it })
    }
    fun removeFromPlaylist(id: String, videoId: String) = update { s ->
        s.copy(playlists = s.playlists.map { if (it.id == id) it.copy(items = it.items.filter { v -> v.id != videoId }) else it })
    }

    // subscriptions (local only)
    fun isSubscribed(channelId: String) = _state.value.subscriptions.any { it.id == channelId }
    /** Adds imported channels (keeps existing ones). Returns how many were new. */
    fun importSubscriptions(list: List<ChannelItem>): Int {
        var added = 0
        update { s ->
            val have = s.subscriptions.map { it.id }.toHashSet()
            val fresh = list.filter { have.add(it.id) }
            added = fresh.size
            s.copy(subscriptions = s.subscriptions + fresh)
        }
        return added
    }
    fun toggleSubscription(ch: ChannelItem) = update { s ->
        if (s.subscriptions.any { it.id == ch.id }) s.copy(subscriptions = s.subscriptions.filter { it.id != ch.id })
        else s.copy(subscriptions = s.subscriptions + ch)
    }

    // search history
    fun addSearch(q: String) = update { s -> s.copy(searches = (listOf(q) + s.searches.filter { !it.equals(q, true) }).take(30)) }
    fun removeSearch(q: String) = update { s -> s.copy(searches = s.searches.filter { it != q }) }
    fun clearSearches() = update { it.copy(searches = emptyList()) }

    // "not interested"
    fun hide(id: String) = update { s -> s.copy(hiddenIds = s.hiddenIds + id) }

    fun clearAll() = update { LibraryState() }
}
