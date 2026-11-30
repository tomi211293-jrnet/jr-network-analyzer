package com.jrnet.analyzer

import android.os.Bundle
import android.os.SystemClock
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.LinkProperties
import android.net.wifi.WifiManager
import android.Manifest
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.Socket
import java.net.InetAddress
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { AnalyzerScreen() }
    }
}


private fun readWifiSsid(context: Context): String {
    if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return "SSID tidak tersedia"
    return try {
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val raw = wifi.connectionInfo?.ssid?.trim('"')?.trim()
        if (raw.isNullOrBlank() || raw == "<unknown ssid>" || raw == "0x") "SSID tidak tersedia" else raw
    } catch (_: Exception) { "SSID tidak tersedia" }
}

private val night = Color(0xFF060B14)
private val card = Color(0xFF0D1726)
private val cyan = Color(0xFF20D9FF)
private val green = Color(0xFF36F5A4)
private val amber = Color(0xFFFFB547)
private val muted = Color(0xFF8BA2B9)

private data class NetworkSnapshot(
    val type: String,
    val localIp: String,
    val gateway: String,
    val internetAvailable: Boolean,
    val gatewayAvgMs: Long?,
    val internetAvgMs: Long?,
    val jitterMs: Long?,
    val packetLoss: Int,
    val dnsMs: Long?,
    val detail: String
)

private suspend fun runNetworkDiagnostics(context: Context, onStage: (String) -> Unit): NetworkSnapshot = withContext(Dispatchers.IO) {
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    val network = cm.activeNetwork
    val caps = network?.let { cm.getNetworkCapabilities(it) }
    val props = network?.let { cm.getLinkProperties(it) }
    val type = when {
        caps == null -> "OFFLINE"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "WI-FI"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "MOBILE DATA"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ETHERNET"
        else -> "NETWORK"
    }
    val localIp = props?.linkAddresses?.mapNotNull { it.address as? Inet4Address }?.firstOrNull()?.hostAddress ?: "--"
    val gateway = props?.routes?.firstOrNull { it.isDefaultRoute }?.gateway?.hostAddress ?: "--"

    onStage("SCANNING LOCAL GATEWAY")
    val gatewayTimes = mutableListOf<Long>()
    var gatewayFailures = 0
    if (gateway != "--") {
        repeat(4) {
            try {
                val begin = System.nanoTime()
                val reachable = InetAddress.getByName(gateway).isReachable(1200)
                val elapsed = (System.nanoTime() - begin) / 1_000_000
                if (reachable) gatewayTimes.add(elapsed) else gatewayFailures++
            } catch (_: Exception) { gatewayFailures++ }
        }
    } else gatewayFailures = 4

    onStage("TESTING INTERNET PATH")
    val internetTimes = mutableListOf<Long>()
    var internetFailures = 0
    repeat(4) {
        try {
            val socket = Socket()
            val begin = System.nanoTime()
            socket.connect(InetSocketAddress("1.1.1.1", 443), 1800)
            val elapsed = (System.nanoTime() - begin) / 1_000_000
            socket.close()
            internetTimes.add(elapsed)
        } catch (_: Exception) { internetFailures++ }
    }

    onStage("ANALYZING DNS RESPONSE")
    val dnsTime = try {
        val begin = System.nanoTime()
        InetAddress.getAllByName("example.com")
        (System.nanoTime() - begin) / 1_000_000
    } catch (_: Exception) { null }

    val sorted = internetTimes.sorted()
    val jitter = if (sorted.size >= 2) {
        val samples = internetTimes
        val diffs = samples.zipWithNext { a, b -> kotlin.math.abs(b - a) }
        diffs.average().toLong()
    } else null
    NetworkSnapshot(
        type = type,
        localIp = localIp,
        gateway = gateway,
        internetAvailable = internetTimes.isNotEmpty(),
        gatewayAvgMs = gatewayTimes.takeIf { it.isNotEmpty() }?.average()?.toLong(),
        internetAvgMs = internetTimes.takeIf { it.isNotEmpty() }?.average()?.toLong(),
        jitterMs = jitter,
        packetLoss = internetFailures * 25,
        dnsMs = dnsTime,
        detail = when {
            network == null -> "Tidak ada jaringan aktif."
            internetTimes.isEmpty() -> "Gateway terdeteksi, tetapi koneksi TCP ke 1.1.1.1:443 gagal."
            else -> "Uji gateway menggunakan Android reachability; uji internet menggunakan koneksi TCP ke 1.1.1.1:443."
        }
    )
}



private data class LanHost(
    val ip: String,
    val label: String,
    val openPorts: String,
    val detection: String,
    val responded: Boolean,
    val isGateway: Boolean
)
private data class LanScanResult(val subnet: String, val scanned: Int, val hosts: List<LanHost>, val note: String) {
    val respondingCount: Int get() = hosts.count { it.responded }
}

private fun ipv4ToLong(address: Inet4Address): Long =
    address.address.fold(0L) { value, byte -> (value shl 8) or (byte.toLong() and 0xffL) }

private fun longToIpv4(value: Long): String =
    listOf(24, 16, 8, 0).joinToString(".") { shift -> ((value shr shift) and 0xffL).toString() }

private suspend fun runLanScan(context: Context, onProgress: (Int, Int, String) -> Unit, onHostFound: (LanHost) -> Unit = {}): LanScanResult = withContext(Dispatchers.IO) {
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    // Scan the active Wi-Fi/Ethernet network when possible. If a VPN is active,
    // select the underlying local Wi-Fi/Ethernet network and bind every TCP probe to it.
    val active = cm.activeNetwork
    val activeCaps = active?.let { cm.getNetworkCapabilities(it) }
    val activeIsLocal = activeCaps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true ||
        activeCaps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true
    val scanNetwork = if (activeIsLocal) {
        active!!
    } else {
        cm.allNetworks.firstOrNull {
            val caps = cm.getNetworkCapabilities(it)
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        } ?: cm.allNetworks.firstOrNull {
            val caps = cm.getNetworkCapabilities(it)
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true
        } ?: throw IllegalStateException("Jaringan Wi-Fi/LAN lokal tidak ditemukan. Hubungkan perangkat ke jaringan lokal.")
    }

    val props = cm.getLinkProperties(scanNetwork)
        ?: throw IllegalStateException("Informasi jaringan lokal tidak tersedia")
    val link = props.linkAddresses.firstOrNull {
        it.address is Inet4Address && !it.address.isLoopbackAddress && !it.address.isLinkLocalAddress
    } ?: throw IllegalStateException("IPv4 lokal tidak ditemukan pada jaringan yang dipilih.")

    val local = link.address as Inet4Address
    val prefix = link.prefixLength
    if (prefix !in 16..30) throw IllegalStateException("Prefix jaringan /$prefix tidak didukung")
    val ipValue = ipv4ToLong(local)
    val mask = (0xffffffffL shl (32 - prefix)) and 0xffffffffL
    val networkAddress = ipValue and mask
    val broadcast = networkAddress or (mask xor 0xffffffffL)
    val totalHosts = (broadcast - networkAddress - 1).coerceAtLeast(0L)
    val maxHosts = 512L

    val first: Long
    val last: Long
    if (totalHosts > maxHosts) {
        val tentativeFirst = (ipValue - maxHosts / 2).coerceAtLeast(networkAddress + 1)
        last = (tentativeFirst + maxHosts - 1).coerceAtMost(broadcast - 1)
        first = (last - maxHosts + 1).coerceAtLeast(networkAddress + 1)
    } else {
        first = networkAddress + 1
        last = broadcast - 1
    }

    val addresses = if (last >= first) (first..last).filter { it != ipValue } else emptyList()
    val gateway = props.routes.firstOrNull { it.isDefaultRoute }?.gateway?.hostAddress
    val found = java.util.Collections.synchronizedList(mutableListOf<LanHost>())
    val completed = java.util.concurrent.atomic.AtomicInteger(0)
    val semaphore = Semaphore(32)
    // Only claim a host is responding when a TCP connection to one of these
    // tested ports actually succeeds. A failed probe does not prove a host is offline.
    val commonPorts = listOf(80, 443, 22, 8080, 8291, 8728, 8729)

    onProgress(0, addresses.size, "INITIALIZING LAN SCAN // " + longToIpv4(networkAddress) + "/" + prefix)

    coroutineScope {
        addresses.map { value ->
            async {
                semaphore.withPermit {
                    val ip = longToIpv4(value)
                    // ICMP/Android reachability catches ordinary clients that expose no TCP service.
                    // TCP probes remain as a fallback for devices that block ping but expose services.
                    var pingResponded = false
                    try {
                        pingResponded = InetAddress.getByName(ip).isReachable(700)
                    } catch (_: Exception) { }

                    val open = mutableListOf<Int>()
                    for (port in commonPorts) {
                        try {
                            scanNetwork.socketFactory.createSocket().use { socket ->
                                socket.connect(InetSocketAddress(ip, port), 350)
                                open.add(port)
                            }
                        } catch (_: Exception) {
                            // Closed, filtered, or unreachable ports are not positive host evidence.
                        }
                    }

                    if (pingResponded || open.isNotEmpty()) {
                        val isGateway = ip == gateway
                        val evidence = when {
                            pingResponded && open.isNotEmpty() -> "Ping/reachability + TCP"
                            pingResponded -> "Ping/reachability"
                            else -> "Respons TCP"
                        }
                        val portText = if (open.isEmpty()) {
                            "Tidak ada port uji umum yang terbuka"
                        } else {
                            "TCP terbuka: " + open.joinToString(", ")
                        }
                        val detectedHost = LanHost(
                            ip = ip,
                            label = if (isGateway) "DEFAULT GATEWAY" else "PERANGKAT MERESPONS",
                            openPorts = portText,
                            detection = evidence,
                            responded = true,
                            isGateway = isGateway
                        )
                        found.add(detectedHost)
                        withContext(Dispatchers.Main) { onHostFound(detectedHost) }
                    }

                    val done = completed.incrementAndGet()
                    onProgress(done, addresses.size, "SCANNING $ip")
                }
            }
        }.awaitAll()
    }

    // The default gateway is known from Android's route table, but it is not
    // marked as responding unless a TCP probe above succeeded.
    if (!gateway.isNullOrBlank() && found.none { it.ip == gateway }) {
        val gatewayHost = LanHost(
            ip = gateway,
            label = "DEFAULT GATEWAY",
            openPorts = "Tidak ada port uji TCP yang merespons",
            detection = "Alamat gateway dari tabel route Android; belum terbukti merespons",
            responded = false,
            isGateway = true
        )
        found.add(gatewayHost)
        withContext(Dispatchers.Main) { onHostFound(gatewayHost) }
    }

    val hosts = found.distinctBy { it.ip }.sortedBy {
        it.ip.split(".").mapNotNull(String::toIntOrNull).fold(0L) { acc, part -> (acc shl 8) or part.toLong() }
    }

    LanScanResult(
        subnet = longToIpv4(networkAddress) + "/" + prefix,
        scanned = addresses.size,
        hosts = hosts,
        note = buildString {
            append("Deteksi menggabungkan Android reachability (ping/ICMP bila diizinkan sistem/perangkat) dan koneksi TCP ke port umum. ")
            append("Perangkat yang memblokir ping dan menutup atau memfilter semua port uji tetap dapat tidak terdeteksi. ")
            append("Gateway dari tabel route ditampilkan terpisah dan tidak dihitung sebagai host yang merespons. ")
            append("Android tidak selalu menyediakan hostname atau MAC address perangkat lain.")
            if (totalHosts > maxHosts) append(" Subnet lebih besar dari 512 host; pemindaian dibatasi ke 512 alamat di sekitar IP HP.")
        }
    )
}

private data class PingSummary(
    val target: String,
    val resolvedIp: String,
    val sent: Int,
    val received: Int,
    val minMs: Long?,
    val avgMs: Long?,
    val maxMs: Long?,
    val jitterMs: Long?,
    val samples: List<Long>,
    val method: String
)

private data class TraceHop(val number: Int, val address: String, val latency: String, val reached: Boolean)

private fun validTarget(value: String): Boolean {
    val v = value.trim()
    return v.isNotEmpty() && v.length <= 253 &&
        v.matches(Regex("(?i)[a-z0-9.-]+")) &&
        !v.startsWith(".") && !v.endsWith(".") && !v.contains("..")
}

private fun runSystemPing(target: String, ttl: Int? = null): String? {
    return try {
        val command = mutableListOf("ping", "-c", "1", "-W", "1")
        if (ttl != null) { command.add("-t"); command.add(ttl.toString()) }
        command.add(target)
        val process = ProcessBuilder(command).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().use { it.readText() }
        if (process.waitFor(3, java.util.concurrent.TimeUnit.SECONDS)) output else {
            process.destroyForcibly()
            output
        }
    } catch (_: Exception) { null }
}

private fun parsePingTime(output: String): Long? {
    val match = Regex("time[=<]([0-9]+(?:\\.[0-9]+)?)\\s*ms", RegexOption.IGNORE_CASE).find(output) ?: return null
    return match.groupValues[1].toDoubleOrNull()?.toLong()
}

