package com.nexa.tube.cast

import android.content.Context
import android.net.wifi.WifiManager
import android.util.Base64
import com.nexa.tube.data.InnerTube
import com.nexa.tube.data.StreamInfo
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.*
import java.util.concurrent.TimeUnit

/** A TV / box on the same Wi-Fi that can play media (UPnP/DLNA "MediaRenderer"). */
data class CastDevice(val name: String, val location: String, val controlUrl: String)

/**
 * Cast to TV over DLNA/UPnP (open standard, no Google SDK): works with smart TVs that show up as
 * "media renderers" on the Wi-Fi — most Samsung, LG, Sony, Panasonic, Hisense/TCL TVs and many boxes.
 *
 * YouTube stream links are tied to the phone's internet address, so the TV never fetches YouTube
 * directly: the phone runs a tiny local web server ([CastProxy]) and relays the HLS stream to the TV.
 */
object Cast {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _devices = MutableStateFlow<List<CastDevice>>(emptyList())
    val devices: StateFlow<List<CastDevice>> = _devices.asStateFlow()
    private val _searching = MutableStateFlow(false)
    val searching: StateFlow<Boolean> = _searching.asStateFlow()
    private val _active = MutableStateFlow<CastDevice?>(null)
    val active: StateFlow<CastDevice?> = _active.asStateFlow()
    private val _status = MutableStateFlow<String?>(null)
    val status: StateFlow<String?> = _status.asStateFlow()

    private const val AVT = "urn:schemas-upnp-org:service:AVTransport:1"

    fun discover(context: Context) {
        if (_searching.value) return
        _searching.value = true
        scope.launch {
            val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            val lock = wifi.createMulticastLock("nexatube-cast").apply { setReferenceCounted(false); acquire() }
            val found = linkedMapOf<String, CastDevice>()
            try {
                val locations = ssdpSearch()
                locations.map { loc -> async { runCatching { describe(loc) }.getOrNull() } }.awaitAll()
                    .filterNotNull().forEach { found[it.controlUrl] = it }
            } finally {
                runCatching { lock.release() }
                _devices.value = found.values.toList()
                _searching.value = false
            }
        }
    }

    private fun ssdpSearch(): Set<String> {
        val msg = "M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 2\r\nST: $AVT\r\n\r\n".toByteArray()
        val out = mutableSetOf<String>()
        DatagramSocket().use { sock ->
            sock.soTimeout = 800
            val group = InetAddress.getByName("239.255.255.250")
            repeat(3) { sock.send(DatagramPacket(msg, msg.size, group, 1900)); Thread.sleep(150) }
            val buf = ByteArray(4096)
            val end = System.currentTimeMillis() + 3500
            while (System.currentTimeMillis() < end) {
                val p = DatagramPacket(buf, buf.size)
                try { sock.receive(p) } catch (_: SocketTimeoutException) { continue }
                val txt = String(p.data, 0, p.length)
                Regex("(?im)^location:\\s*(\\S+)").find(txt)?.groupValues?.get(1)?.let { out.add(it) }
            }
        }
        return out
    }

    private fun describe(location: String): CastDevice? {
        val xml = InnerTube.http.newBuilder().callTimeout(4, TimeUnit.SECONDS).build()
            .newCall(Request.Builder().url(location).build()).execute().use { it.body?.string() } ?: return null
        val name = Regex("<friendlyName>([^<]*)</friendlyName>").find(xml)?.groupValues?.get(1)?.let(::unescape) ?: return null
        val services = Regex("<service>(.*?)</service>", RegexOption.DOT_MATCHES_ALL).findAll(xml).map { it.groupValues[1] }
        val avt = services.firstOrNull { it.contains("AVTransport") } ?: return null
        val ctl = Regex("<controlURL>([^<]*)</controlURL>").find(avt)?.groupValues?.get(1)?.trim() ?: return null
        val base = Regex("<URLBase>([^<]*)</URLBase>").find(xml)?.groupValues?.get(1)?.trim()?.ifEmpty { null } ?: location
        return CastDevice(name, location, URL(URL(base), ctl).toString())
    }

    private fun soap(dev: CastDevice, action: String, args: String): String {
        val body = """<?xml version="1.0" encoding="utf-8"?><s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/"><s:Body><u:$action xmlns:u="$AVT"><InstanceID>0</InstanceID>$args</u:$action></s:Body></s:Envelope>"""
        val req = Request.Builder().url(dev.controlUrl)
            .header("SOAPACTION", "\"$AVT#$action\"")
            .post(body.toRequestBody("text/xml; charset=\"utf-8\"".toMediaType())).build()
        InnerTube.http.newBuilder().callTimeout(8, TimeUnit.SECONDS).build().newCall(req).execute().use { r ->
            val t = r.body?.string().orEmpty()
            if (!r.isSuccessful) throw java.io.IOException("TV said ${r.code}")
            return t
        }
    }

