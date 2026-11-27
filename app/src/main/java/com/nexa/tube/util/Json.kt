package com.nexa.tube.util

import org.json.JSONArray
import org.json.JSONObject

/** Small helpers for walking InnerTube JSON (org.json, no reflection). */

fun JSONObject.obj(vararg path: String): JSONObject? {
    var cur: Any? = this
    for (p in path) {
        cur = (cur as? JSONObject)?.opt(p) ?: return null
    }
    return cur as? JSONObject
}

fun JSONObject.arrAt(vararg path: String): JSONArray? {
    if (path.isEmpty()) return null
    val parent = if (path.size == 1) this else obj(*path.copyOfRange(0, path.size - 1))
    return parent?.optJSONArray(path.last())
}

fun JSONObject.str(name: String): String? =
    if (has(name) && !isNull(name)) optString(name).takeIf { it.isNotEmpty() } else null

fun JSONArray?.objects(): List<JSONObject> {
    if (this == null) return emptyList()
    val out = ArrayList<JSONObject>(length())
    for (i in 0 until length()) optJSONObject(i)?.let { out.add(it) }
    return out
}

/** Text from {simpleText} | {runs:[{text}]} | {content}. */
fun JSONObject?.text(): String? {
    if (this == null) return null
    str("simpleText")?.let { return it }
    str("content")?.let { return it }
    optJSONArray("runs")?.let { runs ->
        val s = runs.objects().joinToString("") { it.optString("text") }
        if (s.isNotEmpty()) return s
    }
    return null
}

/**
 * Collect every JSONObject stored under [key] anywhere below [root].
 * Found objects are not searched again (avoids nested duplicates).
 */
fun findAll(root: Any?, key: String, out: MutableList<JSONObject> = mutableListOf(), limit: Int = 2000): MutableList<JSONObject> {
    fun walk(node: Any?) {
        if (out.size >= limit) return
        when (node) {
            is JSONObject -> {
                val it = node.keys()
                while (it.hasNext()) {
                    val k = it.next()
                    val v = node.opt(k)
                    if (k == key && v is JSONObject) out.add(v) else walk(v)
                }
            }
            is JSONArray -> for (i in 0 until node.length()) walk(node.opt(i))
        }
    }
    walk(root)
    return out
}

fun findFirst(root: Any?, key: String): Any? {
    var found: Any? = null
    fun walk(node: Any?): Boolean {
        when (node) {
            is JSONObject -> {
                val it = node.keys()
                while (it.hasNext()) {
                    val k = it.next()
                    val v = node.opt(k)
                    if (k == key) { found = v; return true }
                    if (walk(v)) return true
                }
            }
            is JSONArray -> for (i in 0 until node.length()) if (walk(node.opt(i))) return true
        }
        return false
    }
    walk(root)
    return found
}

fun findFirstObj(root: Any?, key: String): JSONObject? = findFirst(root, key) as? JSONObject
fun findFirstString(root: Any?, key: String): String? = (findFirst(root, key) as? String)?.takeIf { it.isNotEmpty() }

/** Largest thumbnail url of [{url,width,height}]. */
fun bestThumb(arr: JSONArray?): String? {
    val list = arr.objects()
    if (list.isEmpty()) return null
    val best = list.maxByOrNull { it.optInt("width", 0) } ?: list.last()
    var url = best.optString("url")
    if (url.startsWith("//")) url = "https:$url"
    return url.takeIf { it.isNotEmpty() }
}

/** "1:02:03" / "3:41" -> seconds. Returns 0 when it cannot parse. */
fun parseDuration(text: String?): Int {
    if (text.isNullOrBlank()) return 0
    val parts = text.trim().split(":").map { it.trim().toIntOrNull() ?: return 0 }
    var s = 0
    for (p in parts) s = s * 60 + p
    return s
}

fun formatDuration(sec: Long): String {
    if (sec < 0) return "0:00"
    val h = sec / 3600
    val m = (sec % 3600) / 60
    val s = sec % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

fun compactNumber(n: Long): String = when {
    n >= 1_000_000_000 -> "%.1fB".format(n / 1_000_000_000.0).replace(".0B", "B")
    n >= 1_000_000 -> "%.1fM".format(n / 1_000_000.0).replace(".0M", "M")
    n >= 1_000 -> "%.1fK".format(n / 1_000.0).replace(".0K", "K")
    else -> n.toString()
}