private suspend fun runAdvancedPing(targetInput: String, onProgress: (Int, String) -> Unit): PingSummary = withContext(Dispatchers.IO) {
    val target = targetInput.trim()
    if (!validTarget(target)) throw IllegalArgumentException("Masukkan IP atau domain yang valid")
    val resolved = InetAddress.getByName(target).hostAddress ?: target
    val times = mutableListOf<Long>()
    var received = 0
    var method = "ICMP ping (Android system ping)"
    repeat(5) { index ->
        onProgress(index + 1, "PING $target // SEQUENCE ${index + 1}/5")
        val output = runSystemPing(resolved)
        val time = output?.let { parsePingTime(it) }
        if (time != null) {
            times.add(time)
            received++
        } else if (output == null && index == 0) {
            method = "TCP connect fallback :443"
        }
        if (output == null) {
            try {
                Socket().use { socket ->
                    val begin = System.nanoTime()
                    socket.connect(InetSocketAddress(resolved, 443), 1800)
                    val ms = ((System.nanoTime() - begin) / 1_000_000).coerceAtLeast(0L)
                    times.add(ms)
                    received++
                }
            } catch (_: Exception) { }
        }
        if (index < 4) kotlinx.coroutines.delay(450)
    }
    val sorted = times.sorted()
    val jitter = if (times.size >= 2) times.zipWithNext { a, b -> kotlin.math.abs(b - a) }.average().toLong() else null
    PingSummary(target, resolved, 5, received, sorted.firstOrNull(), times.takeIf { it.isNotEmpty() }?.average()?.toLong(),
        sorted.lastOrNull(), jitter, times, method)
}

private suspend fun runTraceRoute(targetInput: String, onProgress: (Int, String) -> Unit): List<TraceHop> = withContext(Dispatchers.IO) {
    val target = targetInput.trim()
    if (!validTarget(target)) throw IllegalArgumentException("Masukkan IP atau domain yang valid")
    val destination = InetAddress.getByName(target).hostAddress ?: target
    val hops = mutableListOf<TraceHop>()
    for (ttl in 1..10) {
        onProgress(ttl, "TRACE ROUTE // HOP $ttl")
        val output = runSystemPing(destination, ttl)
        if (output == null) throw IllegalStateException("Perintah ping Android tidak tersedia untuk traceroute")
        val time = parsePingTime(output)
        val address = Regex("(?:From )?((?:[0-9]{1,3}\\.){3}[0-9]{1,3})").find(output)?.groupValues?.get(1)
            ?: if (time != null) destination else "*"
        val reached = address == destination
        hops.add(TraceHop(ttl, address, time?.let { "$it ms" } ?: if (address == "*") "TIMEOUT" else "<1s / ICMP", reached))
        if (reached) break
    }
    hops
}

private data class SpeedTestResult(val downloadMbps: Double, val uploadMbps: Double, val downloadBytes: Long, val uploadBytes: Long, val durationSeconds: Double)
private data class YoutubeLevelResult(val label: String, val requiredMbps: Double, val measuredMbps: Double, val score: Int)


private fun extractYoutubeVideoId(input: String): String? {
    val value = input.trim()
    if (Regex("^[A-Za-z0-9_-]{11}$").matches(value)) return value
    val patterns = listOf(
        Regex("(?:youtu\\.be/)([A-Za-z0-9_-]{11})"),
        Regex("(?:youtube\\.com|m\\.youtube\\.com)/(?:watch\\?(?:[^#]*&)?v=|embed/|shorts/)([A-Za-z0-9_-]{11})")
    )
    return patterns.firstNotNullOfOrNull { it.find(value)?.groupValues?.getOrNull(1) }
}

private data class YoutubeLiveResult(
    val videoId: String,
    val smoothness: Int,
    val playingSeconds: Int,
    val bufferingSeconds: Double,
    val stalls: Int,
    val reportedQuality: String
)

private fun youtubePlayerHtml(videoId: String): String = """
<!doctype html>
<html>
<head>
<meta name="viewport" content="width=device-width, initial-scale=1, maximum-scale=1">
<style>
html,body,#player{margin:0;padding:0;width:100%;height:100%;background:#000;overflow:hidden}
</style>
</head>
<body>
<div id="player"></div>
<script>
var player=null;
var lastQuality="Belum dilaporkan";
var qualityHistory=[];
var playingMs=0, bufferingMs=0, stallCount=0, stalledMs=0, stalledTotalMs=0;
var previousTime=0, previousWall=Date.now();
function reportMetrics(){
  if(!player) return;
  var now=Date.now();
  var delta=Math.min(1000,Math.max(0,now-previousWall));
  previousWall=now;
  var state=-1, current=0;
  try { state=player.getPlayerState(); current=player.getCurrentTime(); } catch(e) {}
  if(state===1){
    playingMs+=delta;
    if(current<=previousTime+0.02) { stalledMs+=delta; stalledTotalMs+=delta; }
    else { if(stalledMs>=1500) stallCount++; stalledMs=0; }
  } else if(state===3) {
    bufferingMs+=delta;
    stalledMs=0;
  } else {
    stalledMs=0;
  }
  previousTime=current;
  try {
    JRBridge.onMetrics(JSON.stringify({
      state:state, currentTime:current, quality:lastQuality, qualities:qualityHistory.join(", "),
      playingMs:playingMs, bufferingMs:bufferingMs, stalledMs:stalledTotalMs, stalls:stallCount
    }));
  } catch(e) {}
}
function resetMetrics(){
  playingMs=0; bufferingMs=0; stallCount=0; stalledMs=0; stalledTotalMs=0; lastQuality='Belum dilaporkan';
  previousTime=player ? player.getCurrentTime() : 0;
  previousWall=Date.now();
}
function onYouTubeIframeAPIReady(){
  player=new YT.Player('player',{
    width:'100%',height:'100%',videoId:'__VIDEO_ID__',
    playerVars:{autoplay:1,mute:1,playsinline:1,controls:1,rel:0,origin:'https://www.youtube.com'},
    events:{
      onReady:function(){resetMetrics(); player.mute(); player.playVideo();},
      onStateChange:function(){},
      onPlaybackQualityChange:function(event){lastQuality=event.data || 'Belum dilaporkan'; if(lastQuality!=='Belum dilaporkan' && qualityHistory.indexOf(lastQuality)===-1) qualityHistory.push(lastQuality);},
      onError:function(event){
        try { JRBridge.onMetrics(JSON.stringify({state:-2,error:event.data,quality:lastQuality,playingMs:playingMs,bufferingMs:bufferingMs,stalls:stallCount})); } catch(e) {}
      }
    }
  });
}
var tag=document.createElement('script');
tag.src='https://www.youtube.com/iframe_api';
document.head.appendChild(tag);
setInterval(reportMetrics,500);
window.jrResetMetrics=resetMetrics;
</script>
</body>
</html>
""".replace("__VIDEO_ID__", videoId)

private data class YoutubeTestResult(val levels: List<YoutubeLevelResult>, val overallScore: Int, val stability: String)

private suspend fun runYoutubeStreamingTest(onUpdate: (String, Float, Double) -> Unit): YoutubeTestResult = withContext(Dispatchers.IO) {
    val levels = listOf(Triple("360p", 1.5, 1), Triple("720p", 5.0, 2), Triple("1080p", 8.0, 3))
    val results = mutableListOf<YoutubeLevelResult>()
    val buffer = ByteArray(64 * 1024)
    // Use public static test files; the previous Cloudflare endpoint can reject app requests with HTTP 403.
    val testServers = listOf(
        "https://proof.ovh.net/files/10Mb.dat",
        "https://speedtest.tele2.net/10MB.zip"
    )
    levels.forEachIndexed { index, level ->
        onUpdate("UJI STREAMING // ${level.first}", index / 3f, 0.0)
        var received = 0L
        val started = System.nanoTime()
        var lastError: Exception? = null
        for (server in testServers) {
            var connection: HttpURLConnection? = null
            try {
                connection = (URL(server).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 15000
                    readTimeout = 10000
                    useCaches = false
                    setRequestProperty("Cache-Control", "no-cache")
                    setRequestProperty("User-Agent", "JR-Network-Analyzer/1.0 (Android)")
                    setRequestProperty("Accept", "*/*")
                }
                val code = connection.responseCode
                if (code !in 200..299) throw IllegalStateException("HTTP $code dari server uji")
                connection.inputStream.use { input ->
                    while ((System.nanoTime() - started) < 5_000_000_000L && received < 10L * 1024L * 1024L) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        received += count
                        val elapsed = (System.nanoTime() - started).coerceAtLeast(1L) / 1_000_000_000.0
                        onUpdate("UJI STREAMING // ${level.first}", ((index + (elapsed / 5.0).coerceIn(0.0, 1.0)) / 3.0).toFloat(), received * 8.0 / elapsed / 1_000_000.0)
                    }
                }
                if (received > 0L) break
            } catch (e: Exception) {
                lastError = e
            } finally {
                connection?.disconnect()
            }
        }
        if (received == 0L) throw IllegalStateException("Semua server uji gagal untuk ${level.first}: ${lastError?.message ?: "tidak ada data"}")
        val seconds = ((System.nanoTime() - started).coerceAtLeast(1L) / 1_000_000_000.0).coerceAtLeast(.1)
        val measured = received * 8.0 / seconds / 1_000_000.0
        val score = ((measured / level.second) * 100.0).toInt().coerceIn(0, 100)
        results.add(YoutubeLevelResult(level.first, level.second, measured, score))
        onUpdate("SELESAI // ${level.first}", (index + 1) / 3f, measured)
    }
    val values = results.map { it.measuredMbps }
    val average = values.average().coerceAtLeast(.1)
    val variation = if (values.size > 1) (values.maxOrNull()!! - values.minOrNull()!!) / average else 0.0
    val stability = when { variation <= .25 -> "STABIL"; variation <= .60 -> "CUKUP STABIL"; else -> "KECEPATAN BERUBAH-UBAH" }
    YoutubeTestResult(results, results.map { it.score }.average().toInt().coerceIn(0, 100), stability)
}

private suspend fun runSpeedTest(onUpdate: (String, Float, Double) -> Unit): SpeedTestResult = withContext(Dispatchers.IO) {
    val downBytes = 10L * 1024L * 1024L
    val upBytes = 5L * 1024L * 1024L
    val buffer = ByteArray(64 * 1024)
    var downMbps = 0.0
    var upMbps = 0.0
    val allStart = System.nanoTime()
    onUpdate("DOWNLOAD TEST // CLOUDFLARE", 0f, 0.0)
    val down = (URL("https://speed.cloudflare.com/__down?bytes=" + downBytes + "&cache=" + System.nanoTime()).openConnection() as HttpURLConnection)
    var received = 0L
    val downStart = System.nanoTime()
    try {
        down.requestMethod = "GET"
        down.connectTimeout = 15000
        down.readTimeout = 25000
        down.useCaches = false
        down.setRequestProperty("Cache-Control", "no-cache")
        val code = down.responseCode
        if (code !in 200..299) throw IllegalStateException("Download server HTTP " + code)
        down.inputStream.use { input ->
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                received += n
                val sec = (System.nanoTime() - downStart).coerceAtLeast(1L) / 1_000_000_000.0
                downMbps = received * 8.0 / sec / 1_000_000.0
                onUpdate("DOWNLOAD TEST // CLOUDFLARE", (received.toFloat() / downBytes).coerceIn(0f, 1f) * 0.5f, downMbps)
            }
        }
    } finally { down.disconnect() }
    if (received == 0L) throw IllegalStateException("Data download kosong")

    onUpdate("UPLOAD TEST // CLOUDFLARE", 0.5f, 0.0)
    val up = (URL("https://speed.cloudflare.com/__up").openConnection() as HttpURLConnection)
    var sent = 0L
    val uploadBuffer = ByteArray(64 * 1024).also { java.security.SecureRandom().nextBytes(it) }
    val upStart = System.nanoTime()
    try {
        up.requestMethod = "POST"
        up.doOutput = true
        up.connectTimeout = 15000
        up.readTimeout = 25000
        up.useCaches = false
        up.setRequestProperty("Content-Type", "application/octet-stream")
        up.setRequestProperty("Cache-Control", "no-cache")
        up.setFixedLengthStreamingMode(upBytes)
        up.outputStream.use { output ->
            while (sent < upBytes) {
                val n = minOf(uploadBuffer.size.toLong(), upBytes - sent).toInt()
                output.write(uploadBuffer, 0, n)
                sent += n
                val sec = (System.nanoTime() - upStart).coerceAtLeast(1L) / 1_000_000_000.0
                val sendingMbps = sent * 8.0 / sec / 1_000_000.0
                onUpdate("UPLOAD TEST // SENDING DATA", 0.5f + sent.toFloat() / upBytes * 0.45f, sendingMbps)
            }
            output.flush()
        }
        val code = up.responseCode
        if (code !in 200..299) throw IllegalStateException("Upload server HTTP " + code)
        up.inputStream.use { input -> while (input.read(buffer) != -1) { } }
        val uploadElapsed = (System.nanoTime() - upStart).coerceAtLeast(1L) / 1_000_000_000.0
        upMbps = sent * 8.0 / uploadElapsed / 1_000_000.0
        onUpdate("UPLOAD COMPLETE // SERVER ACKNOWLEDGED", 1f, upMbps)
    } finally { up.disconnect() }
    SpeedTestResult(downMbps, upMbps, received, sent, (System.nanoTime() - allStart) / 1_000_000_000.0)
}