    /** Sends the current video to [dev] (and starts it at [startMs]). */
    fun castTo(context: Context, dev: CastDevice, info: StreamInfo, startMs: Long) {
        scope.launch {
            _status.value = "connecting"
            try {
                val hls = info.hlsUrl ?: throw IllegalStateException("no TV stream")
                val myIp = localIp() ?: throw IllegalStateException("not on Wi-Fi")
                val port = CastProxy.start()
                val url = "http://$myIp:$port/m/" + CastProxy.enc(hls) + ".m3u8"
                val meta = """<DIDL-Lite xmlns="urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/" xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:upnp="urn:schemas-upnp-org:metadata-1-0/upnp/"><item id="0" parentID="-1" restricted="1"><dc:title>${esc(info.title)}</dc:title><dc:creator>${esc(info.author)}</dc:creator><upnp:class>object.item.videoItem</upnp:class><res protocolInfo="http-get:*:application/vnd.apple.mpegurl:*">${esc(url)}</res></item></DIDL-Lite>"""
                runCatching { soap(dev, "Stop", "") }
                soap(dev, "SetAVTransportURI", "<CurrentURI>${esc(url)}</CurrentURI><CurrentURIMetaData>${esc(meta)}</CurrentURIMetaData>")
                soap(dev, "Play", "<Speed>1</Speed>")
                if (startMs > 5000) { delay(2500); runCatching { seek(dev, startMs) } }
                _active.value = dev
                _status.value = "playing"
            } catch (e: Exception) {
                _status.value = "error:" + (e.message ?: "failed")
            }
        }
    }

    private fun seek(dev: CastDevice, ms: Long) {
        val s = ms / 1000
        soap(dev, "Seek", "<Unit>REL_TIME</Unit><Target>%d:%02d:%02d</Target>".format(s / 3600, (s / 60) % 60, s % 60))
    }

    fun pause() { val d = _active.value ?: return; scope.launch { runCatching { soap(d, "Pause", "") } } }
    fun play() { val d = _active.value ?: return; scope.launch { runCatching { soap(d, "Play", "<Speed>1</Speed>") } } }
    fun stop() {
        val d = _active.value ?: return
        _active.value = null; _status.value = null
        scope.launch { runCatching { soap(d, "Stop", "") }; CastProxy.stop() }
    }

    private fun localIp(): String? = NetworkInterface.getNetworkInterfaces().toList()
        .filter { it.isUp && !it.isLoopback }
        .flatMap { it.inetAddresses.toList() }
        .firstOrNull { it is Inet4Address && it.isSiteLocalAddress }?.hostAddress

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
    private fun unescape(s: String) = s.replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'")
}

/**
 * Tiny local HTTP relay for the TV: /m/<b64>.m3u8 = playlist (links rewritten to come back here),
 * /s/<b64> = media bytes (Range passed through). Listens only while casting.
 */
object CastProxy {
    @Volatile private var server: ServerSocket? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun enc(u: String): String = Base64.encodeToString(u.toByteArray(), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    private fun dec(s: String): String = String(Base64.decode(s, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING))

    @Synchronized fun start(): Int {
        server?.let { if (!it.isClosed) return it.localPort }
        val s = ServerSocket(0)
        server = s
        scope.launch {
            while (!s.isClosed) {
                val c = runCatching { s.accept() }.getOrNull() ?: break
                launch { runCatching { handle(c) }; runCatching { c.close() } }
            }
        }
        return s.localPort
    }

    @Synchronized fun stop() { runCatching { server?.close() }; server = null }

    private fun handle(c: Socket) {
        c.soTimeout = 30_000
        val rd = BufferedReader(InputStreamReader(c.getInputStream()))
        val first = rd.readLine() ?: return
        val parts = first.split(" ")
        if (parts.size < 2) return
        val method = parts[0]; val path = parts[1]
        var range: String? = null
        while (true) {
            val l = rd.readLine() ?: break
            if (l.isEmpty()) break
            if (l.startsWith("range:", true)) range = l.substringAfter(':').trim()
        }
        val out = c.getOutputStream()
        when {
            path.startsWith("/m/") -> playlist(out, dec(path.removePrefix("/m/").substringBefore('.')), method == "HEAD")
            path.startsWith("/s/") -> media(out, dec(path.removePrefix("/s/").substringBefore('.')), range, method == "HEAD")
            else -> out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
        }
        out.flush()
    }

    private fun playlist(out: OutputStream, url: String, head: Boolean) {
        val text = InnerTube.http.newCall(Request.Builder().url(url).build()).execute().use { it.body?.string().orEmpty() }
        val rewritten = text.lines().joinToString("\n") { line ->
            when {
                line.startsWith("http") -> link(line)
                line.contains("URI=\"http") -> Regex("URI=\"(http[^\"]+)\"").replace(line) { "URI=\"" + link(it.groupValues[1]) + "\"" }
                else -> line
            }
        }
        val bytes = rewritten.toByteArray()
        out.write("HTTP/1.1 200 OK\r\nContent-Type: application/vnd.apple.mpegurl\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
        if (!head) out.write(bytes)
    }

    private fun link(u: String): String {
        val isList = u.contains("/hls_playlist/") || u.contains("/hls_timedtext_playlist/") || u.contains(".m3u8")
        return if (isList) "/m/" + enc(u) + ".m3u8" else "/s/" + enc(u) + ".ts"
    }

    private fun media(out: OutputStream, url: String, range: String?, head: Boolean) {
        val rb = Request.Builder().url(url)
        range?.let { rb.header("Range", it) }
        InnerTube.http.newCall(rb.build()).execute().use { r ->
            val sb = StringBuilder("HTTP/1.1 ${r.code} ${if (r.code == 206) "Partial Content" else "OK"}\r\n")
            listOf("Content-Type", "Content-Length", "Content-Range", "Accept-Ranges").forEach { h -> r.header(h)?.let { sb.append("$h: $it\r\n") } }
            sb.append("Connection: close\r\n\r\n")
            out.write(sb.toString().toByteArray())
            if (!head) r.body?.byteStream()?.copyTo(out, 64 * 1024)
        }
    }
}
