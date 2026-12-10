package com.lumni.vpn

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.OutputStream
import javax.net.ssl.HttpsURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

class SpeedTestActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val isVpnConnected = intent.getBooleanExtra("is_vpn_connected", false)
        val serverCity = intent.getStringExtra("server_city") ?: "Frankfurt"

        setContent {
            SpeedTestScreen(
                isVpnConnected = isVpnConnected,
                serverCity = serverCity,
                onBack = { finish() }
            )
        }
    }
}

private enum class SpeedPhase { IDLE, PING, DOWNLOAD, UPLOAD, DONE, ERROR }

@Composable
private fun SpeedTestScreen(
    isVpnConnected: Boolean,
    serverCity: String,
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var phase by remember { mutableStateOf(SpeedPhase.IDLE) }
    var downloadMbps by remember { mutableFloatStateOf(0f) }
    var uploadMbps by remember { mutableFloatStateOf(0f) }
    var pingMs by remember { mutableIntStateOf(0) }
    var jitterMs by remember { mutableIntStateOf(0) }
    var statusText by remember { mutableStateOf(if (isVpnConnected) "VPN tüneli üzerinden hız ölçümüne hazır." else "Not: VPN kapalıyken hız testi doğrudan ISS ağınız üzerinden ölçülür.") }
    var activeJob by remember { mutableStateOf<Job?>(null) }

    DisposableEffect(Unit) {
        onDispose { activeJob?.cancel() }
    }

    fun startTest() {
        activeJob?.cancel()
        activeJob = scope.launch {
            downloadMbps = 0f
            uploadMbps = 0f
            pingMs = 0
            jitterMs = 0
            phase = SpeedPhase.PING
            statusText = "Ping ve gecikme (jitter) ölçülüyor..."

            val pingResult = measurePingAndJitter()
            if (!isActive) return@launch
            if (pingResult.first < 0) {
                phase = SpeedPhase.ERROR
                statusText = "Ağ bağlantısı kurulamadı. İnternetinizi kontrol edin."
                return@launch
            }
            pingMs = pingResult.first
            jitterMs = pingResult.second

            phase = SpeedPhase.DOWNLOAD
            statusText = "İndirme (Download) hızı ölçülüyor..."
            val dlResult = measureDownloadSpeed { currentMbps ->
                downloadMbps = currentMbps
            }
            if (!isActive) return@launch
            downloadMbps = dlResult

            phase = SpeedPhase.UPLOAD
            statusText = "Yükleme (Upload) hızı ölçülüyor..."
            val ulResult = measureUploadSpeed { currentMbps ->
                uploadMbps = currentMbps
            }
            if (!isActive) return@launch
            uploadMbps = ulResult

            phase = SpeedPhase.DONE
            statusText = "Hız testi tamamlandı."
        }
    }

    fun stopTest() {
        activeJob?.cancel()
        activeJob = null
        downloadMbps = 0f
        uploadMbps = 0f
        phase = SpeedPhase.IDLE
        statusText = "Test durduruldu."
    }

    val isRunning = phase == SpeedPhase.PING || phase == SpeedPhase.DOWNLOAD || phase == SpeedPhase.UPLOAD

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF121216))
            .padding(horizontal = 20.dp, vertical = 18.dp)
    ) {
        // Tamamen yeni sayfa üst çubuğu
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Text(
                    text = "←",
                    color = Color.White,
                    fontSize = 24.sp,
                    modifier = Modifier
                        .clickable { onBack() }
                        .padding(4.dp)
                )
                Text(
                    text = "İnternet Hız Testi",
                    color = Color.White,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            Box(
                modifier = Modifier
                    .background(
                        color = if (isVpnConnected) Color(0xFF132F38) else Color(0xFF2B1B22),
                        shape = RoundedCornerShape(999.dp)
                    )
                    .border(
                        width = 1.dp,
                        color = if (isVpnConnected) Color(0xFF22D3EE) else Color(0xFFFF4D6D),
                        shape = RoundedCornerShape(999.dp)
                    )
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Text(
                    text = if (isVpnConnected) "VPN Açık • $serverCity" else "VPN Kapalı",
                    color = if (isVpnConnected) Color(0xFF22D3EE) else Color(0xFFFF4D6D),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        Spacer(Modifier.height(28.dp))

        // İkili Analog Hız Göstergesi (Fotoğraftaki tasarım)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            SpeedometerGauge(
                value = downloadMbps,
                maxValue = 200f,
                title = "İ N D İ R M E",
                unit = "Mbps",
                accentColor = Color(0xFFFF4D6D),
                isActive = phase == SpeedPhase.DOWNLOAD,
                modifier = Modifier.weight(1f)
            )
            SpeedometerGauge(
                value = uploadMbps,
                maxValue = 200f,
                title = "Y Ü K L E M E",
                unit = "Mbps",
                accentColor = Color(0xFFFF4D6D),
                isActive = phase == SpeedPhase.UPLOAD,
                modifier = Modifier.weight(1f)
            )
        }

        Spacer(Modifier.height(24.dp))

        // Ping ve Jitter kartları
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            MetricCard(
                label = "PİNG",
                value = if (pingMs > 0) "$pingMs ms" else "-- ms",
                modifier = Modifier.weight(1f)
            )
            MetricCard(
                label = "JİTTER",
                value = if (jitterMs > 0 || phase == SpeedPhase.DONE) "$jitterMs ms" else "-- ms",
                modifier = Modifier.weight(1f)
            )
        }

        Spacer(Modifier.height(18.dp))

        Text(
            text = statusText,
            color = Color(0xFFA1A1AA),
            fontSize = 13.sp,
            modifier = Modifier.align(Alignment.CenterHorizontally)
        )

        Spacer(Modifier.weight(1f))

        Button(
            onClick = { if (isRunning) stopTest() else startTest() },
            colors = ButtonDefaults.buttonColors(
                containerColor = if (isRunning) Color(0xFF2E2E38) else Color(0xFFFF4D6D),
                contentColor = Color.White
            ),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
        ) {
            Text(
                text = when {
                    isRunning -> "Testi Durdur"
                    phase == SpeedPhase.DONE -> "Yeniden Test Et"
                    else -> "Hız Testini Başlat"
                },
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold
            )
        }

        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun MetricCard(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .background(Color(0xFF1B1B22), RoundedCornerShape(14.dp))
            .border(1.dp, Color(0xFF2B2B35), RoundedCornerShape(14.dp))
            .padding(vertical = 14.dp, horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = label,
            color = Color(0xFF8E8E99),
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 1.5.sp
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = value,
            color = Color.White,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun SpeedometerGauge(
    value: Float,
    maxValue: Float,
    title: String,
    unit: String,
    accentColor: Color,
    isActive: Boolean,
    modifier: Modifier = Modifier
) {
    val clamped = value.coerceIn(0f, maxValue)
    val animatedValue by animateFloatAsState(
        targetValue = clamped,
        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
        label = "gauge_needle"
    )
    val fraction = (animatedValue / maxValue).coerceIn(0f, 1f)

    Column(
        modifier = modifier
            .background(Color(0xFF18181E), RoundedCornerShape(20.dp))
            .border(
                width = 1.dp,
                color = if (isActive) accentColor.copy(alpha = 0.65f) else Color(0xFF282832),
                shape = RoundedCornerShape(20.dp)
            )
            .padding(top = 14.dp, bottom = 16.dp, start = 8.dp, end = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1.08f),
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.fillMaxSize().padding(10.dp)) {
                val strokeWidth = 9.dp.toPx()
                val arcSize = Size(size.width - strokeWidth, size.width - strokeWidth)
                val topLeft = Offset(strokeWidth / 2f, strokeWidth / 2f + 4.dp.toPx())
                val center = Offset(
                    topLeft.x + arcSize.width / 2f,
                    topLeft.y + arcSize.height / 2f
                )
                val radius = arcSize.width / 2f
                val startAngle = 150f
                val totalSweep = 240f

                // Arka plan yayı
                drawArc(
                    color = Color(0xFF474752),
                    startAngle = startAngle,
                    sweepAngle = totalSweep,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                )

                // Aktif pembe/mercan yay
                if (fraction > 0.002f) {
                    drawArc(
                        color = accentColor,
                        startAngle = startAngle,
                        sweepAngle = totalSweep * fraction,
                        useCenter = false,
                        topLeft = topLeft,
                        size = arcSize,
                        style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                    )
                }

                // Çentikler ve ölçek sayıları (0, 50, 100, 150, 200)
                val steps = 8
                val textPaint = android.graphics.Paint().apply {
                    color = android.graphics.Color.parseColor("#E4E4E7")
                    textSize = 10.sp.toPx()
                    textAlign = android.graphics.Paint.Align.CENTER
                    isAntiAlias = true
                }

                for (i in 0..steps) {
                    val ratio = i.toFloat() / steps
                    val angleDeg = startAngle + totalSweep * ratio
                    val rad = (angleDeg * PI / 180.0).toFloat()
                    val isMajor = i % 2 == 0
                    val outerR = radius - strokeWidth * 0.85f
                    val innerR = outerR - (if (isMajor) 8.dp.toPx() else 5.dp.toPx())

                    drawLine(
                        color = if (isMajor) Color.White else Color(0xFF8E8E99),
                        start = Offset(center.x + innerR * cos(rad), center.y + innerR * sin(rad)),
                        end = Offset(center.x + outerR * cos(rad), center.y + outerR * sin(rad)),
                        strokeWidth = if (isMajor) 2.dp.toPx() else 1.2.dp.toPx(),
                        cap = StrokeCap.Round
                    )

                    if (isMajor) {
                        val labelR = innerR - 11.dp.toPx()
                        val labelVal = ((maxValue / steps) * i).roundToInt().toString()
                        drawContext.canvas.nativeCanvas.drawText(
                            labelVal,
                            center.x + labelR * cos(rad),
                            center.y + labelR * sin(rad) + 3.5.dp.toPx(),
                            textPaint
                        )
                    }
                }

                // İbre
                val needleAngleDeg = startAngle + totalSweep * fraction
                val needleRad = (needleAngleDeg * PI / 180.0).toFloat()
                val needleLen = radius - strokeWidth * 1.4f
                val needleTip = Offset(
                    center.x + needleLen * cos(needleRad),
                    center.y + needleLen * sin(needleRad)
                )

                drawLine(
                    color = Color.White,
                    start = center,
                    end = needleTip,
                    strokeWidth = 3.2.dp.toPx(),
                    cap = StrokeCap.Round
                )

                // Merkez halka
                drawCircle(
                    color = Color(0xFF18181E),
                    radius = 6.dp.toPx(),
                    center = center
                )
                drawCircle(
                    color = Color.White,
                    radius = 6.dp.toPx(),
                    center = center,
                    style = Stroke(width = 2.5.dp.toPx())
                )
            }
        }

        Text(
            text = "${value.roundToInt()}",
            color = Color.White,
            fontSize = 34.sp,
            fontWeight = FontWeight.Bold,
            lineHeight = 36.sp
        )
        Text(
            text = unit,
            color = Color(0xFF8E8E99),
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = title,
            color = Color(0xFFD4D4D8),
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 1.6.sp
        )
    }
}

private suspend fun measurePingAndJitter(): Pair<Int, Int> = withContext(Dispatchers.IO) {
    val samples = mutableListOf<Long>()
    repeat(4) {
        val t0 = System.nanoTime()
        val ok = runCatching {
            Socket().use { socket ->
                socket.connect(InetSocketAddress("1.1.1.1", 443), 2500)
            }
            true
        }.getOrDefault(false)
        if (ok) {
            val ms = ((System.nanoTime() - t0) / 1_000_000L).coerceAtLeast(1L)
            samples.add(ms)
        }
    }
    if (samples.isEmpty()) return@withContext -1 to -1
    val avg = samples.average().roundToInt()
    val jitter = if (samples.size >= 2) {
        samples.zipWithNext { a, b -> abs(a - b) }.average().roundToInt()
    } else 0
    avg to jitter
}

private suspend fun measureDownloadSpeed(
    onProgress: (Float) -> Unit
): Float = withContext(Dispatchers.IO) {
    var finalMbps = 0f
    runCatching {
        val url = URL("https://speed.cloudflare.com/__down?bytes=25000000")
        val conn = (url.openConnection() as HttpsURLConnection).apply {
            instanceFollowRedirects = false
            connectTimeout = 5000
            readTimeout = 8000
            requestMethod = "GET"
            useCaches = false
            setRequestProperty("Cache-Control", "no-cache")
            setRequestProperty("DNT", "1")
        }
        try {
            if (conn.responseCode !in 200..299) return@runCatching
            val startNs = System.nanoTime()
            var measureStartNs = 0L
            var measuredBytes = 0L
            var totalBytes = 0L
            var lastEmitNs = startNs
            val buffer = ByteArray(64 * 1024)
            conn.inputStream.use { input ->
                while (isActive) {
                    val read = input.read(buffer)
                    if (read == -1) break
                    totalBytes += read
                    val nowNs = System.nanoTime()
                    val totalElapsed = (nowNs - startNs) / 1_000_000_000.0
                    // İlk 0.4 sn TCP slow-start ısınma süresini hariç tut
                    if (totalElapsed >= 0.4) {
                        if (measureStartNs == 0L) measureStartNs = nowNs
                        measuredBytes += read
                    }
                    val steadySec = if (measureStartNs > 0L) ((nowNs - measureStartNs) / 1_000_000_000.0).coerceAtLeast(0.1) else totalElapsed.coerceAtLeast(0.1)
                    val activeBytes = if (measureStartNs > 0L) measuredBytes else totalBytes
                    if ((nowNs - lastEmitNs) > 120_000_000L && totalElapsed > 0.15) {
                        val mbps = ((activeBytes * 8.0) / steadySec / 1_000_000.0).toFloat()
                        finalMbps = mbps
                        withContext(Dispatchers.Main) { onProgress(mbps) }
                        lastEmitNs = nowNs
                    }
                    if (totalElapsed >= 6.0) break
                }
            }
            val endNs = System.nanoTime()
            val finalSec = if (measureStartNs > 0L) ((endNs - measureStartNs) / 1_000_000_000.0).coerceAtLeast(0.1) else ((endNs - startNs) / 1_000_000_000.0).coerceAtLeast(0.1)
            val finalBytes = if (measureStartNs > 0L) measuredBytes else totalBytes
            finalMbps = ((finalBytes * 8.0) / finalSec / 1_000_000.0).toFloat()
        } finally {
            conn.disconnect()
        }
    }
    finalMbps
}

private suspend fun measureUploadSpeed(
    onProgress: (Float) -> Unit
): Float = withContext(Dispatchers.IO) {
    var finalMbps = 0f
    runCatching {
        val maxSize = 8 * 1024 * 1024L // 8 MB üst sınır
        val chunk = ByteArray(64 * 1024) { 0x4C.toByte() }
        val url = URL("https://speed.cloudflare.com/__up")
        val conn = (url.openConnection() as HttpsURLConnection).apply {
            instanceFollowRedirects = false
            connectTimeout = 5000
            readTimeout = 8000
            doOutput = true
            requestMethod = "POST"
            setChunkedStreamingMode(64 * 1024)
            setRequestProperty("Content-Type", "application/octet-stream")
            setRequestProperty("Cache-Control", "no-cache")
            setRequestProperty("DNT", "1")
        }
        try {
            val startNs = System.nanoTime()
            var measureStartNs = 0L
            var measuredBytes = 0L
            var sentBytes = 0L
            var lastEmitNs = startNs
            conn.outputStream.use { out: OutputStream ->
                while (sentBytes < maxSize && isActive) {
                    val toWrite = minOf(chunk.size.toLong(), maxSize - sentBytes).toInt()
                    out.write(chunk, 0, toWrite)
                    sentBytes += toWrite
                    val nowNs = System.nanoTime()
                    val totalElapsed = (nowNs - startNs) / 1_000_000_000.0
                    if (totalElapsed >= 0.4) {
                        if (measureStartNs == 0L) measureStartNs = nowNs
                        measuredBytes += toWrite
                    }
                    val steadySec = if (measureStartNs > 0L) ((nowNs - measureStartNs) / 1_000_000_000.0).coerceAtLeast(0.1) else totalElapsed.coerceAtLeast(0.1)
                    val activeBytes = if (measureStartNs > 0L) measuredBytes else sentBytes
                    if ((nowNs - lastEmitNs) > 120_000_000L && totalElapsed > 0.15) {
                        val mbps = ((activeBytes * 8.0) / steadySec / 1_000_000.0).toFloat()
                        finalMbps = mbps
                        withContext(Dispatchers.Main) { onProgress(mbps) }
                        lastEmitNs = nowNs
                    }
                    if (totalElapsed >= 6.0) break
                }
                out.flush()
            }
            if (conn.responseCode in 200..299) {
                val endNs = System.nanoTime()
                val finalSec = if (measureStartNs > 0L) ((endNs - measureStartNs) / 1_000_000_000.0).coerceAtLeast(0.1) else ((endNs - startNs) / 1_000_000_000.0).coerceAtLeast(0.1)
                val finalBytes = if (measureStartNs > 0L) measuredBytes else sentBytes
                finalMbps = ((finalBytes * 8.0) / finalSec / 1_000_000.0).toFloat()
            }
        } finally {
            conn.disconnect()
        }
    }
    finalMbps
}