private data class QSample(val sec: Int, val ms: Long?, val mode: String)
private data class QReport(val sent: Int, val received: Int, val avg: Long?, val min: Long?, val max: Long?, val jitter: Long?, val mode: String)
private suspend fun monitorQuality(duration: Int, tick: (Int,QSample)->Unit): QReport = withContext(Dispatchers.IO) {
 val values=mutableListOf<QSample>()
 repeat(duration) { i ->
  val output=runSystemPing("1.1.1.1")
  var ms=output?.let { parsePingTime(it) }; var mode="ICMP"
  if(output==null) { mode="TCP/443"; try { Socket().use { so -> val t=System.nanoTime(); so.connect(InetSocketAddress("1.1.1.1",443),1200); ms=((System.nanoTime()-t)/1_000_000).coerceAtLeast(0) } } catch(_:Exception){ ms=null } }
  val v=QSample(i+1,ms,mode); values.add(v); tick(i+1,v)
  if(i<duration-1) delay(1000)
 }
 val ok=values.mapNotNull{it.ms}; val jit=if(ok.size>1) ok.zipWithNext{a,b->kotlin.math.abs(a-b)}.average().toLong() else null
 QReport(values.size,ok.size,ok.average().takeIf{ok.isNotEmpty()}?.toLong(),ok.minOrNull(),ok.maxOrNull(),jit,values.map{it.mode}.distinct().joinToString(" + "))
}

@Composable
private fun AnalyzerScreen() {
    val context = androidx.compose.ui.platform.LocalContext.current
    var wifiSsid by remember { mutableStateOf(readWifiSsid(context)) }
    var testSsid by remember { mutableStateOf("SSID tidak tersedia") }
    val ssidPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        wifiSsid = if (granted) readWifiSsid(context) else "SSID tidak tersedia"
    }
    LaunchedEffect(Unit) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            ssidPermissionLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
        } else wifiSsid = readWifiSsid(context)
    }
    var scanning by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var stage by remember { mutableStateOf("SYSTEM READY // MENUNGGU PERINTAH") }
    var report by remember { mutableStateOf<NetworkSnapshot?>(null) }
    var speedTesting by remember { mutableStateOf(false) }
    var speedProgress by remember { mutableFloatStateOf(0f) }
    var speedStage by remember { mutableStateOf("READY // SIAP UJI KECEPATAN") }
    var liveSpeed by remember { mutableStateOf(0.0) }
    var speedResult by remember { mutableStateOf<SpeedTestResult?>(null) }
    var youtubeTesting by remember { mutableStateOf(false) }
    var youtubeProgress by remember { mutableFloatStateOf(0f) }
    var youtubeStage by remember { mutableStateOf("READY // STREAMING TEST IDLE") }
    var youtubeLiveMbps by remember { mutableStateOf(0.0) }
    var youtubeResult by remember { mutableStateOf<YoutubeTestResult?>(null) }
    var tab by remember { mutableIntStateOf(0) }
    var lanScanning by remember { mutableStateOf(false) }
    var lanProgress by remember { mutableFloatStateOf(0f) }
    var lanStage by remember { mutableStateOf("READY // MENUNGGU PEMINDAIAN") }
    var lanResult by remember { mutableStateOf<LanScanResult?>(null) }
    var radarLanHosts by remember { mutableStateOf<List<LanHost>>(emptyList()) }
    var pingTarget by remember { mutableStateOf("1.1.1.1") }
    var pingRunning by remember { mutableStateOf(false) }
    var pingStage by remember { mutableStateOf("READY // MENUNGGU PING") }
    var pingSummary by remember { mutableStateOf<PingSummary?>(null) }
    var traceRunning by remember { mutableStateOf(false) }
    var traceStage by remember { mutableStateOf("READY // MENUNGGU TRACEROUTE") }
    var traceHops by remember { mutableStateOf<List<TraceHop>>(emptyList()) }
    var qDuration by remember { mutableIntStateOf(30) }
    var qActive by remember { mutableStateOf(false) }
    var qProgress by remember { mutableFloatStateOf(0f) }
    var qStatus by remember { mutableStateOf("READY // MONITOR IDLE") }
    var qSamples by remember { mutableStateOf<List<QSample>>(emptyList()) }
    var qReport by remember { mutableStateOf<QReport?>(null) }
    var fullTestRunning by remember { mutableStateOf(false) }
    var fullTestProgress by remember { mutableFloatStateOf(0f) }
    var fullTestStage by remember { mutableStateOf("READY // ONE-TAP TEST") }
    var fullTestError by remember { mutableStateOf<String?>(null) }
    var fullTestLog by remember { mutableStateOf(listOf<String>()) }
    var fullTestDone by remember { mutableStateOf(false) }
    var fullTestLastActivity by remember { mutableLongStateOf(0L) }

    LaunchedEffect(scanning) {
        if (scanning) {
            report = null
            progress = 0f
            val stages = listOf("INITIALIZING NETWORK", "SCANNING LOCAL GATEWAY", "TESTING INTERNET PATH", "ANALYZING DNS RESPONSE")
            try {
                val result = runNetworkDiagnostics(context) { current ->
                    stage = current
                }
                report = result
                progress = 1f
                stage = "SCAN COMPLETE // LIVE NETWORK DATA"
            } catch (e: Exception) {
                stage = "SCAN ERROR // ${e.javaClass.simpleName}"
            }
            scanning = false
        }
    }


    LaunchedEffect(speedTesting) {
        if (speedTesting) {
            speedResult = null
            speedProgress = 0f
            liveSpeed = 0.0
            try {
                speedResult = runSpeedTest { currentStage, currentProgress, currentSpeed ->
                    speedStage = currentStage
                    speedProgress = currentProgress
                    liveSpeed = currentSpeed
                }
                speedProgress = 1f
                speedStage = "TEST COMPLETE // HASIL AKTUAL"
            } catch (e: Exception) {
                speedStage = "TEST FAILED // " + (e.message ?: e.javaClass.simpleName)
            }
            speedTesting = false
        }
    }

    LaunchedEffect(youtubeTesting) {
        if (youtubeTesting) {
            youtubeResult = null
            youtubeProgress = 0f
            youtubeLiveMbps = 0.0
            try {
                youtubeResult = runYoutubeStreamingTest { current, p, mbps ->
                    youtubeStage = current
                    youtubeProgress = p
                    youtubeLiveMbps = mbps
                }
                youtubeResult?.let { saveYoutubeHistory(context, it, testSsid) }
                youtubeProgress = 1f
                youtubeStage = "TEST COMPLETE // ESTIMASI SIAP STREAMING"
            } catch (e: Exception) {
                youtubeStage = "TEST FAILED // " + (e.message ?: e.javaClass.simpleName)
            }
            youtubeTesting = false
        }
    }


    LaunchedEffect(lanScanning) {
        if (lanScanning) {
            lanResult = null
            radarLanHosts = emptyList()
            lanProgress = 0f
            try {
                lanResult = runLanScan(context, { done, total, current ->
                    lanProgress = if (total > 0) done.toFloat() / total else 0f
                    lanStage = current
                }, { host -> radarLanHosts = (radarLanHosts.filterNot { it.ip == host.ip } + host) })
                lanProgress = 1f
                lanStage = "SCAN COMPLETE // " + (lanResult?.hosts?.size ?: 0) + " HOST DITEMUKAN"
            } catch (e: Exception) {
                lanStage = "SCAN FAILED // " + (e.message ?: e.javaClass.simpleName)
            }
            lanScanning = false
        }
    }


    LaunchedEffect(pingRunning) {
        if (pingRunning) {
            pingSummary = null
            try {
                pingSummary = runAdvancedPing(pingTarget) { _, stageText -> pingStage = stageText }
                pingStage = "PING COMPLETE // ${pingSummary?.received ?: 0}/5 RESPONSES"
            } catch (e: Exception) {
                pingStage = "PING FAILED // " + (e.message ?: e.javaClass.simpleName)
            }
            pingRunning = false
        }
    }

    LaunchedEffect(traceRunning) {
        if (traceRunning) {
            traceHops = emptyList()
            try {
                traceHops = runTraceRoute(pingTarget) { _, stageText -> traceStage = stageText }
                traceStage = "TRACE COMPLETE // ${traceHops.size} HOPS"
            } catch (e: Exception) {
                traceStage = "TRACE FAILED // " + (e.message ?: e.javaClass.simpleName)
            }
            traceRunning = false
        }
    }

    LaunchedEffect(fullTestRunning) {
        if (fullTestRunning) {
            fullTestProgress = 0f
            fullTestLastActivity = SystemClock.elapsedRealtime()
            fullTestError = null
            fullTestLog = emptyList()
            fullTestDone = false
            speedResult = null; lanResult = null; radarLanHosts = emptyList(); pingSummary = null; traceHops = emptyList(); qReport = null; qSamples = emptyList(); youtubeResult = null
            val failures = mutableListOf<String>()
            suspend fun runStep(label: String, fraction: Float, action: suspend () -> Unit) {
                fullTestStage = label
                fullTestLastActivity = SystemClock.elapsedRealtime()
                fullTestProgress = (fraction - 1f / 8f).coerceAtLeast(0f)
                fullTestLog = (fullTestLog + "> " + label).takeLast(8)
                try {
                    action()
                    fullTestLog = (fullTestLog + "[OK] " + label).takeLast(8)
                } catch (e: Exception) {
                    val reason = e.message ?: e.javaClass.simpleName
                    failures.add(label + ": " + reason)
                    fullTestLog = (fullTestLog + "[FAIL] " + label + " // " + reason).takeLast(8)
                }
                fullTestProgress = fraction
            }
            runStep("01/08 // NETWORK & DNS", 1f/8f) {
                report = runNetworkDiagnostics(context) {
                    fullTestStage = "01/08 // " + it
                    fullTestLastActivity = SystemClock.elapsedRealtime()
                    val stageProgress = when {
                        it.contains("GATEWAY") -> 0.04f
                        it.contains("INTERNET") -> 0.09f
                        it.contains("DNS") -> 0.14f
                        else -> 0.02f
                    }
                    fullTestProgress = stageProgress / 8f
                }
            }
            runStep("02/08 // PING & LATENCY", 2f/8f) {
                pingSummary = runAdvancedPing(pingTarget) { n, current ->
                    fullTestStage = "02/08 // " + current
                    fullTestLastActivity = SystemClock.elapsedRealtime()
                    fullTestProgress = (1f + n.coerceIn(0, 5) / 5f) / 8f
                }
            }
            runStep("03/08 // TRACEROUTE", 3f/8f) {
                traceHops = runTraceRoute(pingTarget) { n, current ->
                    fullTestStage = "03/08 // " + current
                    fullTestLastActivity = SystemClock.elapsedRealtime()
                    fullTestProgress = (2f + n.coerceIn(0, 10) / 10f) / 8f
                }
            }
            runStep("04/08 // DOWNLOAD & UPLOAD", 4f/8f) {
                speedResult = runSpeedTest { current, p, mbps ->
                    fullTestStage = "04/08 // " + current
                    fullTestLastActivity = SystemClock.elapsedRealtime()
                    fullTestProgress = (3f + p.coerceIn(0f, 1f)) / 8f
                    speedProgress = 0.5f + p * 0.5f
                    liveSpeed = mbps
                }
                speedProgress = 1f
            }
            runStep("05/08 // LAN DEVICE SCAN", 5f/8f) {
                lanResult = runLanScan(context, { done, total, current ->
                    fullTestStage = "05/08 // " + current
                    fullTestLastActivity = SystemClock.elapsedRealtime()
                    val scanProgress = if (total > 0) done.toFloat() / total else 0f
                    fullTestProgress = (4f + scanProgress.coerceIn(0f, 1f)) / 8f
                    lanProgress = scanProgress
                }, { host -> radarLanHosts = (radarLanHosts.filterNot { it.ip == host.ip } + host) })
                lanProgress = 1f
            }
            runStep("06/08 // NETWORK QUALITY 30 SEC", 6f/8f) {
                qReport = monitorQuality(30) { n, sample ->
                    qSamples = qSamples + sample
                    qProgress = n / 30f
                    qStatus = "MONITORING // " + n + "/30"
                    fullTestLastActivity = SystemClock.elapsedRealtime()
                    fullTestProgress = (5f + n.coerceIn(0, 30) / 30f) / 8f
                }
                qStatus = "COMPLETE // " + (qReport?.received ?: 0) + "/30 REPLY"
                qProgress = 1f
            }
            runStep("07/08 // ESTIMASI BANDWIDTH STREAMING", 7f/8f) {
                youtubeResult = runYoutubeStreamingTest { current, p, mbps ->
                    fullTestStage = "07/08 // " + current
                    fullTestLastActivity = SystemClock.elapsedRealtime()
                    youtubeStage = current
                    youtubeProgress = p
                    youtubeLiveMbps = mbps
                    fullTestProgress = (6f + p.coerceIn(0f, 1f)) / 8f
                }
                youtubeResult?.let { saveYoutubeHistory(context, it, testSsid) }
                youtubeProgress = 1f
                youtubeStage = "TEST COMPLETE // ESTIMASI SIAP STREAMING"
            }
            fullTestStage = "08/08 // FINAL ANALYSIS & REPORT"
            fullTestProgress = 0.98f
            fullTestLastActivity = SystemClock.elapsedRealtime()
            fullTestError = failures.takeIf { it.isNotEmpty() }?.joinToString("\n")
            fullTestDone = true
            fullTestStage = if (failures.isEmpty()) "SCAN COMPLETE // REPORT GENERATED" else "SCAN COMPLETE // SOME TESTS NEED ATTENTION"
            fullTestLog = (fullTestLog + if (failures.isEmpty()) "[SYSTEM] ALL MODULES COMPLETE" else "[SYSTEM] " + failures.size + " MODULE(S) NEED REVIEW").takeLast(8)
            fullTestProgress = 1f
            // Save a compact, timestamped summary locally for the History tab.
            saveTestHistory(context, report, pingSummary, speedResult, lanResult, qReport, youtubeResult, fullTestError, testSsid)
            fullTestRunning = false
        }
    }

    LaunchedEffect(qActive) {
      if(qActive) { qSamples=emptyList(); qReport=null; qProgress=0f
        try { qReport=monitorQuality(qDuration) { n,v -> qSamples=qSamples+v; qProgress=n.toFloat()/qDuration; qStatus="MONITORING // $n/$qDuration" }
          qStatus="COMPLETE // ${qReport?.received}/${qReport?.sent} REPLY"
        } catch(e:Exception) { qStatus="ERROR // ${e.message ?: e.javaClass.simpleName}" }
        qActive=false
      }
    }

    MaterialTheme(colorScheme = darkColorScheme(background = night, surface = card, primary = cyan, secondary = green)) {
        Scaffold(containerColor = night, bottomBar = {
            NavigationBar(containerColor = Color(0xFF08111E)) {
                val names = listOf("Home", "Ping", "Speed", "Tools", "YouTube", "History")
                val icons = listOf(Icons.Default.Dashboard, Icons.Default.NetworkPing, Icons.Default.Speed, Icons.Default.Build, Icons.Default.PlayArrow, Icons.Default.History)
                names.forEachIndexed { i, label ->
                    NavigationBarItem(tab == i, { tab = i }, icon = { Icon(icons[i], null) }, label = { Text(label, fontSize = 10.sp) }, colors = NavigationBarItemDefaults.colors(selectedIconColor = cyan, selectedTextColor = cyan, indicatorColor = Color(0xFF142B40), unselectedIconColor = muted, unselectedTextColor = muted))
                }
            }
        }) { inset ->
            Column(Modifier.fillMaxSize().background(night).padding(inset)) {
                Column(Modifier.weight(1f).fillMaxWidth()) {
                    androidx.compose.foundation.lazy.LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        item { Header() }
                        when (tab) {
                            0 -> {
                                item { CyberScanPanel(fullTestRunning, fullTestProgress, fullTestStage, fullTestLog, fullTestError, fullTestLastActivity, radarLanHosts) { if (!fullTestRunning) { testSsid = readWifiSsid(context); wifiSsid = testSsid; fullTestRunning = true } } }
                                if (fullTestDone) item { FullTestReportPanel(report, pingSummary, speedResult, lanResult, qReport, youtubeResult, traceHops, fullTestError) }
                                item { NetworkCard(report, wifiSsid) }
                                item { DiagnosisPanel(report, speedResult) }
                                item { Section("QUICK TOOLS", "Pilih modul untuk membuka pengujian") }
                                item { Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { ToolTile("PING", "Latency & loss", Icons.Default.NetworkPing, Modifier.weight(1f)) { tab = 1 }; ToolTile("SPEED", "Download / upload", Icons.Default.Speed, Modifier.weight(1f)) { tab = 2 } }
                                }
                                item { Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { ToolTile("DNS", "DNS & koneksi", Icons.Default.Dns, Modifier.weight(1f)) { tab = 3 }; ToolTile("LAN", "Device scan", Icons.Default.Devices, Modifier.weight(1f)) { tab = 3 } } }
                            }
                            1 -> {
                                item { Section("PING & ROUTE", "Latency, packet loss dan jalur koneksi") }
                                item { AdvancedPingPanel(pingTarget, { pingTarget = it }, pingRunning, pingStage, pingSummary, { if (!pingRunning) pingRunning = true }, traceRunning, traceStage, traceHops, { if (!traceRunning) traceRunning = true }) }
                            }
                            2 -> {
                                item { Section("SPEED TEST", "Throughput download dan upload") }
                                item { SpeedTestPanel(speedTesting, speedProgress, speedStage, liveSpeed, speedResult) { if (!speedTesting) speedTesting = true } }
                            }
                            3 -> {
                                item { Section("NETWORK TOOLS", "Diagnostik lokal, DNS, LAN, dan kualitas") }
                                item { ScanPanel(scanning, progress, stage) { if (!scanning) scanning = true } }
                                report?.let { live -> item { ResultsPreview(live) } }
                                item { LanScannerPanel(lanScanning, lanProgress, lanStage, lanResult) { if (!lanScanning) lanScanning = true } }
                                item { QualityMonitorPanel(qDuration,{qDuration=it},qActive,qProgress,qStatus,qSamples,qReport){if(!qActive)qActive=true} }
                                item { Text("DNS saat ini diperiksa otomatis dalam Network Diagnostics (resolver sistem). Tes DNS khusus dengan pemilihan server akan menjadi modul lanjutan.", color = muted, fontSize = 10.sp) }
                            }
                            4 -> {
                                item { Section("JR YOUTUBE STREAMING TEST", "Pemutaran langsung + estimasi kapasitas jaringan") }
                                item { YoutubeLivePlaybackPanel() }
                                item { YoutubeStreamingPanel(youtubeTesting, youtubeProgress, youtubeStage, youtubeLiveMbps, youtubeResult) { if (!youtubeTesting) { testSsid = readWifiSsid(context); youtubeTesting = true } } }
                            }
                            5 -> {
                                item { HistoryPanel(loadTestHistory(context)) }
                            }
                        }
                        item { Text("JR NETWORK ANALYZER  •  VERSION 1.0.0", color = muted, fontSize = 9.sp, letterSpacing = 1.3.sp, modifier = Modifier.fillMaxWidth().padding(8.dp), textAlign = TextAlign.Center) }
                    }
                }
            }
        }
    }
}


