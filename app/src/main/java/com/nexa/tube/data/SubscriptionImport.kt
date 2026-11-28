package com.nexa.tube.data

import org.json.JSONObject

/**
 * Import YouTube subscriptions without signing in to Google.
 * Accepts the files people can get for free:
 *  - Google Takeout  → "YouTube and YouTube Music/subscriptions/subscriptions.csv"
 *    (columns: Channel Id, Channel Url, Channel Title — header names are translated in other languages,
 *     so columns are found by content, not by header text)
 *  - NewPipe / other apps' export → JSON {"subscriptions":[{"url": ".../channel/UC…", "name": "…"}]}
 *  - OPML (RSS readers) → <outline xmlUrl="...channel_id=UC…" title="…"/>
 */
object SubscriptionImport {
    private val ID = Regex("""UC[A-Za-z0-9_-]{22}""")

    fun parse(text: String): List<ChannelItem> {
        val t = text.removePrefix("\uFEFF").trim()
        val out = when {
            t.startsWith("{") -> parseJson(t)
            t.startsWith("<") -> parseOpml(t)
            else -> parseCsv(t)
        }
        return out.distinctBy { it.id }
    }

    private fun parseJson(t: String): List<ChannelItem> {
        val arr = JSONObject(t).optJSONArray("subscriptions") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            if (o.has("service_id") && o.optInt("service_id") != 0) return@mapNotNull null // 0 = YouTube
            val id = ID.find(o.optString("url"))?.value ?: return@mapNotNull null
            ChannelItem(id, o.optString("name").ifBlank { id })
        }
    }

    private fun parseOpml(t: String): List<ChannelItem> =
        Regex("""<outline[^>]*>""").findAll(t).mapNotNull { m ->
            val tag = m.value
            val id = ID.find(tag)?.value ?: return@mapNotNull null
            val name = Regex("""(?:title|text)="([^"]*)"""").find(tag)?.groupValues?.get(1)?.let(::unescapeXml)
            ChannelItem(id, name?.ifBlank { null } ?: id)
        }.toList()

    private fun parseCsv(t: String): List<ChannelItem> = t.lines().mapNotNull { line ->
        if (line.isBlank()) return@mapNotNull null
        val cols = splitCsv(line)
        val idCol = cols.indexOfFirst { ID.matches(it.trim()) }
        val id = if (idCol >= 0) cols[idCol].trim() else ID.find(line)?.value ?: return@mapNotNull null
        // Title = the last column that is neither the id nor a URL.
        val name = cols.map { it.trim() }.lastOrNull { it.isNotEmpty() && !ID.matches(it) && !it.startsWith("http") }
        ChannelItem(id, name ?: id)
    }

    private fun splitCsv(line: String): List<String> {
        val res = mutableListOf<String>(); val sb = StringBuilder(); var q = false; var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                c == '"' && q && i + 1 < line.length && line[i + 1] == '"' -> { sb.append('"'); i++ }
                c == '"' -> q = !q
                c == ',' && !q -> { res.add(sb.toString()); sb.clear() }
                else -> sb.append(c)
            }
            i++
        }
        res.add(sb.toString()); return res
    }

    private fun unescapeXml(s: String) = s.replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").replace("&apos;", "'")
}
