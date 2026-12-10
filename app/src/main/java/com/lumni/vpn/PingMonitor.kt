package com.lumni.vpn

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.TimeUnit
import kotlin.math.abs

data class PingStats(
    val currentMs: Int,
    val avgMs: Int,
    val jitterMs: Int,
    val packetLossPct: Int,
    val samples: List<Int>,
    val method: String = "icmp"
)

/**
 * Gecikme ve jitter olcumu.
 *
 * Oncelik sirasi:
 *  1) /system/bin/ping (gercek ICMP)
 *  2) TCP baglanti gecikmesi (hedef port)
 *
 * InetAddress.isReachable KULLANILMAZ: Android'de ICMP izni yoksa TCP echo (port 7)
 * denedigi icin neredeyse her zaman basarisiz olur ve "%100 paket kaybi" gibi
 * yaniltici sonuc uretir.
 */
object PingMonitor {

    private val timeRegex = Regex("""time[=<]([0-9]+(?:\.[0-9]+)?)\s*ms""")

    suspend fun measureBurst(host: String, port: Int = 443, count: Int = 5): PingStats =
        withContext(Dispatchers.IO) {
            val safeHost = host.trim()
            if (safeHost.isEmpty()) return@withContext unavailable()

            val icmpRtts = runSystemPing(safeHost, count)
            if (icmpRtts.isNotEmpty()) {
                return@withContext buildStats(icmpRtts, count, "icmp")
            }

            val tcpRtts = runTcpProbe(safeHost, port, count)
            if (tcpRtts.isNotEmpty()) {
                return@withContext buildStats(tcpRtts, count, "tcp")
            }

            unavailable()
        }

    private fun unavailable() = PingStats(-1, -1, -1, -1, emptyList(), "none")

    private fun runSystemPing(host: String, count: Int): List<Int> {
        var process: Process? = null
        return runCatching {
            // Komut enjeksiyonunu engelle: yalnizca guvenli karakterler
            val sanitizedHost = host.replace(Regex("[^a-zA-Z0-9.:\\-]"), "")
            if (sanitizedHost.isBlank()) return emptyList()

            process = ProcessBuilder(
                "/system/bin/ping", "-c", count.toString(), "-W", "1", sanitizedHost
            ).redirectErrorStream(true).start()

            val finished = process!!.waitFor((count + 2).toLong(), TimeUnit.SECONDS)
            if (!finished) {
                process!!.destroyForcibly()
                return emptyList()
            }

            val output = process!!.inputStream.bufferedReader().use { it.readText() }
            timeRegex.findAll(output)
                .mapNotNull { it.groupValues.getOrNull(1)?.toFloatOrNull()?.toInt()?.coerceAtLeast(1) }
                .toList()
        }.getOrElse {
            process?.destroyForcibly()
            emptyList()
        }
    }

    private fun runTcpProbe(host: String, port: Int, count: Int): List<Int> {
        val safePort = port.coerceIn(1, 65535)
        val rtts = mutableListOf<Int>()
        repeat(count) {
            val start = System.nanoTime()
            val ok = runCatching {
                Socket().use { it.connect(InetSocketAddress(host, safePort), 1500) }
                true
            }.getOrDefault(false)
            if (ok) {
                rtts += ((System.nanoTime() - start) / 1_000_000).toInt().coerceAtLeast(1)
            }
        }
        return rtts
    }

    private fun buildStats(rtts: List<Int>, totalExpected: Int, method: String): PingStats {
        val avg = rtts.average().toInt()
        val jitter = if (rtts.size > 1) {
            rtts.zipWithNext { a, b -> abs(a - b) }.average().toInt()
        } else 0
        val loss = ((totalExpected - rtts.size).coerceAtLeast(0) * 100) / totalExpected.coerceAtLeast(1)
        return PingStats(
            currentMs = rtts.last(),
            avgMs = avg,
            jitterMs = jitter,
            packetLossPct = loss,
            samples = rtts,
            method = method
        )
    }
}