@Composable
private fun CyberScanPanel(active: Boolean, progress: Float, stage: String, logs: List<String>, error: String?, lastActivityAt: Long, lanHosts: List<LanHost>, start: () -> Unit) {
    val transition = rememberInfiniteTransition(label = "cyber-pulse")
    var selectedRadarHost by remember { mutableStateOf<LanHost?>(null) }
    var radarAngle by remember { mutableFloatStateOf(0f) }
    val latestActivityAt by rememberUpdatedState(lastActivityAt)
    LaunchedEffect(active) {
        var previousFrame = 0L
        while (true) {
            val frameTime = withFrameNanos { it }
            if (previousFrame != 0L) {
                val idleFor = if (latestActivityAt > 0L) (SystemClock.elapsedRealtime() - latestActivityAt).coerceAtLeast(0L) else 2500L
                val periodMs = if (active) (850f + idleFor * 2f).coerceIn(850f, 6500f) else 6500f
                val deltaMs = (frameTime - previousFrame).coerceAtLeast(0L) / 1_000_000f
                radarAngle = (radarAngle + deltaMs * 360f / periodMs) % 360f
            }
            previousFrame = frameTime
        }
    }
    val pulse by transition.animateFloat(initialValue = 0.35f, targetValue = 1f, animationSpec = infiniteRepeatable(tween(850, easing = LinearEasing), RepeatMode.Reverse), label = "pulse")
    val ripplePhase by transition.animateFloat(initialValue = 0f, targetValue = 1f, animationSpec = infiniteRepeatable(tween(1500, easing = LinearEasing)), label = "device-ripple")
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Color(0xFF030A08)).border(1.dp, green.copy(alpha = .55f), RoundedCornerShape(20.dp)).padding(15.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Radar, null, tint = green)
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text("JR NETWORK ANALYZER", color = green, fontSize = 12.sp, fontWeight = FontWeight.Black, letterSpacing = 1.1.sp)
                Text("AUTOMATED NETWORK DIAGNOSTICS", color = Color(0xFF68A98A), fontSize = 8.sp)
            }
            Text(if (active) "● LIVE" else "● READY", color = if (active) green.copy(alpha = pulse) else muted, fontSize = 9.sp, fontWeight = FontWeight.Bold)
        }
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Box(Modifier.size(218.dp).clip(CircleShape).background(Color(0xFF061A20)).border(1.dp, green.copy(alpha = .65f), CircleShape), contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxSize().padding(5.dp).pointerInput(lanHosts) {
                    detectTapGestures { tap ->
                        val cX = size.width / 2f; val cY = size.height / 2f; val radius = minOf(size.width, size.height) / 2f
                        val hit = lanHosts.map { host ->
                            val octets = host.ip.split(".").mapNotNull { it.toIntOrNull() }
                            val seed = octets.fold(0) { acc, part -> (acc * 31 + part) and 0x7fffffff }
                            val angle = ((seed % 360) * kotlin.math.PI / 180.0).toFloat()
                            val distance = radius * (0.24f + ((seed / 360) % 58) / 100f)
                            val px = cX + kotlin.math.cos(angle) * distance; val py = cY + kotlin.math.sin(angle) * distance
                            host to kotlin.math.hypot(tap.x-px, tap.y-py)
                        }.minByOrNull { it.second }
                        if (hit != null && hit.second < 28.dp.toPx()) selectedRadarHost = hit.first
                    }
                }) {
                    val c = center
                    val r = size.minDimension / 2f
                    drawCircle(Color(0xFF0A302A), radius = r)
                    for (scale in listOf(.25f, .5f, .75f, 1f)) {
                        drawCircle(color = green.copy(alpha = if (scale == 1f) .65f else .23f), radius = r * scale, style = Stroke(width = 1.dp.toPx()))
                    }
                    drawLine(green.copy(alpha = .24f), androidx.compose.ui.geometry.Offset(c.x-r,c.y), androidx.compose.ui.geometry.Offset(c.x+r,c.y), 1.dp.toPx())
                    drawLine(green.copy(alpha = .24f), androidx.compose.ui.geometry.Offset(c.x,c.y-r), androidx.compose.ui.geometry.Offset(c.x,c.y+r), 1.dp.toPx())
                    rotate(radarAngle, c) {
                        drawArc(
                            brush = Brush.sweepGradient(listOf(Color.Transparent, green.copy(alpha = .04f), green.copy(alpha = .42f), Color.Transparent)),
                            startAngle = 0f, sweepAngle = 72f, useCenter = true,
                            topLeft = androidx.compose.ui.geometry.Offset(c.x-r,c.y-r),
                            size = androidx.compose.ui.geometry.Size(r*2,r*2)
                        )
                        drawLine(green.copy(alpha = .95f), c, androidx.compose.ui.geometry.Offset(c.x, c.y-r), 2.dp.toPx())
                    }
                    // Every radar marker maps to a real LAN host reported by the scanner.
                    // IP-derived placement keeps each device in a stable, repeatable position.
                    lanHosts.forEachIndexed { index, host ->
                        val octets = host.ip.split(".").mapNotNull { it.toIntOrNull() }
                        val seed = octets.fold(0) { acc, part -> (acc * 31 + part) and 0x7fffffff }
                        val angle = ((seed % 360) * kotlin.math.PI / 180.0).toFloat()
                        val distance = r * (0.24f + ((seed / 360) % 58) / 100f)
                        val point = androidx.compose.ui.geometry.Offset(
                            c.x + kotlin.math.cos(angle).toFloat() * distance,
                            c.y + kotlin.math.sin(angle).toFloat() * distance
                        )
                        val tint = if (host.isGateway) amber else green
                        val phase = (ripplePhase + index * 0.23f) % 1f
                        val rippleRadius = (4f + phase * 13f).dp.toPx()
                        drawCircle(tint.copy(alpha = (1f - phase) * 0.48f), radius = rippleRadius, center = point, style = Stroke(width = 1.2.dp.toPx()))
                        drawCircle(tint.copy(alpha = 0.13f), radius = 10.dp.toPx(), center = point)
                        drawCircle(tint.copy(alpha = 0.95f), radius = 3.4.dp.toPx(), center = point)
                        drawCircle(tint.copy(alpha = 0.8f), radius = 5.5.dp.toPx(), center = point, style = Stroke(width = 1.dp.toPx()))
                    }
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Text("JR", color = Color(0xFFB8FFE0), fontSize = 42.sp, fontWeight = FontWeight.Black, letterSpacing = 2.sp)
                    Text("NETWORK", color = green, fontSize = 9.sp, fontWeight = FontWeight.Black, letterSpacing = 2.5.sp)
                    if (active) {
                        Text("${(progress.coerceIn(0f, 1f) * 100f).toInt()}%", color = cyan, fontSize = 25.sp, fontWeight = FontWeight.Black, letterSpacing = 1.sp)
                        Text("SCAN PROGRESS", color = Color(0xFF9BDCC3), fontSize = 7.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
                        Text("RADAR ACTIVE", color = Color(0xFF79BCA0), fontSize = 7.sp, letterSpacing = 1.sp)
                    } else {
                        Text("RADAR STANDBY", color = Color(0xFF79BCA0), fontSize = 8.sp, letterSpacing = 1.2.sp)
                    }
                }
            }
        }
        selectedRadarHost?.let { host ->
            AlertDialog(onDismissRequest = { selectedRadarHost = null },
                containerColor = card,
                title = { Text(if (host.isGateway) "GATEWAY DETAILS" else "DEVICE DETAILS", color = if (host.isGateway) amber else green, fontWeight = FontWeight.Bold) },
                text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("IP ADDRESS  ${host.ip}", color = Color.White, fontWeight = FontWeight.Bold)
                    Text("LABEL  ${host.label}", color = cyan)
                    Text("STATUS  ${if (host.responded) "RESPONDING" else "ADDRESS KNOWN / NO RESPONSE"}", color = if (host.responded) green else amber)
                    Text("DETECTION  ${host.detection}", color = muted)
                    Text("PORTS  ${host.openPorts}", color = muted)
                } },
                confirmButton = { TextButton(onClick = { selectedRadarHost = null }) { Text("TUTUP", color = cyan) } })
        }
        Text("JR RADAR // " + if (active) "LIVE SWEEP • SYNCED TO SCAN ACTIVITY" else "STANDBY // READY TO ANALYZE", modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center, color = Color(0xFF68A98A), fontSize = 8.sp, letterSpacing = 1.0.sp)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            Text("● ", color = amber, fontSize = 9.sp)
            Text("GATEWAY", color = muted, fontSize = 8.sp)
            Spacer(Modifier.width(12.dp))
            Text("● ", color = green, fontSize = 9.sp)
            Text("PERANGKAT LAN", color = muted, fontSize = 8.sp)
            Spacer(Modifier.width(12.dp))
            Text("${lanHosts.count { it.responded }} TERDETEKSI", color = green, fontSize = 8.sp, fontWeight = FontWeight.Bold)
        }
        Box(Modifier.fillMaxWidth().height(5.dp).clip(CircleShape).background(Color(0xFF153326))) {
            Box(Modifier.fillMaxWidth(progress.coerceIn(0f,1f)).fillMaxHeight().background(green))
        }
        Text(if (active) "SCANNING " + (progress*100).toInt() + "%  //  " + stage else stage, color = green, fontSize = 10.sp, fontWeight = FontWeight.Bold)
        if (!active) {
            if (error != null) Text("PERLU DIPERIKSA:\n" + error, color = amber, fontSize = 9.sp)
            Button(start, modifier = Modifier.fillMaxWidth().height(50.dp), colors = ButtonDefaults.buttonColors(containerColor = green, contentColor = Color(0xFF031009))) {
                Icon(Icons.Default.PlayArrow, null); Spacer(Modifier.width(8.dp)); Text(if (logs.isEmpty()) "MULAI ANALISIS" else "ANALISIS ULANG", fontWeight = FontWeight.Black, letterSpacing = .7.sp)
            }
        } else {
            Text("MODULE EXECUTION IN PROGRESS // PLEASE WAIT", color = Color(0xFF68A98A), fontSize = 8.sp)
        }
        Text("6 modul: koneksi/DNS • ping • traceroute • speed test • LAN scan • monitor 30 detik. Pemakaian data speed test sekitar 15 MB.", color = muted, fontSize = 9.sp)
    }
}

