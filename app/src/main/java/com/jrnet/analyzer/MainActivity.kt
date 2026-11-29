package com.jrnet.analyzer

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { AnalyzerScreen() }
    }
}

private val night = Color(0xFF060B14)
private val card = Color(0xFF0D1726)
private val cyan = Color(0xFF20D9FF)
private val green = Color(0xFF36F5A4)
private val amber = Color(0xFFFFB547)
private val muted = Color(0xFF8BA2B9)

@Composable
private fun AnalyzerScreen() {
    var scanning by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var stage by remember { mutableStateOf("SYSTEM READY // MENUNGGU PERINTAH") }
    var results by remember { mutableStateOf(false) }
    var tab by remember { mutableIntStateOf(0) }

    LaunchedEffect(scanning) {
        if (scanning) {
            results = false
            val stages = listOf("INITIALIZING NETWORK", "SCANNING LOCAL GATEWAY", "TESTING INTERNET PATH", "ANALYZING DNS RESPONSE", "MEASURING CONNECTION", "GENERATING REPORT")
            stages.forEachIndexed { index, text ->
                stage = text
                repeat(16) { step ->
                    progress = (index * 16 + step + 1) / 96f
                    delay(60)
                }
            }
            progress = 1f
            stage = "SCAN COMPLETE // UI DEMO"
            scanning = false
            results = true
        }
    }

    MaterialTheme(colorScheme = darkColorScheme(background = night, surface = card, primary = cyan, secondary = green)) {
        Scaffold(containerColor = night, bottomBar = {
            NavigationBar(containerColor = Color(0xFF08111E)) {
                val names = listOf("Home", "Ping", "Speed", "Tools", "History")
                val icons = listOf(Icons.Default.Dashboard, Icons.Default.NetworkPing, Icons.Default.Speed, Icons.Default.Build, Icons.Default.History)
                names.forEachIndexed { i, label ->
                    NavigationBarItem(tab == i, { tab = i }, icon = { Icon(icons[i], null) }, label = { Text(label, fontSize = 10.sp) }, colors = NavigationBarItemDefaults.colors(selectedIconColor = cyan, selectedTextColor = cyan, indicatorColor = Color(0xFF142B40), unselectedIconColor = muted, unselectedTextColor = muted))
                }
            }
        }) { inset ->
            Column(Modifier.fillMaxSize().background(night).padding(inset)) {
                Column(Modifier.weight(1f).fillMaxWidth()) {
                    androidx.compose.foundation.lazy.LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        item { Header() }
                        item { NetworkCard() }
                        item { ScanPanel(scanning, progress, stage) { if (!scanning) { progress = 0f; scanning = true } } }
                        if (results) item { ResultsPreview() }
                        item { Section("QUICK TOOLS", "Diagnostic shortcuts") }
                        item { Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { ToolTile("PING", "Latency & loss", Icons.Default.NetworkPing, Modifier.weight(1f)); ToolTile("SPEED", "Download / upload", Icons.Default.Speed, Modifier.weight(1f)) } }
                        item { Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { ToolTile("DNS", "Resolver test", Icons.Default.Dns, Modifier.weight(1f)); ToolTile("LAN", "Device scan", Icons.Default.Devices, Modifier.weight(1f)) } }
                        item { Text("JR NETWORK ANALYZER  •  VERSION 0.1.0", color = muted, fontSize = 9.sp, letterSpacing = 1.3.sp, modifier = Modifier.fillMaxWidth().padding(8.dp), textAlign = TextAlign.Center) }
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
private fun NetworkCard() {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(card).border(1.dp, Color(0xFF20364D), RoundedCornerShape(16.dp)).padding(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Wifi, null, tint = green, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("CONNECTION STATUS", color = muted, fontSize = 10.sp, letterSpacing = 1.sp)
            Spacer(Modifier.weight(1f))
            Text("CHECKING", color = green, fontSize = 10.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(12.dp))
        Row {
            Column(Modifier.weight(1f)) { Text("Network type", color = muted, fontSize = 10.sp); Text("Wi-Fi / Mobile", color = Color.White, fontWeight = FontWeight.SemiBold) }
            Column(horizontalAlignment = Alignment.End) { Text("LOCAL IP", color = muted, fontSize = 10.sp); Text("Detecting…", color = cyan, fontWeight = FontWeight.Bold) }
        }
        Spacer(Modifier.height(8.dp))
        Text("Data koneksi aktual akan ditampilkan setelah modul deteksi ditambahkan.", color = muted, fontSize = 10.sp)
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
            Text("> init / ping / trace / analyze ...", color = green, fontSize = 10.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, modifier = Modifier.padding(top = 8.dp))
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
private fun ToolTile(title: String, subtitle: String, icon: androidx.compose.ui.graphics.vector.ImageVector, modifier: Modifier = Modifier) {
    Column(modifier.clip(RoundedCornerShape(14.dp)).background(card).border(1.dp, Color(0xFF1D344A), RoundedCornerShape(14.dp)).padding(13.dp)) {
        Icon(icon, null, tint = cyan, modifier = Modifier.size(22.dp))
        Spacer(Modifier.height(9.dp))
        Text(title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
        Text(subtitle, color = muted, fontSize = 10.sp)
    }
}

@Composable
private fun ResultsPreview() {
    Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
        Section("SCAN SUMMARY", "Preview • bukan hasil ukur aktual")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Metric("PING", "--", "ms", green, Modifier.weight(1f))
            Metric("JITTER", "--", "ms", cyan, Modifier.weight(1f))
            Metric("LOSS", "--", "%", green, Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Metric("DOWNLOAD", "--", "Mbps", cyan, Modifier.weight(1f))
            Metric("UPLOAD", "--", "Mbps", cyan, Modifier.weight(1f))
        }
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(card).border(1.dp, amber.copy(alpha = .4f), RoundedCornerShape(14.dp)).padding(13.dp)) {
            Text("DEMO MODE", color = amber, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
            Text("Animasi scan sudah berjalan. Modul pengukuran jaringan asli akan dibuat pada tahap selanjutnya.", color = muted, fontSize = 11.sp)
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