@Composable
private fun FullTestReportPanel(report: NetworkSnapshot?, ping: PingSummary?, speed: SpeedTestResult?, lan: LanScanResult?, quality: QReport?, youtube: YoutubeTestResult?, hops: List<TraceHop>, errors: String?) {
    val good = green
    val warning = amber
    fun pingGrade(ms: Long?): String = when { ms == null -> "BELUM TERUKUR"; ms < 20 -> "SANGAT BAIK"; ms < 50 -> "BAIK"; ms < 100 -> "CUKUP"; else -> "TINGGI" }
    val internetOk = report?.internetAvailable == true && report.dnsMs != null
    val qLoss = quality?.let { (it.sent - it.received) * 100 / it.sent.coerceAtLeast(1) }
    val gameOk = quality != null && (quality.avg ?: 999) < 50 && (quality.jitter ?: 999) < 15 && (qLoss ?: 100) == 0
    val gameWarn = quality != null && (quality.avg ?: 999) < 100 && (quality.jitter ?: 999) < 30 && (qLoss ?: 100) <= 2
    val routeOk = hops.any { it.address != "*" }
    val score = listOf(internetOk, gameOk, speed != null, lan != null, routeOk).count { it } * 20
    val overall = if (score >= 80 && errors == null) "JARINGAN DALAM KONDISI BAIK" else if (score >= 40) "JARINGAN PERLU DIPANTAU" else "BANYAK TES PERLU DIPERIKSA"
    @Composable fun ResultRow(title: String, detail: String, status: String, positive: Boolean) {
        Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(if (positive) Icons.Default.CheckCircle else Icons.Default.Warning, null, tint = if (positive) good else warning, modifier = Modifier.size(19.dp))
            Spacer(Modifier.width(9.dp))
            Column(Modifier.weight(1f)) { Text(title, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold); Text(detail, color = muted, fontSize = 9.sp) }
            Text(status, color = if (positive) good else warning, fontSize = 8.sp, fontWeight = FontWeight.Black)
        }
    }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(card).border(1.dp, cyan.copy(alpha=.35f), RoundedCornerShape(20.dp)).padding(15.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Assessment, null, tint = cyan)
            Spacer(Modifier.width(8.dp))
            Text("FINAL NETWORK REPORT", color = cyan, fontSize = 12.sp, fontWeight = FontWeight.Black, letterSpacing = 1.sp)
        }
        Row(verticalAlignment = Alignment.Bottom) {
            Text(score.toString(), color = if (score >= 80) good else warning, fontSize = 34.sp, fontWeight = FontWeight.Black)
            Text(" / 100  HEALTH SCORE", color = muted, fontSize = 9.sp, modifier = Modifier.padding(bottom = 6.dp, start = 5.dp))
        }
        Text(overall, color = if (score >= 80) good else warning, fontSize = 12.sp, fontWeight = FontWeight.Black)
        Divider(color = Color(0xFF20364D))
        ResultRow("Jalur jaringan", if (hops.isEmpty()) "Traceroute belum berhasil memperoleh hop" else hops.size.toString() + " hop terpantau; bukan pemeriksaan keamanan siber", if (routeOk) "TERPANTAU" else "PERIKSA", routeOk)
        ResultRow("Internet & DNS", if (report == null) "Hasil koneksi belum tersedia" else if (report.internetAvailable) "TCP internet aktif • DNS " + (report.dnsMs?.toString() ?: "--") + " ms" else "Koneksi internet atau DNS bermasalah", if (internetOk) "LANCAR" else "GANGGUAN", internetOk)
        ResultRow("Gaming & real-time", if (quality == null) "Monitor kualitas belum selesai" else "Ping rata-rata " + (quality.avg?.toString() ?: "--") + " ms • jitter " + (quality.jitter?.toString() ?: "--") + " ms • loss " + (qLoss ?: 100) + "%", when { gameOk -> "SANGAT BAIK"; gameWarn -> "CUKUP"; else -> "PERIKSA" }, gameOk)
        ResultRow("Kecepatan internet", if (speed == null) "Speed test belum berhasil" else "Download " + String.format(java.util.Locale.US, "%.2f", speed.downloadMbps) + " Mbps • Upload " + String.format(java.util.Locale.US, "%.2f", speed.uploadMbps) + " Mbps", if (speed != null) "TERUKUR" else "GAGAL", speed != null)
        ResultRow("Perangkat LAN", if (lan == null) "Pemindaian LAN belum berhasil" else lan.respondingCount.toString() + " host membuka port uji TCP di " + lan.subnet + "; gateway route ditampilkan terpisah", if (lan != null) "SCAN SELESAI" else "PERIKSA", lan != null)
        ResultRow("Estimasi kapasitas streaming", if (youtube == null) "Estimasi bandwidth belum berhasil; tes YouTube langsung tersedia di tab YouTube" else "Perkiraan kapasitas: 360p " + youtube.levels.getOrNull(0)?.score + "% • 720p " + youtube.levels.getOrNull(1)?.score + "% • 1080p " + youtube.levels.getOrNull(2)?.score + "% • " + youtube.stability, if (youtube != null) "ESTIMASI" else "TIDAK TERSEDIA", youtube != null)
        if (ping != null) Text("Ping target " + ping.target + ": " + pingGrade(ping.avgMs) + " (" + (ping.avgMs?.toString() ?: "--") + " ms), loss " + ((ping.sent-ping.received)*100/ping.sent.coerceAtLeast(1)) + "%.", color = muted, fontSize = 9.sp)
        if (errors != null) Text("CATATAN PEMERIKSAAN:\n" + errors, color = warning, fontSize = 9.sp)
        Text("Catatan: status gaming memakai tes 30 detik ke 1.1.1.1, bukan server game tertentu. Kecepatan dinilai sebagai hasil ukur, bukan dibandingkan paket ISP karena batas paket belum diatur. 'Jalur terpantau' bukan jaminan keamanan jaringan.", color = muted, fontSize = 9.sp)
    }
}

@Composable
private fun SpeedTestPanel(active: Boolean, progress: Float, stage: String, liveMbps: Double, result: SpeedTestResult?, start: () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(card).border(1.dp, green.copy(alpha = .3f), RoundedCornerShape(18.dp)).padding(15.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("INTERNET SPEED TEST", color = green, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                Text("Cloudflare Edge // Download & Upload", color = muted, fontSize = 10.sp)
            }
            Icon(Icons.Default.Speed, null, tint = green, modifier = Modifier.size(24.dp))
        }
        if (active) {
            Text(if (liveMbps > 0) String.format(java.util.Locale.US, "%.2f Mbps", liveMbps) else "MENGHUBUNGKAN...", color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.Black)
            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().height(5.dp).clip(CircleShape), color = green, trackColor = Color(0xFF1C3349))
            Text(stage, color = cyan, fontSize = 9.sp, letterSpacing = .7.sp)
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Metric("DOWNLOAD", result?.let { String.format(java.util.Locale.US, "%.2f", it.downloadMbps) } ?: "--", "Mbps", green, Modifier.weight(1f))
                Metric("UPLOAD", result?.let { String.format(java.util.Locale.US, "%.2f", it.uploadMbps) } ?: "--", "Mbps", cyan, Modifier.weight(1f))
            }
            Text(stage, color = if (result != null) green else muted, fontSize = 9.sp)
            if (result != null) {
                val downMb = String.format(java.util.Locale.US, "%.1f", result.downloadBytes / 1048576.0)
                val upMb = String.format(java.util.Locale.US, "%.1f", result.uploadBytes / 1048576.0)
                val seconds = String.format(java.util.Locale.US, "%.1f", result.durationSeconds)
                Text("Data terukur: " + downMb + " MB download • " + upMb + " MB upload • " + seconds + " detik", color = muted, fontSize = 9.sp)
            }
            Button(start, modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(11.dp), colors = ButtonDefaults.buttonColors(containerColor = green, contentColor = Color(0xFF04101B))) {
                Icon(Icons.Default.Speed, null); Spacer(Modifier.width(8.dp)); Text(if (result == null) "MULAI SPEED TEST" else "ULANGI SPEED TEST", fontWeight = FontWeight.Black)
            }
        }
        Text("Pengujian memakai server Cloudflare melalui internet. Hasil dapat berbeda dari speed ISP karena rute, Wi-Fi, perangkat, dan beban server. Sekitar 10 MB download + 5 MB upload digunakan per tes.", color = muted, fontSize = 9.sp)
    }
}




@Composable
private fun QualityMonitorPanel(duration:Int,onDuration:(Int)->Unit,active:Boolean,progress:Float,status:String,samples:List<QSample>,report:QReport?,start:()->Unit) {
 val good=samples.mapNotNull{it.ms}; val lost=samples.size-good.size
 val verdict=when { report==null->"MENUNGGU"; lost*100/samples.size.coerceAtLeast(1)>5 || (report.avg?:999)>150 || (report.jitter?:999)>40->"KUALITAS BURUK"; lost>0 || (report.avg?:999)>80 || (report.jitter?:999)>20->"KUALITAS SEDANG"; else->"KONEKSI STABIL" }
 val color=if(verdict=="KUALITAS BURUK") amber else if(verdict=="KUALITAS SEDANG") Color(0xFFFFD166) else if(report!=null) green else muted
 Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(card).border(1.dp,green.copy(alpha=.28f),RoundedCornerShape(18.dp)).padding(15.dp),verticalArrangement=Arrangement.spacedBy(9.dp)){
  Text("NETWORK QUALITY MONITOR",color=green,fontSize=11.sp,fontWeight=FontWeight.Bold); Text("Realtime latency • jitter • packet loss",color=muted,fontSize=10.sp)
  Row(horizontalArrangement=Arrangement.spacedBy(5.dp)){listOf(30,60,300).forEach{sec->FilterChip(selected=duration==sec,onClick={if(!active)onDuration(sec)},enabled=!active,label={Text(if(sec==300)"5 MIN" else "$sec SEC",fontSize=10.sp)})}}
  if(active){Text("${(progress*100).toInt()}%",color=cyan,fontSize=22.sp,fontWeight=FontWeight.Black);LinearProgressIndicator(progress={progress},modifier=Modifier.fillMaxWidth(),color=green)}
  Text(status,color=if(active)green else muted,fontSize=9.sp)
  if(samples.isNotEmpty()){
   Canvas(Modifier.fillMaxWidth().height(95.dp)){val max=(samples.mapNotNull{it.ms}.maxOrNull()?:10L).coerceAtLeast(10L).toFloat()*1.2f;val dx=size.width/(samples.size.coerceAtLeast(2)-1);samples.forEachIndexed{i,v->v.ms?.let{ms->val p=androidx.compose.ui.geometry.Offset(i*dx,size.height-ms/max*size.height);drawCircle(cyan,3.dp.toPx(),p);if(i>0)samples[i-1].ms?.let{prev->drawLine(green,androidx.compose.ui.geometry.Offset((i-1)*dx,size.height-prev/max*size.height),p,2.dp.toPx())}}}}
   Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){Metric("AVG",report?.avg?.toString()?:good.average().toLong().toString(),"ms",cyan,Modifier.weight(1f));Metric("JITTER",report?.jitter?.toString()?: "--","ms",amber,Modifier.weight(1f));Metric("LOSS",report?.let{((it.sent-it.received)*100/it.sent).toString()}?: (lost*100/samples.size).toString(),"% ",if(lost==0)green else amber,Modifier.weight(1f))}
   if(report!=null){Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){Metric("MIN",report.min?.toString()?: "--","ms",green,Modifier.weight(1f));Metric("MAX",report.max?.toString()?: "--","ms",amber,Modifier.weight(1f));Metric("REPLY","${report.received}/${report.sent}","",cyan,Modifier.weight(1f))};Text(verdict,color=color,fontWeight=FontWeight.Black,fontSize=13.sp);Text("Metode: ${report.mode}. Jika ICMP tidak tersedia, tes memakai TCP connect port 443; hasilnya bukan ping ICMP murni.",color=muted,fontSize=9.sp)}
  } else Text("Grafik latency akan muncul selama monitor berjalan.",color=muted,fontSize=10.sp)
  Button(start,enabled=!active,modifier=Modifier.fillMaxWidth(),colors=ButtonDefaults.buttonColors(containerColor=green,contentColor=Color(0xFF04101B))){Text(if(report==null)"MULAI MONITOR" else "MONITOR ULANG",fontWeight=FontWeight.Bold)}
 }
}

@Composable
private fun AdvancedPingPanel(
    target: String, onTarget: (String) -> Unit,
    pingActive: Boolean, pingStage: String, summary: PingSummary?, runPing: () -> Unit,
    traceActive: Boolean, traceStage: String, hops: List<TraceHop>, runTrace: () -> Unit
) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(card).border(1.dp, cyan.copy(alpha = .3f), RoundedCornerShape(18.dp)).padding(15.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("ADVANCED PING // TRACEROUTE", color = cyan, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
        Text("Latency • Jitter • Packet loss • Route hops", color = muted, fontSize = 10.sp)
        OutlinedTextField(value = target, onValueChange = onTarget, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Target IP / Domain") }, placeholder = { Text("1.1.1.1 atau google.com") }, colors = OutlinedTextFieldDefaults.colors(focusedTextColor = Color.White, unfocusedTextColor = Color.White, focusedBorderColor = cyan, unfocusedBorderColor = muted, focusedLabelColor = cyan, unfocusedLabelColor = muted))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(runPing, enabled = !pingActive && !traceActive, modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = cyan, contentColor = Color(0xFF04101B))) {
                Icon(Icons.Default.NetworkPing, null); Spacer(Modifier.width(5.dp)); Text(if (pingActive) "PING..." else "RUN PING")
            }
            OutlinedButton(runTrace, enabled = !pingActive && !traceActive, modifier = Modifier.weight(1f), colors = ButtonDefaults.outlinedButtonColors(contentColor = green)) {
                Icon(Icons.Default.Route, null); Spacer(Modifier.width(5.dp)); Text(if (traceActive) "TRACE..." else "TRACEROUTE")
            }
        }
        if (pingActive) LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = cyan)
        Text(pingStage, color = if (pingActive) green else muted, fontSize = 9.sp)
        if (summary != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Metric("MIN", summary.minMs?.toString() ?: "--", "ms", green, Modifier.weight(1f))
                Metric("AVG", summary.avgMs?.toString() ?: "--", "ms", cyan, Modifier.weight(1f))
                Metric("MAX", summary.maxMs?.toString() ?: "--", "ms", amber, Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Metric("LOSS", ((summary.sent - summary.received) * 100 / summary.sent).toString(), "%", if (summary.received == summary.sent) green else amber, Modifier.weight(1f))
                Metric("JITTER", summary.jitterMs?.toString() ?: "--", "ms", cyan, Modifier.weight(1f))
                Metric("REPLY", "${summary.received}/${summary.sent}", "", green, Modifier.weight(1f))
            }
            Text("Target: ${summary.target} → ${summary.resolvedIp} • ${summary.method}", color = muted, fontSize = 9.sp)
            Text("Catatan: jika ICMP diblokir, hasil dapat memakai TCP connect ke port 443 dan bukan ping ICMP murni.", color = muted, fontSize = 9.sp)
        }
        if (traceActive) LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = green)
        Text(traceStage, color = if (traceActive) green else muted, fontSize = 9.sp)
        hops.forEach { hop ->
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Color(0xFF101F30)).padding(9.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(hop.number.toString().padStart(2, '0'), color = cyan, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                Spacer(Modifier.width(10.dp))
                Text(hop.address, color = Color.White, modifier = Modifier.weight(1f), fontSize = 11.sp)
                Text(hop.latency, color = if (hop.reached) green else muted, fontSize = 9.sp)
            }
        }
        if (hops.isNotEmpty()) Text("Traceroute memakai probe ICMP dengan TTL bertahap. Hop timeout tidak selalu berarti paket data pengguna hilang; router dapat tidak membalas ICMP.", color = muted, fontSize = 9.sp)
    }
}

@Composable
private fun LanScannerPanel(active: Boolean, progress: Float, stage: String, result: LanScanResult?, start: () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(card).border(1.dp, cyan.copy(alpha = .3f), RoundedCornerShape(18.dp)).padding(15.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("LAN DEVICE SCANNER", color = cyan, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                Text("Local network // Host discovery", color = muted, fontSize = 10.sp)
            }
            Icon(Icons.Default.Radar, null, tint = cyan, modifier = Modifier.size(25.dp))
        }
        if (active) {
            Text("${(progress * 100).toInt()}%", color = green, fontSize = 25.sp, fontWeight = FontWeight.Black)
            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().height(5.dp).clip(CircleShape), color = cyan, trackColor = Color(0xFF1C3349))
        } else if (result != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Metric("SUBNET", result.subnet, "", cyan, Modifier.weight(1f))
                Metric("SCANNED", result.scanned.toString(), "IP", green, Modifier.weight(1f))
                Metric("TCP REPLY", result.respondingCount.toString(), "HOST", amber, Modifier.weight(1f))
            }
        }
        Text(stage, color = if (active) green else muted, fontSize = 9.sp, letterSpacing = .7.sp)
        if (result != null) {
            if (result.hosts.isEmpty()) Text("Belum ada perangkat yang merespons metode pemindaian ini.", color = muted, fontSize = 11.sp)
            else {
                result.hosts.take(40).forEach { host ->
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp)).background(Color(0xFF101F30)).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Devices, null, tint = green, modifier = Modifier.size(19.dp))
                        Spacer(Modifier.width(9.dp))
                        Column(Modifier.weight(1f)) {
                            Text(host.ip, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            Text(host.label + " • " + host.detection, color = if (host.responded) cyan else amber, fontSize = 9.sp)
                            Text(host.openPorts, color = muted, fontSize = 9.sp)
                        }
                        Icon(Icons.Default.Circle, null, tint = if (host.responded) green else amber, modifier = Modifier.size(7.dp))
                    }
                }
                if (result.hosts.size > 40) Text("Menampilkan 40 dari " + result.hosts.size + " perangkat.", color = muted, fontSize = 9.sp)
            }
            Text(result.note, color = muted, fontSize = 9.sp)
        } else Text("Mencari perangkat yang merespons pada subnet Wi-Fi lokal. Pemindaian tidak mengakses isi perangkat.", color = muted, fontSize = 10.sp)
        Button(start, enabled = !active, modifier = Modifier.fillMaxWidth().height(46.dp), shape = RoundedCornerShape(11.dp), colors = ButtonDefaults.buttonColors(containerColor = cyan, contentColor = Color(0xFF04101B))) {
            Icon(Icons.Default.Radar, null); Spacer(Modifier.width(8.dp)); Text(if (result == null) "MULAI LAN SCAN" else "SCAN ULANG", fontWeight = FontWeight.Black)
        }
        Text("Catatan: MAC address tidak ditampilkan karena Android membatasi aksesnya. Perangkat yang memblokir ICMP dan port umum mungkin tidak terdeteksi.", color = muted, fontSize = 9.sp)
    }
}

@Composable
private fun DiagnosisPanel(report: NetworkSnapshot?, speed: SpeedTestResult?) {
    val title: String
    val explanation: String
    val advice: String
    val tint: Color
    when {
        report == null -> {
            title = "MENUNGGU HASIL ANALISIS"
            explanation = "Jalankan analisis jaringan terlebih dahulu agar aplikasi dapat memeriksa IP lokal, gateway, koneksi internet, dan DNS."
            advice = "Pastikan HP terhubung ke Wi-Fi JR_NET, lalu tekan MULAI ANALISIS."
            tint = muted
        }
        report.type == "OFFLINE" || report.localIp == "--" || report.gateway == "--" -> {
            title = "PERIKSA KONEKSI LOKAL"
            explanation = "Perangkat belum memperoleh informasi jaringan lokal yang lengkap. Gangguan bisa berada pada Wi-Fi, DHCP, atau koneksi perangkat ke router."
            advice = "Periksa koneksi Wi-Fi, alamat IP, dan DHCP router. Hasil ini belum membuktikan kerusakan router."
            tint = amber
        }
        !report.internetAvailable -> {
            title = "KONEKSI INTERNET BERMASALAH"
            explanation = if (report.gatewayAvgMs == null) {
                "Tes TCP ke internet gagal, tetapi tes respons gateway juga tidak memberikan jawaban. Kondisi LAN belum dapat dipastikan karena Android dapat membatasi metode reachability."
            } else {
                "Gateway lokal merespons, tetapi koneksi TCP ke 1.1.1.1 port 443 gagal. Gangguan lebih mungkin berada pada jalur WAN, routing, firewall, atau upstream ISP."
            }
            advice = "Periksa status WAN MikroTik, default route, NAT, firewall, dan koneksi ISP."
            tint = amber
        }
        report.dnsMs == null -> {
            title = "PERIKSA DNS"
            explanation = "Koneksi TCP ke internet berhasil, tetapi resolusi nama example.com gagal. Ini mengarah ke masalah DNS atau resolver."
            advice = "Periksa DNS router/ISP dan uji resolver alternatif."
            tint = amber
        }
        speed == null -> {
            title = "KONEKSI TERDETEKSI ONLINE"
            explanation = "Gateway dan koneksi TCP internet terdeteksi, serta DNS berhasil. Kapasitas dan kestabilan saat trafik tinggi belum dinilai."
            advice = "Jalankan Speed Test untuk melihat throughput download dan upload."
            tint = green
        }
        else -> {
            title = "PENGUJIAN JARINGAN SELESAI"
            explanation = "Koneksi internet dan DNS terdeteksi aktif. Download " + String.format(java.util.Locale.US, "%.2f", speed.downloadMbps) + " Mbps, upload " + String.format(java.util.Locale.US, "%.2f", speed.uploadMbps) + " Mbps."
            advice = "Bandingkan hasil dengan paket ISP dan lakukan tes ulang pada waktu berbeda bila kecepatan tidak konsisten."
            tint = green
        }
    }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(card).border(1.dp, tint.copy(alpha = .35f), RoundedCornerShape(16.dp)).padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Text("NETWORK DIAGNOSIS // AUTO VERDICT", color = cyan, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
        Text(title, color = tint, fontSize = 15.sp, fontWeight = FontWeight.Black)
        Text(explanation, color = Color.White, fontSize = 11.sp)
        Text("SARAN: " + advice, color = muted, fontSize = 10.sp)
        Text("Catatan: ini diagnosis awal berbasis tes perangkat, bukan pengganti pemeriksaan langsung router atau jalur ISP. Respons gateway yang kosong tidak otomatis berarti LAN rusak.", color = muted, fontSize = 9.sp)
    }
}

private fun saveTestHistory(context: Context, report: NetworkSnapshot?, ping: PingSummary?, speed: SpeedTestResult?, lan: LanScanResult?, quality: QReport?, youtube: YoutubeTestResult?, errors: String?, ssid: String) {
    val prefs = context.getSharedPreferences("jr_network_analyzer", Context.MODE_PRIVATE)
    val old = try { org.json.JSONArray(prefs.getString("history", "[]") ?: "[]") } catch (_: Exception) { org.json.JSONArray() }
    val entry = org.json.JSONObject()
        .put("time", java.text.SimpleDateFormat("dd MMM yyyy • HH:mm", java.util.Locale("id", "ID")).format(java.util.Date()))
        .put("online", report?.internetAvailable == true)
        .put("ssid", ssid)
        .put("ping", ping?.avgMs?.toString() ?: "--")
        .put("loss", ping?.let { ((it.sent - it.received) * 100 / it.sent).toString() } ?: "--")
        .put("down", speed?.let { String.format(java.util.Locale.US, "%.2f", it.downloadMbps) } ?: "--")
        .put("up", speed?.let { String.format(java.util.Locale.US, "%.2f", it.uploadMbps) } ?: "--")
        .put("hosts", lan?.respondingCount?.toString() ?: "--")
        .put("quality", quality?.avg?.toString() ?: "--")
        .put("yt360", youtube?.levels?.getOrNull(0)?.score ?: -1)
        .put("yt720", youtube?.levels?.getOrNull(1)?.score ?: -1)
        .put("yt1080", youtube?.levels?.getOrNull(2)?.score ?: -1)
        .put("ytOverall", youtube?.overallScore ?: -1)
        .put("ytStability", youtube?.stability ?: "TIDAK TERSEDIA")
        .put("status", if (errors.isNullOrBlank()) "SELESAI" else "SEBAGIAN TES GAGAL")
    val updated = org.json.JSONArray().put(entry)
    for (i in 0 until minOf(old.length(), 19)) updated.put(old.getJSONObject(i))
    prefs.edit().putString("history", updated.toString()).apply()
}

private fun saveYoutubeHistory(context: Context, result: YoutubeTestResult, ssid: String) {
    val prefs = context.getSharedPreferences("jr_network_analyzer", Context.MODE_PRIVATE)
    val old = try { org.json.JSONArray(prefs.getString("history", "[]") ?: "[]") } catch (_: Exception) { org.json.JSONArray() }
    val entry = org.json.JSONObject().put("kind", "YOUTUBE")
        .put("time", java.text.SimpleDateFormat("dd MMM yyyy • HH:mm", java.util.Locale("id", "ID")).format(java.util.Date()))
        .put("ssid", ssid).put("yt360", result.levels.getOrNull(0)?.score ?: 0)
        .put("yt720", result.levels.getOrNull(1)?.score ?: 0).put("yt1080", result.levels.getOrNull(2)?.score ?: 0)
        .put("ytOverall", result.overallScore).put("ytStability", result.stability).put("status", "SELESAI")
    val updated = org.json.JSONArray().put(entry)
    for (i in 0 until minOf(old.length(), 19)) updated.put(old.getJSONObject(i))
    prefs.edit().putString("history", updated.toString()).apply()
}

private fun loadTestHistory(context: Context): List<org.json.JSONObject> {
    return try {
        val json = org.json.JSONArray(context.getSharedPreferences("jr_network_analyzer", Context.MODE_PRIVATE).getString("history", "[]") ?: "[]")
        (0 until json.length()).map { json.getJSONObject(it) }
    } catch (_: Exception) { emptyList() }
}


@Composable
private fun YoutubeLivePlaybackPanel() {
    val context = androidx.compose.ui.platform.LocalContext.current
    var urlInput by remember { mutableStateOf("https://youtu.be/nTbA7qrEsP0") }
    var videoId by remember { mutableStateOf("nTbA7qrEsP0") }
    var loadError by remember { mutableStateOf<String?>(null) }
    var playerState by remember { mutableIntStateOf(-1) }
    var currentTime by remember { mutableFloatStateOf(0f) }
    var reportedQuality by remember { mutableStateOf("Belum dilaporkan") }
    var playingMs by remember { mutableLongStateOf(0L) }
    var bufferingMs by remember { mutableLongStateOf(0L) }
    var stalledTotalMs by remember { mutableLongStateOf(0L) }
    var stalls by remember { mutableIntStateOf(0) }
    var measuring by remember { mutableStateOf(false) }
    var autoMeasureStarted by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var result by remember { mutableStateOf<YoutubeLiveResult?>(null) }
    var webView by remember { mutableStateOf<WebView?>(null) }
    var loadedVideoId by remember { mutableStateOf("") }

    val bridge = remember {
        object {
            @JavascriptInterface
            fun onMetrics(json: String) {
                val data = try { org.json.JSONObject(json) } catch (_: Exception) { return }
                val state = data.optInt("state", -1)
                val time = data.optDouble("currentTime", 0.0).toFloat()
                val quality = data.optString("qualities", "").ifBlank { data.optString("quality", "Belum dilaporkan") }
                val played = data.optLong("playingMs", 0L)
                val buffered = data.optLong("bufferingMs", 0L)
                val stalled = data.optLong("stalledMs", 0L)
                val stallCount = data.optInt("stalls", 0)
                val errorCode = data.optInt("error", 0)
                Handler(Looper.getMainLooper()).post {
                    playerState = state
                    currentTime = time
                    reportedQuality = quality
                    playingMs = played
                    bufferingMs = buffered
                    stalledTotalMs = stalled
                    stalls = stallCount
                    if (state == -2) loadError = "YouTube menolak video ini (kode " + errorCode + "). Coba video lain yang mengizinkan pemutaran sematan."
                }
            }
        }
    }

    LaunchedEffect(measuring) {
        if (measuring) {
            progress = 0f
            result = null
            webView?.evaluateJavascript("window.jrResetMetrics && window.jrResetMetrics()", null)
            delay(300)
            for (second in 1..30) {
                delay(1000)
                progress = second / 30f
            }
            measuring = false
            val played = playingMs
            val buffered = bufferingMs
            if (played < 15000L) {
                loadError = "Pengukuran belum valid: video harus benar-benar diputar setidaknya 15 detik. Tekan Play lalu ulangi pengukuran."
            } else {
                val totalActive = (played + buffered).coerceAtLeast(1L)
                val badTime = (buffered + stalledTotalMs).coerceAtMost(totalActive)
                val score = (100.0 - badTime.toDouble() / totalActive.toDouble() * 100.0).toInt().coerceIn(0, 100)
                val measured = YoutubeLiveResult(
                    videoId = videoId,
                    smoothness = score,
                    playingSeconds = (played / 1000L).toInt(),
                    bufferingSeconds = buffered / 1000.0,
                    stalls = stalls,
                    reportedQuality = reportedQuality
                )
                result = measured
                val old = try {
                    org.json.JSONArray(context.getSharedPreferences("jr_network_analyzer", Context.MODE_PRIVATE).getString("history", "[]") ?: "[]")
                } catch (_: Exception) { org.json.JSONArray() }
                val entry = org.json.JSONObject()
                    .put("kind", "YOUTUBE_LIVE")
                    .put("time", java.text.SimpleDateFormat("dd MMM yyyy • HH:mm", java.util.Locale("id", "ID")).format(java.util.Date()))
                    .put("ssid", readWifiSsid(context))
                    .put("videoId", measured.videoId)
                    .put("ytLiveScore", measured.smoothness)
                    .put("ytPlayedSec", measured.playingSeconds)
                    .put("ytBufferSec", measured.bufferingSeconds)
                    .put("ytStalls", measured.stalls)
                    .put("ytQuality", measured.reportedQuality)
                    .put("status", "SELESAI")
                val updated = org.json.JSONArray().put(entry)
                for (i in 0 until minOf(old.length(), 19)) updated.put(old.getJSONObject(i))
                context.getSharedPreferences("jr_network_analyzer", Context.MODE_PRIVATE)
                    .edit().putString("history", updated.toString()).apply()
            }
        }
    }

    LaunchedEffect(playerState, videoId) {
        if (videoId.isNotBlank() && playerState == 1 && !autoMeasureStarted && !measuring) {
            autoMeasureStarted = true
            delay(1200)
            if (playerState == 1 && !measuring) measuring = true
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            webView?.apply {
                stopLoading()
                removeJavascriptInterface("JRBridge")
                loadUrl("about:blank")
                destroy()
            }
            webView = null
        }
    }

    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(card)
            .border(1.dp, Color(0xFFFF3333).copy(alpha = .35f), RoundedCornerShape(18.dp)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.PlayCircle, null, tint = Color(0xFFFF5555), modifier = Modifier.size(24.dp))
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text("YOUTUBE LIVE PLAYBACK", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Black)
                Text("Pengukuran langsung dari pemutar YouTube", color = muted, fontSize = 9.sp)
            }
            Text("LIVE", color = Color(0xFFFF7777), fontSize = 10.sp, fontWeight = FontWeight.Black)
        }
        OutlinedTextField(
            value = urlInput,
            onValueChange = { urlInput = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("Link video YouTube") },
            placeholder = { Text("https://youtu.be/xxxxxxxxxxx") },
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = Color.White, unfocusedTextColor = Color.White,
                focusedBorderColor = cyan, unfocusedBorderColor = muted,
                focusedLabelColor = cyan, unfocusedLabelColor = muted
            )
        )
        Button(
            onClick = {
                val parsed = extractYoutubeVideoId(urlInput)
                if (parsed == null) {
                    loadError = "Link tidak dikenali. Tempel link YouTube biasa, Shorts, atau ID video 11 karakter."
                } else {
                    videoId = parsed
                    loadedVideoId = ""
                    autoMeasureStarted = false
                    measuring = false
                    loadError = null
                    result = null
                    playerState = -1
                }
            },
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = cyan, contentColor = Color(0xFF04101B))
        ) {
            Icon(Icons.Default.VideoLibrary, null)
            Spacer(Modifier.width(7.dp))
            Text(if (videoId.isBlank()) "MUAT VIDEO YOUTUBE" else "MUAT / GANTI VIDEO", fontWeight = FontWeight.Black)
        }
        if (videoId.isNotBlank()) {
            AndroidView(
                modifier = Modifier.fillMaxWidth().height(210.dp).clip(RoundedCornerShape(12.dp)),
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.mediaPlaybackRequiresUserGesture = false
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        webChromeClient = WebChromeClient()
                        webViewClient = WebViewClient()
                        addJavascriptInterface(bridge, "JRBridge")
                        webView = this
                    }
                },
                update = { view ->
                    if (loadedVideoId != videoId) {
                        loadedVideoId = videoId
                        view.loadDataWithBaseURL(
                            "https://www.youtube.com/",
                            youtubePlayerHtml(videoId),
                            "text/html", "UTF-8", null
                        )
                    }
                }
            )
            Text(
                when (playerState) {
                    1 -> "STATUS: VIDEO SEDANG DIPUTAR • " + String.format(java.util.Locale.US, "%.1f", currentTime) + " detik"
                    3 -> "STATUS: BUFFERING"
                    2 -> "STATUS: DIJEDA"
                    0 -> "STATUS: VIDEO SELESAI"
                    -2 -> "STATUS: VIDEO TIDAK DAPAT DIPUTAR"
                    else -> "STATUS: MUAT VIDEO, LALU TEKAN PLAY DI PEMUTAR"
                },
                color = if (playerState == 1) green else amber, fontSize = 9.sp, fontWeight = FontWeight.Bold
            )
            if (measuring) {
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.fillMaxWidth().height(5.dp).clip(CircleShape),
                    color = cyan, trackColor = Color(0xFF1C3349)
                )
                Text("MENGUKUR PEMUTARAN LANGSUNG // " + (progress * 100).toInt() + "%", color = green, fontSize = 10.sp)
            }
            Button(
                onClick = {
                    loadError = null
                    measuring = true
                },
                enabled = playerState == 1 && !measuring,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = green, contentColor = Color(0xFF04130B))
            ) {
                Icon(Icons.Default.Timeline, null)
                Spacer(Modifier.width(7.dp))
                Text(if (result == null) "UKUR KELANCARAN 30 DETIK" else "UKUR ULANG 30 DETIK", fontWeight = FontWeight.Black)
            }
        }
        result?.let { measured ->
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Metric("KELANCARAN", measured.smoothness.toString(), "%", if (measured.smoothness >= 95) green else amber, Modifier.weight(1f))
                Metric("BUFFERING", String.format(java.util.Locale.US, "%.1f", measured.bufferingSeconds), "detik", cyan, Modifier.weight(1f))
                Metric("STUTTER", measured.stalls.toString(), "kali", amber, Modifier.weight(1f))
            }
            Text("Pemutaran aktif: " + measured.playingSeconds + " detik • Kualitas yang dilaporkan: " + measured.reportedQuality, color = Color.White, fontSize = 10.sp)
            Text("Hasil disimpan di History. Persentase kelancaran dihitung dari waktu pemutaran dibanding waktu pemutaran + buffering yang terdeteksi.", color = muted, fontSize = 9.sp)
        }
        loadError?.let { Text(it, color = amber, fontSize = 10.sp) }
        Text(
            "Video bawaan akan dicoba diputar otomatis dalam keadaan mute. Saat video mulai berjalan, tes adaptif 30 detik otomatis dimulai dan mencatat kualitas yang benar-benar dilaporkan YouTube. Jika autoplay diblokir, tekan Play; tes akan mulai otomatis. Untuk uji 360p/720p/1080p satu per satu, pilih kualitas secara manual di menu pemutar lalu ukur ulang. Aplikasi tidak dapat memaksa YouTube mengunci resolusi.",
            color = muted, fontSize = 9.sp
        )
    }
}

@Composable
private fun YoutubeStreamingPanel(active: Boolean, progress: Float, stage: String, liveMbps: Double, result: YoutubeTestResult?, start: () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(card).border(1.dp, cyan.copy(alpha = .3f), RoundedCornerShape(18.dp)).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.PlayArrow, null, tint = cyan, modifier = Modifier.size(25.dp))
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) { Text("STREAMING READINESS", color = Color.White, fontWeight = FontWeight.Black, fontSize = 13.sp); Text("Uji throughput berkelanjutan • 3 level kualitas", color = muted, fontSize = 9.sp) }
            Text(if (active) "${(progress * 100).toInt()}%" else "JR", color = green, fontWeight = FontWeight.Black, fontSize = 18.sp)
        }
        if (active) {
            LinearProgressIndicator(progress = { progress.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().height(5.dp).clip(CircleShape), color = cyan, trackColor = Color(0xFF1C3349))
            Text(stage, color = green, fontSize = 9.sp)
            Text(String.format(java.util.Locale.US, "%.2f Mbps", liveMbps), color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Black)
        }
        if (result != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                result.levels.forEach { level -> Column(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(Color(0xFF101D2B)).padding(10.dp)) {
                    Text(level.label, color = cyan, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    Text("${level.score}%", color = if (level.score >= 80) green else amber, fontSize = 22.sp, fontWeight = FontWeight.Black)
                    Text(String.format(java.util.Locale.US, "%.1f Mbps", level.measuredMbps), color = Color.White, fontSize = 9.sp)
                    Text(if (level.score >= 100) "LANCAR" else if (level.score >= 80) "CUKUP" else if (level.score >= 50) "BERPOTENSI BUFFER" else "BELUM SIAP", color = muted, fontSize = 8.sp)
                } }
            }
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color(0xFF10283A)).padding(12.dp)) {
                Text("SKOR KESELURUHAN", color = muted, fontSize = 9.sp, letterSpacing = 1.sp)
                Text("${result.overallScore}%", color = green, fontSize = 32.sp, fontWeight = FontWeight.Black)
                Text("Variasi hasil antar level: ${result.stability}", color = Color.White, fontSize = 10.sp)
            }
            Text("Skor dibanding kebutuhan perkiraan: 360p 1,5 Mbps, 720p 5 Mbps, 1080p 8 Mbps. Ini bukan tes pemutaran langsung dari server YouTube.", color = muted, fontSize = 9.sp)
        } else if (!active) { Text("Uji tiga level kualitas secara berurutan. Setiap level mengukur transfer data selama beberapa detik, bukan hanya mengambil angka puncak Speed Test.", color = muted, fontSize = 10.sp); Text(stage, color = muted, fontSize = 9.sp) }
        Button(onClick = start, enabled = !active, modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(11.dp), colors = ButtonDefaults.buttonColors(containerColor = cyan, contentColor = Color(0xFF04101B))) { Icon(Icons.Default.PlayArrow, null); Spacer(Modifier.width(8.dp)); Text(if (result == null) "MULAI YOUTUBE STREAMING TEST" else "UJI ULANG", fontWeight = FontWeight.Black) }
    }
}

@Composable
private fun HistoryPanel(records: List<org.json.JSONObject>) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Section("TEST HISTORY", "Maksimal 20 hasil • tersimpan lokal di HP")
        if (records.isEmpty()) {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(card).padding(18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Default.History, null, tint = cyan, modifier = Modifier.size(36.dp))
                Text("BELUM ADA RIWAYAT", color = Color.White, fontWeight = FontWeight.Bold)
                Text("Jalankan pengujian dari Home atau YouTube. Ringkasan hasil akan tersimpan otomatis di perangkat ini.", color = muted, fontSize = 11.sp, textAlign = TextAlign.Center)
            }
        } else records.forEach { item ->
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(card).border(1.dp, Color(0xFF20364D), RoundedCornerShape(14.dp)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) { Text(item.optString("time"), color = cyan, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f)); Text(item.optString("status"), color = if (item.optString("status") == "SELESAI") green else amber, fontSize = 9.sp) }
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Color(0xFF101D2B)).padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Wifi, null, tint = cyan, modifier = Modifier.size(15.dp)); Spacer(Modifier.width(7.dp))
                    Column { Text("WI-FI", color = muted, fontSize = 8.sp, letterSpacing = 1.sp); Text(item.optString("ssid").takeIf { it.isNotBlank() } ?: "SSID tidak tersedia", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold) }
                }
                if (item.optString("kind") == "YOUTUBE_LIVE") {
                    Text("YOUTUBE LIVE PLAYBACK", color = cyan, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Metric("KELANCARAN", item.optString("ytLiveScore"), "%", green, Modifier.weight(1f))
                        Metric("BUFFER", item.optString("ytBufferSec"), "detik", cyan, Modifier.weight(1f))
                        Metric("STUTTER", item.optString("ytStalls"), "kali", amber, Modifier.weight(1f))
                    }
                    Text("Video ID: " + item.optString("videoId") + " • Kualitas dilaporkan: " + item.optString("ytQuality"), color = muted, fontSize = 9.sp)
                    Text("Pemutaran aktif: " + item.optString("ytPlayedSec") + " detik", color = muted, fontSize = 9.sp)
                } else if (item.optString("kind") == "YOUTUBE") {
                    Text("ESTIMASI KELANCARAN STREAMING", color = cyan, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { Metric("360p", item.optString("yt360"), "%", green, Modifier.weight(1f)); Metric("720p", item.optString("yt720"), "%", cyan, Modifier.weight(1f)); Metric("1080p", item.optString("yt1080"), "%", amber, Modifier.weight(1f)) }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Metric("TOTAL", item.optString("ytOverall"), "%", green, Modifier.weight(1f))
                        Column(Modifier.weight(2f).clip(RoundedCornerShape(12.dp)).background(card).padding(11.dp)) { Text("KESTABILAN", color = muted, fontSize = 9.sp); Text(item.optString("ytStability"), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                    }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { Metric("PING AVG", item.optString("ping"), "ms", cyan, Modifier.weight(1f)); Metric("LOSS", item.optString("loss"), "%", amber, Modifier.weight(1f)); Metric("DOWN", item.optString("down"), "Mbps", green, Modifier.weight(1f)) }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { Metric("UPLOAD", item.optString("up"), "Mbps", cyan, Modifier.weight(1f)); Metric("LAN HOST", item.optString("hosts"), "", green, Modifier.weight(1f)); Metric("QUALITY AVG", item.optString("quality"), "ms", amber, Modifier.weight(1f)) }
                    if (item.optInt("ytOverall", -1) >= 0) {
                        Text("ESTIMASI STREAMING VIDEO", color = cyan, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { Metric("360p", item.optString("yt360"), "%", green, Modifier.weight(1f)); Metric("720p", item.optString("yt720"), "%", cyan, Modifier.weight(1f)); Metric("1080p", item.optString("yt1080"), "%", amber, Modifier.weight(1f)) }
                        Text("Skor keseluruhan ${item.optString("ytOverall")}% • ${item.optString("ytStability")}", color = muted, fontSize = 9.sp)
                    }
                }
            }
        }
    }
}
@Composable
private fun Header() {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.weight(1f)) {
            Text("JR NETWORK", color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.Black, letterSpacing = 2.sp)
            Text("ANALYZER  //  NETWORK INTELLIGENCE", color = cyan, fontSize = 9.sp, letterSpacing = 1.2.sp)
        }
        Box(Modifier.size(42.dp).clip(CircleShape).background(card).border(1.dp, cyan.copy(alpha = .45f), CircleShape), contentAlignment = Alignment.Center) {
            Icon(Icons.Default.Terminal, null, tint = cyan)
        }
    }
}

@Composable
private fun NetworkCard(report: NetworkSnapshot?, ssid: String) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(card).border(1.dp, Color(0xFF20364D), RoundedCornerShape(16.dp)).padding(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Wifi, null, tint = if (report?.internetAvailable == true) green else amber, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("CONNECTION STATUS", color = muted, fontSize = 10.sp, letterSpacing = 1.sp)
            Spacer(Modifier.weight(1f))
            Text(if (report == null) "NOT TESTED" else if (report.internetAvailable) "ONLINE" else "LIMITED / OFFLINE", color = if (report?.internetAvailable == true) green else amber, fontSize = 10.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(12.dp))
        Row {
            Column(Modifier.weight(1f)) { Text("NETWORK TYPE", color = muted, fontSize = 10.sp); Text(report?.type ?: "Belum diperiksa", color = Color.White, fontWeight = FontWeight.SemiBold) }
            Column(horizontalAlignment = Alignment.End) { Text("LOCAL IP", color = muted, fontSize = 10.sp); Text(report?.localIp ?: "--", color = cyan, fontWeight = FontWeight.Bold) }
        }
        Spacer(Modifier.height(8.dp))
        Text("Wi-Fi: $ssid", color = cyan, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(4.dp))
        Text("Gateway: ${report?.gateway ?: "--"}", color = muted, fontSize = 10.sp)
    }
}

@Composable
private fun ScanPanel(active: Boolean, progress: Float, stage: String, start: () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Brush.verticalGradient(listOf(Color(0xFF10243A), Color(0xFF091321)))).border(1.dp, cyan.copy(alpha = .35f), RoundedCornerShape(20.dp)).padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(190.dp), contentAlignment = Alignment.Center) {
            Radar(active)
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Default.Bolt, null, tint = cyan, modifier = Modifier.size(30.dp))
                Text(if (active) "${(progress * 100).toInt()}%" else "JR", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Black)
                Text(if (active) "SCANNING" else "READY", color = cyan, fontSize = 10.sp, letterSpacing = 2.sp)
            }
        }
        Text(stage, color = if (active) green else muted, fontSize = 9.sp, letterSpacing = 1.sp, textAlign = TextAlign.Center)
        if (active) {
            Spacer(Modifier.height(10.dp))
            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape), color = cyan, trackColor = Color(0xFF1C3349))
        } else {
            Spacer(Modifier.height(14.dp))
            Button(start, modifier = Modifier.fillMaxWidth().height(54.dp), shape = RoundedCornerShape(12.dp), colors = ButtonDefaults.buttonColors(containerColor = cyan, contentColor = Color(0xFF04101B))) {
                Icon(Icons.Default.PlayArrow, null); Spacer(Modifier.width(8.dp)); Text("MULAI ANALISIS", fontWeight = FontWeight.Black, letterSpacing = 1.3.sp)
            }
        }
    }
}

@Composable
private fun Radar(active: Boolean) {
    val anim = rememberInfiniteTransition(label = "radar")
    val angle by anim.animateFloat(0f, 360f, infiniteRepeatable(tween(if (active) 1200 else 6000, easing = LinearEasing)), label = "sweep")
    Canvas(Modifier.fillMaxSize()) {
        val c = center
        val r = size.minDimension / 2
        for (i in 1..4) drawCircle(cyan.copy(alpha = .13f), radius = r * i / 4, center = c, style = Stroke(1.dp.toPx()))
        drawLine(cyan.copy(alpha = .12f), androidx.compose.ui.geometry.Offset(c.x-r, c.y), androidx.compose.ui.geometry.Offset(c.x+r, c.y), 1.dp.toPx())
        drawLine(cyan.copy(alpha = .12f), androidx.compose.ui.geometry.Offset(c.x, c.y-r), androidx.compose.ui.geometry.Offset(c.x, c.y+r), 1.dp.toPx())
        drawArc(Brush.sweepGradient(listOf(Color.Transparent, cyan.copy(alpha = .5f), cyan.copy(alpha = .04f), Color.Transparent)), angle, 75f, false, topLeft = androidx.compose.ui.geometry.Offset(c.x-r, c.y-r), size = androidx.compose.ui.geometry.Size(r*2, r*2), style = Stroke(r*.42f))
        drawCircle(green, 3.dp.toPx(), androidx.compose.ui.geometry.Offset(c.x+r*.45f, c.y-r*.2f))
        drawCircle(cyan, 2.dp.toPx(), androidx.compose.ui.geometry.Offset(c.x-r*.3f, c.y+r*.35f))
    }
}

@Composable
private fun Section(title: String, subtitle: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text(title, color = cyan, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.1.sp); Text(subtitle, color = muted, fontSize = 10.sp) }
        Icon(Icons.Default.ChevronRight, null, tint = muted)
    }
}

@Composable
private fun ToolTile(title: String, subtitle: String, icon: androidx.compose.ui.graphics.vector.ImageVector, modifier: Modifier = Modifier, onClick: () -> Unit = {}) {
    Column(modifier.clip(RoundedCornerShape(14.dp)).background(card).border(1.dp, Color(0xFF1D344A), RoundedCornerShape(14.dp)).clickable(onClick = onClick).padding(13.dp)) {
        Icon(icon, null, tint = cyan, modifier = Modifier.size(22.dp))
        Spacer(Modifier.height(9.dp))
        Text(title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
        Text(subtitle, color = muted, fontSize = 10.sp)
    }
}

@Composable
private fun ResultsPreview(report: NetworkSnapshot) {
    Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
        Section("LIVE SCAN SUMMARY", "Hasil pengukuran aktual perangkat")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Metric("GW RESPONSE", report.gatewayAvgMs?.toString() ?: "--", "ms", if (report.gatewayAvgMs != null) green else amber, Modifier.weight(1f))
            Metric("INTERNET TCP", report.internetAvgMs?.toString() ?: "--", "ms", if (report.internetAvgMs != null) cyan else amber, Modifier.weight(1f))
            Metric("LOSS", report.packetLoss.toString(), "%", if (report.packetLoss == 0) green else amber, Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Metric("JITTER", report.jitterMs?.toString() ?: "--", "ms", cyan, Modifier.weight(1f))
            Metric("DNS LOOKUP", report.dnsMs?.toString() ?: "--", "ms", green, Modifier.weight(1f))
        }
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(card).border(1.dp, cyan.copy(alpha = .3f), RoundedCornerShape(14.dp)).padding(13.dp)) {
            Text("DIAGNOSTIC NOTES", color = cyan, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
            Spacer(Modifier.height(5.dp))
            Text(report.detail, color = muted, fontSize = 11.sp)
            Text("Catatan: gateway memakai Android isReachable (ICMP dapat dibatasi perangkat/jaringan). Latensi internet adalah waktu koneksi TCP ke 1.1.1.1 port 443, bukan ICMP ping murni. Packet loss dihitung dari 4 percobaan TCP.", color = muted, fontSize = 10.sp)
        }
    }
}

@Composable
private fun Metric(label: String, value: String, unit: String, tint: Color, modifier: Modifier = Modifier) {
    Column(modifier.clip(RoundedCornerShape(12.dp)).background(card).border(1.dp, tint.copy(alpha = .25f), RoundedCornerShape(12.dp)).padding(11.dp)) {
        Text(label, color = muted, fontSize = 9.sp, letterSpacing = .8.sp)
        Row(verticalAlignment = Alignment.Bottom) { Text(value, color = tint, fontSize = 21.sp, fontWeight = FontWeight.Bold); Spacer(Modifier.width(3.dp)); Text(unit, color = muted, fontSize = 9.sp, modifier = Modifier.padding(bottom = 3.dp)) }
    }
}
