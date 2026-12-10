package com.lumni.vpn

import javax.net.ssl.HttpsURLConnection
import java.net.URL
import org.json.JSONObject
import com.wireguard.crypto.KeyPair
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.horizontalScroll
import android.content.SharedPreferences
import android.content.Context
import android.Manifest
import android.app.Activity
import android.net.Uri
import android.widget.VideoView
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.wireguard.android.backend.GoBackend
import com.wireguard.android.backend.Tunnel
import kotlin.math.sin

class MainActivity : ComponentActivity() {

    private lateinit var tunnelManager: LumniTunnelManager
    private var pendingConnectAction: (() -> Unit)? = null

    private val vpnPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            pendingConnectAction?.invoke()
        }
        pendingConnectAction = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tunnelManager = LumniTunnelManager.getInstance(this)

        setContent {
            LumniIntraDarkApp(
                tunnelManager = tunnelManager,
                requestVpnPermissionAndRun = { action ->
                    val intent = GoBackend.VpnService.prepare(this)
                    if (intent != null) {
                        pendingConnectAction = action
                        vpnPermissionLauncher.launch(intent)
                    } else {
                        action()
                    }
                }
            )
        }
    }
}

private enum class LumniView { HOME, SERVERS, PROFILES, SETTINGS }

/**
 * .conf icindeki Endpoint satirini (host, port) olarak ayirir.
 * Ayristirma mantigi tek yerde tutulur: LumniTunnelManager.splitEndpoint
 */
private fun extractEndpointHostPort(rawConfig: String): Pair<String, Int>? {
    val line = rawConfig.lines().firstOrNull {
        it.trim().startsWith("Endpoint", ignoreCase = true) && it.contains("=")
    } ?: return null

    val value = line.substringAfter("=").trim()
    if (value.isBlank()) return null

    val v = value
    return when {
        v.startsWith("[") -> {
            val close = v.indexOf(']')
            if (close <= 1) return null
            val host = v.substring(1, close)
            val rest = v.substring(close + 1)
            val port = when {
                rest.isEmpty() -> 51810
                rest.startsWith(":") -> rest.drop(1).toIntOrNull() ?: return null
                else -> return null
            }
            host to port
        }
        v.count { it == ':' } == 1 -> {
            val host = v.substringBeforeLast(":").trim()
            val port = v.substringAfterLast(":").toIntOrNull() ?: return null
            if (host.isBlank()) null else host to port
        }
        v.contains(":") -> null
        else -> v to 51810
    }
}

@Composable
fun LumniIntraDarkApp(
    tunnelManager: LumniTunnelManager,
    requestVpnPermissionAndRun: (() -> Unit) -> Unit
) {
    val context = LocalContext.current
    val prefs = remember { SecurePrefs.get(context) }
    var showSplash by remember { mutableStateOf(true) }
    var showWelcome by remember { mutableStateOf(true) }
    var showPromoOffer by remember { mutableStateOf(false) }
    var selectedPromoPlan by remember { mutableStateOf("pro") }
    LaunchedEffect(Unit) {
        delay(1600)
        showSplash = false
    }

    if (showSplash) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF16161B)),
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier.fillMaxSize().padding(bottom = 56.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Spacer(Modifier.height(1.dp))
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    androidx.compose.foundation.Image(
                        painter = painterResource(id = R.drawable.ic_lumni_shield),
                        contentDescription = "Lumni VPN Logo",
                        modifier = Modifier
                            .size(104.dp)
                            .clip(RoundedCornerShape(26.dp))
                    )
                    Spacer(Modifier.height(14.dp))
                    Text(
                        "Lumni",
                        color = Color.White,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CircularProgressIndicator(
                        color = Color.White,
                        strokeWidth = 2.5.dp,
                        modifier = Modifier.size(26.dp)
                    )
                    Text(
                        "En hızlı sunucular aranıyor...",
                        color = Color(0xFFD4D4D8),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }
        return
    }

    if (showWelcome) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    androidx.compose.ui.graphics.Brush.verticalGradient(
                        listOf(Color(0xFF0E3A4A), Color(0xFF16161B), Color(0xFF16161B))
                    )
                )
                .padding(horizontal = 24.dp, vertical = 32.dp)
        ) {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier.fillMaxWidth().height(210.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.ic_lumni_shield),
                        contentDescription = "Lumni Logo",
                        modifier = Modifier.size(84.dp)
                    )
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Surface(
                        color = Color(0xFF22222B),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text(
                            " Sıfır Kayıt (No-Logs) • WireGuard Şifreli",
                            color = Color(0xFFE4E4E7),
                            fontSize = 12.sp,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                    Spacer(Modifier.height(18.dp))
                    Text(
                        "Lumni VPN hizmetine hoş geldiniz",
                        color = Color.White,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "Bağlantınızı WireGuard ile şifreleyin, düşük ping ve tam gizlilikle özgürce gezinin.",
                        color = Color(0xFFA1A1AA),
                        fontSize = 13.sp
                    )
                    Spacer(Modifier.height(24.dp))
                    Button(
                        onClick = { showWelcome = false; showPromoOffer = true },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF06B6D4)),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth().height(48.dp)
                    ) {
                        Text("Konuk olarak ilerle (Ücretsiz)", color = Color.White, fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.height(10.dp))
                    Button(
                        onClick = {
                            showWelcome = false
                            context.startActivity(Intent(context, AuthActivity::class.java))
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF25252E)),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth().height(48.dp)
                    ) {
                        Text("Oturum aç / Kaydol", color = Color(0xFFF4F4F5), fontWeight = FontWeight.SemiBold)
                    }
                    Spacer(Modifier.height(14.dp))
                    Text(
                        "Bu uygulamayı kullanarak Hüküm ve Koşullarımızı kabul etmiş olursunuz.",
                        color = Color(0xFF71717A),
                        fontSize = 11.sp
                    )
                }
            }
        }
        return
    }

    if (showPromoOffer) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    androidx.compose.ui.graphics.Brush.verticalGradient(
                        listOf(Color(0xFF0D3B4C), Color(0xFF141824), Color(0xFF16161B))
                    )
                )
                .padding(horizontal = 20.dp, vertical = 24.dp)
        ) {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Surface(
                        color = Color(0xFF0E7490),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Image(
                                painter = painterResource(id = R.drawable.ic_lumni_shield),
                                contentDescription = "Lumni Logo",
                                modifier = Modifier.size(32.dp)
                            )
                            Text("+", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Text("Lumni Pro ile tam hıza geçin", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(14.dp))

                    Surface(
                        color = Color(0xFF18181F),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Ücretsiz (30 sn Reklam, 1 Cihaz)  vs  Ücretli (Reklamsız, 2–20 Cihaz)", color = Color(0xFF22D3EE), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            Text("• Reklamsız kesintisiz yüksek hız", color = Color(0xFFE4E4E7), fontSize = 12.sp)
                            Text("• Double VPN + Oyun Modu (Split Tunneling)", color = Color(0xFFE4E4E7), fontSize = 12.sp)
                        }
                    }
                    Spacer(Modifier.height(14.dp))

                    val promoPlans = listOf(
                        Triple("starter", "Başlangıç • 2 Cihaz", "₺199 / ay"),
                        Triple("pro", "Pro (Önerilen) • 5 Cihaz", "₺349 / ay"),
                        Triple("family", "Aile & Ekip • 20 Cihaz", "₺399 / ay")
                    )
                    promoPlans.forEach { (pid, title, price) ->
                        val isSel = selectedPromoPlan == pid
                        Surface(
                            color = if (isSel) Color(0xFF162432) else Color(0xFF1D1D25),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp)
                                .clickable { selectedPromoPlan = pid }
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                Text(price, color = if (isSel) Color(0xFF22D3EE) else Color(0xFFE4E4E7), fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }

                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = {
                            showPromoOffer = false
                            context.startActivity(Intent(context, PlansActivity::class.java))
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF06B6D4)),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth().height(48.dp)
                    ) {
                        Text("Paketi Seç ve Devam Et", color = Color.White, fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.height(6.dp))
                    TextButton(onClick = { showPromoOffer = false }) {
                        Text("Şimdi değil (Ücretsiz devam et)", color = Color(0xFF38BDF8), fontSize = 13.sp)
                    }
                }
            }
        }
        return
    }

    val liveInternet by tunnelManager.isInternetAvailable.collectAsState()
    var hasInternet by remember { mutableStateOf(tunnelManager.checkInternetNow()) }
    var retryAttempts by remember { mutableIntStateOf(0) }
    var manualRetryTs by remember { mutableLongStateOf(0L) }
    var offlineErrorText by remember { mutableStateOf("İnternet bağlantısı bulunamadı. Lumni VPN'i kullanmak için aktif bir internet bağlantısı gereklidir.") }

    // Ag durumu degistiginde ekrani guncelle. Kullanici "Yeniden Dene" derse
    // manualRetryTs degisir ve tekrar degerlendirilir.
    LaunchedEffect(liveInternet, manualRetryTs) {
        val ok = tunnelManager.checkInternetNow()
        hasInternet = ok
        if (!ok) {
            offlineErrorText = "İnternet bağlantısı bulunamadı. Lumni VPN'i kullanmak için aktif bir internet bağlantısı gereklidir."
            runCatching { tunnelManager.disconnect() }
        }
    }

    if (!hasInternet) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF141418))
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF1F1F26), RoundedCornerShape(20.dp))
                    .border(1.dp, Color(0xFFF43F5E), RoundedCornerShape(20.dp))
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text("", fontSize = 42.sp)
                Text(
                    "İnternet Bağlantısı Yok",
                    color = Color.White,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    offlineErrorText,
                    color = Color(0xFFFDA4AF),
                    fontSize = 13.sp,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )
                Button(
                    onClick = {
                        val ok = tunnelManager.checkInternetNow()
                        if (ok) {
                            hasInternet = true
                        } else {
                            offlineErrorText = "İnternet bağlantısı hâlâ yok. Lütfen bağlantınızı kontrol edip tekrar deneyin."
                        }
                        manualRetryTs = System.currentTimeMillis()
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF536DFE))
                ) {
                    Text("Yeniden Dene", color = Color.White, fontWeight = FontWeight.Bold)
                }
            }
        }
        return
    }
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ -> }

    LaunchedEffect(Unit) {
        val act = context as? Activity
        if (act != null) {
            LumniConsentManager.requestConsent(act) { _ ->
                // Onay cozuldukten SONRA reklamlari yukle (npa durumu netlessin).
                LumniAdManager.initAndPreload(context)
            }
        } else {
            // Activity yoksa guvenli taraf: onaysiz (npa) yukleme.
            LumniAdManager.initAndPreload(context)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    var currentView by remember { mutableStateOf(LumniView.HOME) }
    var selectedLocationId by remember {
        mutableStateOf(prefs.getString("selected_location", "de-fra") ?: "de-fra")
    }
    val selectedLocation = remember(selectedLocationId) { ServerLocations.findById(selectedLocationId) }

    var gameMode by remember { mutableStateOf(prefs.getBoolean("game_mode", false)) }
    var blockIpv6 by remember { mutableStateOf(prefs.getBoolean("block_ipv6", true)) }
    var dnsProfile by remember {
        mutableStateOf(DnsProfile.fromId(prefs.getString("dns_profile", "cloudflare")))
    }
    var targetApps by remember {
        mutableStateOf(prefs.getString("target_apps", LumniTunnelManager.DEFAULT_GAME_PACKAGE) ?: LumniTunnelManager.DEFAULT_GAME_PACKAGE)
    }
    var selectedMtu by remember { mutableIntStateOf(prefs.getInt("mtu", 1280)) }
    var selectedPort by remember { mutableIntStateOf(prefs.getInt("vpn_port", 51810)) }
    var autoFailover by remember { mutableStateOf(prefs.getBoolean("auto_failover", true)) }
    var killSwitchEnabled by remember { mutableStateOf(prefs.getBoolean("kill_switch_enabled", false)) }
    var doubleVpnEnabled by remember { mutableStateOf(prefs.getBoolean("double_vpn_enabled", false)) }
    var exitLocationId by remember { mutableStateOf(prefs.getString("double_vpn_exit", "nl-ams") ?: "nl-ams") }
    val serverPings = remember { mutableStateMapOf<String, Int>() }
    var isScanningPings by remember { mutableStateOf(false) }

    var activeConfigText by remember(selectedLocationId) {
        mutableStateOf(
            prefs.getString("config_$selectedLocationId", null)?.takeIf {
                it.isNotBlank() && !it.contains("<") && !it.contains("ornek-sunucu")
            } ?: getOrCreateDefaultConfig(prefs)
        )
    }

    val detectedEndpoint = remember(activeConfigText) { extractEndpointHostPort(activeConfigText) }

    val confFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            }.getOrNull()?.let { importedText ->
                if (importedText.isNotBlank()) {
                    activeConfigText = importedText
                    prefs.edit().putString("config_$selectedLocationId", importedText).apply()
                }
            }
        }
    }

    val tunnelState by tunnelManager.state.collectAsState()
    val isConnected = tunnelState == Tunnel.State.UP
    val networkChangeTs by tunnelManager.networkChangedEvent.collectAsState()
    val networkLostTs by tunnelManager.networkLostEvent.collectAsState()

    var detailsExpanded by remember { mutableStateOf(false) }
    var statusError by remember { mutableStateOf<String?>(null) }
    var vpnDisclosureAccepted by remember { mutableStateOf(prefs.getBoolean("vpn_disclosure_accepted", false)) }
    var showVpnDisclosureDialog by remember { mutableStateOf(false) }
    var showResponsibleUseNotice by remember {
        mutableStateOf(!prefs.getBoolean("responsible_use_ack", false))
    }
    var showAboutDialog by remember { mutableStateOf(false) }
    var showPrivacyPolicyDialog by remember { mutableStateOf(false) }
    var pendingConnectAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var isFreeTier by remember { mutableStateOf(prefs.getBoolean("is_free_tier", true)) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                isFreeTier = prefs.getBoolean("is_free_tier", true)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var showFreeAdDialog by remember { mutableStateOf(false) }
    var adSecondsLeft by remember { mutableIntStateOf(30) }
    var adMuted by remember { mutableStateOf(false) }
    var adIsPhoto by remember { mutableStateOf(false) }
    var adMediaPlayer by remember { mutableStateOf<android.media.MediaPlayer?>(null) }
    DisposableEffect(Unit) {
        onDispose {
            runCatching {
                adMediaPlayer?.stop()
                adMediaPlayer?.release()
            }
            adMediaPlayer = null
        }
    }
    var trafficText by remember { mutableStateOf("0 KB indirildi · 0 KB gönderildi") }
    var blockedAdsCount by remember { mutableIntStateOf(prefs.getInt("dns_blocked_ads", 0)) }
    var blockedTrackersCount by remember { mutableIntStateOf(prefs.getInt("dns_blocked_trackers", 0)) }
    var blockedMalwareCount by remember { mutableIntStateOf(prefs.getInt("dns_blocked_malware", 0)) }
    var protectedQueriesCount by remember { mutableIntStateOf(prefs.getInt("dns_protected_queries", 0)) }
    var lastStats by remember { mutableStateOf<PingStats?>(null) }

    LaunchedEffect(isConnected, dnsProfile) {
        var lastRxBytes = 0L
        while (isActive && isConnected) {
            tunnelManager.getStatistics()?.let { stats ->
                val rx = stats.totalRx()
                trafficText = "${rx / 1024} KB indirildi · ${stats.totalTx() / 1024} KB gönderildi"
                // NOT: Trafik hacminden "engellenen reklam" SAYISI TAHMIN EDILMEZ.
                // Gercek engelleme sayilari yalnizca DNS sunucusundan alinabilir.
                // Burada yalnizca gercek veri kullanimi (RX/TX) gosterilir.
                lastRxBytes = rx
            }
            delay(1500)
        }
    }

    // Wi-Fi <-> Mobil geçişinde aktif tüneli tazele (Kill Switch açıkken tam tüneli koru)
    LaunchedEffect(networkChangeTs) {
        if (networkChangeTs > 0L && isConnected && tunnelManager.validateConfig(activeConfigText) == null) {
            delay(600)
            tunnelManager.connect(activeConfigText, gameMode, targetApps, selectedMtu, dnsProfile, blockIpv6, selectedPort, killSwitchEnabled)
        }
    }

    // Kill Switch: Fiziksel ağ koptuğunda sızıntı uyarısı ve otomatik yeniden kilitleme
    LaunchedEffect(networkLostTs) {
        if (networkLostTs > 0L && killSwitchEnabled && isConnected) {
            statusError = "Kill Switch aktif: Ağ değişimi tespit edildi, tünel yeniden kilitleniyor..."
        }
    }

    // Çalışma zamanı Watchdog: Bağlantı açıkken sunucu düşerse otomatik yedek sunucuya geç
    LaunchedEffect(isConnected, autoFailover, selectedLocationId, selectedPort) {
        if (!isConnected || !autoFailover) return@LaunchedEffect
        var consecutiveFailures = 0
        while (isActive && isConnected && autoFailover) {
            delay(25_000)
            val target = extractEndpointHostPort(activeConfigText)
            if (target != null && target.first != "1.2.3.4" && target.first != "185.124.88.14") {
                if (!tunnelManager.checkInternetNow()) continue
                val stats = PingMonitor.measureBurst(target.first, 443, count = 2)
                if (stats.avgMs < 0) {
                    consecutiveFailures++
                } else {
                    consecutiveFailures = 0
                }
                if (consecutiveFailures >= 2) {
                    val fallbackLoc = ServerLocations.all.firstOrNull { loc ->
                        if (loc.id == selectedLocationId) return@firstOrNull false
                        val cfg = prefs.getString("config_${loc.id}", null)
                        cfg != null && tunnelManager.validateConfig(cfg) == null
                    }
                    if (fallbackLoc != null) {
                        val fbCfg = prefs.getString("config_${fallbackLoc.id}", "") ?: ""
                        selectedLocationId = fallbackLoc.id
                        prefs.edit().putString("selected_location", fallbackLoc.id).apply()
                        activeConfigText = fbCfg
                        tunnelManager.connect(fbCfg, gameMode, targetApps, selectedMtu, dnsProfile, blockIpv6, selectedPort, killSwitchEnabled)
                            .onSuccess { statusError = "Sunucu yanıt vermedi, yedeğe geçildi: ${fallbackLoc.city}" }
                            .onFailure { statusError = it.localizedMessage }
                        break
                    }
                    consecutiveFailures = 0
                }
            }
        }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet(drawerContainerColor = Color(0xFF1A1A1F)) {
                Spacer(Modifier.height(20.dp))
                Text(
                    text = "Lumni",
                    color = Color.White,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp)
                )
                HorizontalDivider(color = Color(0xFF2C2C34))
                Spacer(Modifier.height(8.dp))
                NavigationDrawerItem(
                    label = { Text("Ana Ekran", color = Color.White) },
                    selected = currentView == LumniView.HOME,
                    onClick = {
                        currentView = LumniView.HOME
                        scope.launch { drawerState.close() }
                    },
                    colors = NavigationDrawerItemDefaults.colors(selectedContainerColor = Color(0xFF2B2D3A))
                )
                NavigationDrawerItem(
                    label = {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Hesap (Giriş Yap / Kaydol)", color = Color.White)
                            Text("→", color = Color(0xFF22D3EE), fontWeight = FontWeight.Bold)
                        }
                    },
                    selected = false,
                    onClick = {
                        scope.launch { drawerState.close() }
                        context.startActivity(Intent(context, AuthActivity::class.java))
                    },
                    colors = NavigationDrawerItemDefaults.colors(selectedContainerColor = Color(0xFF2B2D3A))
                )
                NavigationDrawerItem(
                    label = {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Abonelik Planları", color = Color.White)
                            Text("→", color = Color(0xFF22D3EE), fontWeight = FontWeight.Bold)
                        }
                    },
                    selected = false,
                    onClick = {
                        scope.launch { drawerState.close() }
                        context.startActivity(Intent(context, PlansActivity::class.java))
                    },
                    colors = NavigationDrawerItemDefaults.colors(selectedContainerColor = Color(0xFF2B2D3A))
                )
                NavigationDrawerItem(
                    label = {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Ülkeler ve Şehirler (${selectedLocation.city})", color = Color.White)
                            Text("→", color = Color(0xFF22D3EE), fontWeight = FontWeight.Bold)
                        }
                    },
                    selected = currentView == LumniView.SERVERS,
                    onClick = {
                        currentView = LumniView.SERVERS
                        scope.launch { drawerState.close() }
                    },
                    colors = NavigationDrawerItemDefaults.colors(selectedContainerColor = Color(0xFF2B2D3A))
                )
                NavigationDrawerItem(
                    label = {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Ayarlar ve Gizlilik", color = Color.White)
                            Text("→", color = Color(0xFF22D3EE), fontWeight = FontWeight.Bold)
                        }
                    },
                    selected = currentView == LumniView.SETTINGS,
                    onClick = {
                        currentView = LumniView.SETTINGS
                        scope.launch { drawerState.close() }
                    },
                    colors = NavigationDrawerItemDefaults.colors(selectedContainerColor = Color(0xFF2B2D3A))
                )
                Spacer(Modifier.height(6.dp))
                HorizontalDivider(color = Color(0xFF2C2C34))
                Spacer(Modifier.height(6.dp))
                NavigationDrawerItem(
                    label = {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("İnternet Hız Testi", color = Color.White, fontWeight = FontWeight.Medium)
                            Text("→", color = Color(0xFFFF4D6D), fontWeight = FontWeight.Bold)
                        }
                    },
                    selected = false,
                    onClick = {
                        scope.launch { drawerState.close() }
                        val intent = Intent(context, SpeedTestActivity::class.java).apply {
                            putExtra("is_vpn_connected", isConnected)
                            putExtra("server_city", selectedLocation.city)
                        }
                        context.startActivity(intent)
                    },
                    colors = NavigationDrawerItemDefaults.colors(selectedContainerColor = Color(0xFF2B2D3A))
                )
            }
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF1D1D21))
        ) {
            var selectedProfileName by remember {
                mutableStateOf(prefs.getString("selected_profile", "Oyun (Düşük Ping)") ?: "Oyun (Düşük Ping)")
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF16161B))
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.clickable {
                        if (currentView != LumniView.HOME) currentView = LumniView.HOME
                    }
                ) {
                    if (currentView != LumniView.HOME) {
                        Text("←", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    } else {
                        Image(
                            painter = painterResource(id = R.drawable.ic_lumni_shield),
                            contentDescription = "Lumni",
                            modifier = Modifier.size(30.dp).clip(RoundedCornerShape(8.dp))
                        )
                    }
                    Text(
                        text = when (currentView) {
                            LumniView.HOME -> "Lumni"
                            LumniView.SERVERS -> "Ülkeler"
                            LumniView.PROFILES -> "Profiller"
                            LumniView.SETTINGS -> "Ayarlar"
                        },
                        color = Color.White,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Surface(
                        color = if (isConnected) Color(0xFF14532D) else Color(0xFF1E293B),
                        shape = RoundedCornerShape(999.dp)
                    ) {
                        Text(
                            text = if (isConnected) "VPN: Aktif" else "Net: Açık",
                            color = if (isConnected) Color(0xFF4ADE80) else Color(0xFF38BDF8),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
                Surface(
                    color = Color(0xFF23232B),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.clickable { context.startActivity(Intent(context, PlansActivity::class.java)) }
                ) {
                    Text(
                        text = if (isFreeTier) "Ücretsiz" else "Pro",
                        color = if (isFreeTier) Color(0xFFA1A1AA) else Color(0xFF38BDF8),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
            }

            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when (currentView) {
                LumniView.HOME -> IntraDarkHome(
                    isConnected = isConnected,
                    selectedLocation = selectedLocation,
                    dnsProfile = dnsProfile,
                    statusError = statusError,
                    detailsExpanded = detailsExpanded,
                    trafficText = trafficText,
                    blockedAdsCount = blockedAdsCount,
                    blockedTrackersCount = blockedTrackersCount,
                    blockedMalwareCount = blockedMalwareCount,
                    protectedQueriesCount = protectedQueriesCount,
                    onResetDnsStats = {
                        blockedAdsCount = 0
                        blockedTrackersCount = 0
                        blockedMalwareCount = 0
                        protectedQueriesCount = 0
                        prefs.edit()
                            .putInt("dns_blocked_ads", 0)
                            .putInt("dns_blocked_trackers", 0)
                            .putInt("dns_blocked_malware", 0)
                            .putInt("dns_protected_queries", 0)
                            .apply()
                    },
                    lastStats = lastStats,
                    gameMode = gameMode,
                    onToggleDetails = { detailsExpanded = !detailsExpanded },
                    onOpenServers = { currentView = LumniView.SERVERS },
                    onTestPing = {
                        val target = detectedEndpoint
                        if (target != null && target.first != "1.2.3.4" && target.first != "185.124.88.14") {
                            scope.launch { lastStats = PingMonitor.measureBurst(target.first, target.second) }
                        } else {
                            statusError = "Ping testi için önce ${selectedLocation.city} .conf profilini ekleyin."
                        }
                    },
                    onToggleSwitch = { wantConnect ->
                        if (!wantConnect) {
                            scope.launch {
                                tunnelManager.disconnect()
                                    .onSuccess { statusError = null }
                                    .onFailure { statusError = it.localizedMessage }
                            }
                        } else {
                            val activePlan = prefs.getString("active_plan", "free") ?: "free"
                            isFreeTier = prefs.getBoolean("is_free_tier", true) || activePlan == "free" || activePlan.isBlank()
                            val validationError = tunnelManager.validateConfig(activeConfigText)
                            if (validationError != null) {
                                statusError = "${selectedLocation.city}: $validationError"
                                return@IntraDarkHome
                            }
                            val startTunnelAction: () -> Unit = {
                                requestVpnPermissionAndRun {
                                    scope.launch {
                                        statusError = null
                                        val readyConfig = provisionGuestPeerIfNeeded(prefs, activeConfigText)
                                        if (readyConfig != activeConfigText) {
                                            activeConfigText = readyConfig
                                        }
                                        val res = tunnelManager.connect(
                                            rawConfig = readyConfig,
                                            gameModeEnabled = gameMode,
                                            targetPackagesCsv = targetApps,
                                            mtu = selectedMtu,
                                            dnsProfile = dnsProfile,
                                            blockIpv6Leak = blockIpv6,
                                            portOverride = selectedPort,
                                            killSwitchEnabled = killSwitchEnabled
                                        )
                                        if (res.isFailure && autoFailover) {
                                            val fallbackLoc = ServerLocations.all.firstOrNull { loc ->
                                                if (loc.id == selectedLocationId) return@firstOrNull false
                                                val cfg = prefs.getString("config_${loc.id}", null)
                                                cfg != null && tunnelManager.validateConfig(cfg) == null
                                            }
                                            if (fallbackLoc != null) {
                                                val fbCfg = prefs.getString("config_${fallbackLoc.id}", "") ?: ""
                                                selectedLocationId = fallbackLoc.id
                                                prefs.edit().putString("selected_location", fallbackLoc.id).apply()
                                                activeConfigText = fbCfg
                                                tunnelManager.connect(fbCfg, gameMode, targetApps, selectedMtu, dnsProfile, blockIpv6, selectedPort, killSwitchEnabled)
                                                    .onSuccess { statusError = "Yedek sunucuya geçildi: ${fallbackLoc.city}" }
                                                    .onFailure { statusError = it.localizedMessage }
                                            } else {
                                                statusError = res.exceptionOrNull()?.localizedMessage
                                            }
                                        } else {
                                            res.onFailure { statusError = it.localizedMessage }
                                        }
                                    }
                                }
                            }
                            val runWithAdCheck: () -> Unit = {
                                if (isFreeTier) {
                                    LumniAdManager.showRewardedOrFallback(
                                        activity = context as? Activity,
                                        onRewardedComplete = { startTunnelAction() },
                                        onFallbackCountdown = {
                                            pendingConnectAction = startTunnelAction
                                            adSecondsLeft = 30
                                            showFreeAdDialog = true
                                        }
                                    )
                                } else {
                                    startTunnelAction()
                                }
                            }
                            if (vpnDisclosureAccepted) {
                                runWithAdCheck()
                            } else {
                                pendingConnectAction = runWithAdCheck
                                showVpnDisclosureDialog = true
                            }
                        }
                    }
                )

                LumniView.SERVERS -> IntraServersView(
                    selectedLocationId = selectedLocationId,
                    doubleVpnEnabled = doubleVpnEnabled,
                    exitLocationId = exitLocationId,
                    serverPings = serverPings,
                    isScanningPings = isScanningPings,
                    onToggleDoubleVpn = { enabled ->
                        doubleVpnEnabled = enabled
                        prefs.edit().putBoolean("double_vpn_enabled", enabled).apply()
                        if (exitLocationId == selectedLocationId) {
                            val alt = ServerLocations.all.firstOrNull { it.id != selectedLocationId }?.id ?: "nl-ams"
                            exitLocationId = alt
                            prefs.edit().putString("double_vpn_exit", alt).apply()
                        }
                    },
                    onSelectExitLocation = { loc ->
                        exitLocationId = loc.id
                        prefs.edit().putString("double_vpn_exit", loc.id).apply()
                    },
                    onAutoSelectFastest = {
                        if (!isScanningPings) {
                            scope.launch {
                                isScanningPings = true
                                val results = kotlinx.coroutines.coroutineScope {
                                    ServerLocations.all.map { loc ->
                                        async {
                                            val cfg = prefs.getString("config_${loc.id}", null)
                                            val ep = cfg?.let { extractEndpointHostPort(it) }
                                            if (ep != null && tunnelManager.validateConfig(cfg) == null) {
                                                val st = PingMonitor.measureBurst(ep.first, ep.second, count = 2)
                                                loc to st.avgMs
                                            } else {
                                                loc to -1
                                            }
                                        }
                                    }.awaitAll()
                                }
                                var bestLoc: ServerLocation? = null
                                var bestMs = Int.MAX_VALUE
                                results.forEach { (loc, ms) ->
                                    if (ms > 0) {
                                        serverPings[loc.id] = ms
                                        if (ms < bestMs) {
                                            bestMs = ms
                                            bestLoc = loc
                                        }
                                    }
                                }
                                bestLoc?.let { fastest ->
                                    selectedLocationId = fastest.id
                                    prefs.edit().putString("selected_location", fastest.id).apply()
                                    val newConf = prefs.getString("config_${fastest.id}", null)?.takeIf { !it.contains("<") } ?: getOrCreateDefaultConfig(prefs)
                                    activeConfigText = newConf
                                    statusError = "En hızlı sunucu seçildi: ${fastest.city} (${bestMs} ms)"
                                }
                                isScanningPings = false
                            }
                        }
                    },
                    isLocationReady = { id ->
                        val cfg = prefs.getString("config_$id", null)
                        cfg != null && tunnelManager.validateConfig(cfg) == null
                    },
                    onSelectLocation = { loc ->
                        val wasConnected = isConnected
                        selectedLocationId = loc.id
                        prefs.edit().putString("selected_location", loc.id).apply()
                        val newConf = prefs.getString("config_${loc.id}", null)?.takeIf { !it.contains("<") } ?: getOrCreateDefaultConfig(prefs)
                        activeConfigText = newConf
                        statusError = null
                        lastStats = null
                        currentView = LumniView.HOME

                        // VPN açıksa yeni seçilen şehre otomatik geçiş yap
                        if (wasConnected) {
                            scope.launch {
                                tunnelManager.disconnect()
                                if (tunnelManager.validateConfig(newConf) == null) {
                                    tunnelManager.connect(newConf, gameMode, targetApps, selectedMtu, dnsProfile, blockIpv6, selectedPort, killSwitchEnabled)
                                        .onFailure { statusError = it.localizedMessage }
                                } else {
                                    statusError = "${loc.city} profili eksik olduğu için bağlantı durduruldu."
                                }
                            }
                        }
                    }
                )

                LumniView.PROFILES -> IntraProfilesView(
                    selectedProfileName = selectedProfileName,
                    onSelectProfile = { profileName, mtuVal, dnsProf, gameOn ->
                        selectedProfileName = profileName
                        prefs.edit().putString("selected_profile", profileName).apply()
                        selectedMtu = mtuVal
                        prefs.edit().putInt("vpn_mtu", mtuVal).apply()
                        dnsProfile = dnsProf
                        prefs.edit().putString("dns_profile", dnsProf.id).apply()
                        gameMode = gameOn
                        prefs.edit().putBoolean("game_mode", gameOn).apply()
                        currentView = LumniView.HOME
                    }
                )
                LumniView.SETTINGS -> IntraSettingsView(
                    selectedLocation = selectedLocation,
                    detectedEndpoint = detectedEndpoint,
                    gameMode = gameMode,
                    blockIpv6 = blockIpv6,
                    killSwitchEnabled = killSwitchEnabled,
                    dnsProfile = dnsProfile,
                    selectedMtu = selectedMtu,
                    selectedPort = selectedPort,
                    autoFailover = autoFailover,
                    targetApps = targetApps,
                    configText = activeConfigText,
                    onScanQrCode = {
                        val options = GmsBarcodeScannerOptions.Builder()
                            .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
                            .enableAutoZoom()
                            .build()
                        GmsBarcodeScanning.getClient(context, options)
                            .startScan()
                            .addOnSuccessListener { barcode ->
                                val scanned = barcode.rawValue
                                if (!scanned.isNullOrBlank()) {
                                    activeConfigText = scanned
                                    prefs.edit().putString("config_$selectedLocationId", scanned).apply()
                                }
                            }
                    },
                    onImportConfFile = {
                        confFilePicker.launch(arrayOf("text/*", "application/octet-stream", "*/*"))
                    },
                    onToggleGameMode = {
                        gameMode = it
                        prefs.edit().putBoolean("game_mode", it).apply()
                    },
                    onToggleIpv6 = {
                        blockIpv6 = it
                        prefs.edit().putBoolean("block_ipv6", it).apply()
                    },
                    onDnsChange = { profile ->
                        dnsProfile = profile
                        prefs.edit().putString("dns_profile", profile.id).apply()
                    },
                    onToggleKillSwitch = {
                        killSwitchEnabled = it
                        prefs.edit().putBoolean("kill_switch_enabled", it).apply()
                        if (it && !blockIpv6) {
                            blockIpv6 = true
                            prefs.edit().putBoolean("block_ipv6", true).apply()
                        }
                    },
                    onOpenAbout = { showAboutDialog = true },
                    onOpenPrivacyPolicy = { showPrivacyPolicyDialog = true },
                    onWipeLocalData = {
                        scope.launch {
                            runCatching { tunnelManager.disconnect() }
                            prefs.edit().clear().apply()
                            runCatching {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                                    cm.clearPrimaryClip()
                                }
                            }
                            blockedAdsCount = 0
                            blockedTrackersCount = 0
                            blockedMalwareCount = 0
                            protectedQueriesCount = 0
                            killSwitchEnabled = false
                            doubleVpnEnabled = false
                            vpnDisclosureAccepted = false
                            statusError = "Tüm yerel VPN anahtarları, oturum bilgileri ve pano izleri temizlendi."
                        }
                    },
                    onOpenKillSwitchSettings = {
                        runCatching {
                            context.startActivity(Intent(Settings.ACTION_VPN_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }.onFailure {
                            runCatching {
                                context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                            }
                        }
                    },
                    onRequestBatteryExemption = {
                        // Pil optimizasyonu muafiyeti dogrudan ISTENMEZ (Play politikasi); yalnizca ayarlar acilir.
                        // Kullanici yalnizca sistem ayarlarina yonlendirilir.
                        runCatching {
                            context.startActivity(
                                Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }
                    },
                    onToggleAutoFailover = {
                        autoFailover = it
                        prefs.edit().putBoolean("auto_failover", it).apply()
                    },
                    onPortChange = {
                        selectedPort = it
                        prefs.edit().putInt("vpn_port", it).apply()
                    },
                    onMtuChange = {
                        selectedMtu = it
                        prefs.edit().putInt("mtu", it).apply()
                    },
                    onTargetAppsChange = {
                        targetApps = it
                        prefs.edit().putString("target_apps", it).apply()
                    },
                    onConfigChange = { updated ->
                        activeConfigText = updated
                        prefs.edit().putString("config_$selectedLocationId", updated).apply()
                    }
                )
            }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF16161B))
                    .border(1.dp, Color(0xFF272730))
                    .padding(vertical = 8.dp, horizontal = 6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                listOf(
                    LumniView.HOME to "Giriş",
                    LumniView.SERVERS to "Ülkeler",
                    LumniView.PROFILES to "Profiller",
                    LumniView.SETTINGS to "Ayarlar"
                ).forEach { (tab, label) ->
                    val active = currentView == tab
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (active) Color(0xFF272B42) else Color.Transparent)
                            .clickable { currentView = tab }
                            .padding(horizontal = 16.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = label,
                            color = if (active) Color(0xFF8C9EFF) else Color(0xFFA1A1AA),
                            fontSize = 12.sp,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium
                        )
                    }
                }
            }
        }
    }

    LaunchedEffect(showFreeAdDialog) {
        if (showFreeAdDialog) {
            while (adSecondsLeft > 0 && showFreeAdDialog) {
                delay(1000)
                adSecondsLeft -= 1
            }
            if (showFreeAdDialog && adSecondsLeft <= 0) {
                showFreeAdDialog = false
                val action = pendingConnectAction
                pendingConnectAction = null
                action?.invoke()
            }
        }
    }

    if (showFreeAdDialog) {
        AlertDialog(
            onDismissRequest = {
                showFreeAdDialog = false
                pendingConnectAction = null
            },
            containerColor = Color(0xFF1F1F25),
            title = {
                Text("Ücretsiz Sürüm • 30 sn Reklam ($adSecondsLeft sn)", color = Color.White, fontWeight = FontWeight.Bold)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(180.dp)
                            .background(Color(0xFF18181F), shape = RoundedCornerShape(12.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("30 Saniyelik Reklam Alanı", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            Spacer(Modifier.height(6.dp))
                            Text("Yeni reklamınız burada gösterilecek.", color = Color(0xFF94A3B8), fontSize = 12.sp)
                        }
                    }
                    LinearProgressIndicator(
                        progress = { (30 - adSecondsLeft) / 30f },
                        modifier = Modifier.fillMaxWidth(),
                        color = Color(0xFF8C9EFF),
                        trackColor = Color(0xFF2C2C34)
                    )
                    Text(
                        "Kalan süre: $adSecondsLeft saniye • Süre dolduğunda tünel otomatik başlar.",
                        color = Color(0xFFA1A1AA),
                        fontSize = 11.sp
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showFreeAdDialog = false
                    pendingConnectAction = null
                    statusError = "Bağlantı reklam sırasında iptal edildi."
                }) {
                    Text("İptal", color = Color(0xFFA1A1AA))
                }
            }
        )
    }

    if (showResponsibleUseNotice) {
        AlertDialog(
            onDismissRequest = { showResponsibleUseNotice = false },
            containerColor = Color(0xFF1F1F26),
            title = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(" Kullanım Uyarısı", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                    Text(
                        "",
                        color = Color(0xFFA1A1AA),
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .clickable { showResponsibleUseNotice = false }
                            .padding(4.dp)
                    )
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Lütfen kötü amaçla kullanmayın.",
                        color = Color(0xFFFDA4AF),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        "Lumni VPN; halka açık Wi-Fi ağlarında gizliliğinizi korumak, oyun ve bağlantılarda güvenli tünel sağlamak için tasarlanmıştır. İlk kurulumda bilinçli kullanım ve tüm özellikler için Ayarlar › Hakkında sekmesine bakmanız tavsiye edilir.",
                        color = Color(0xFFE4E4E7),
                        fontSize = 13.sp
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showResponsibleUseNotice = false
                    prefs.edit().putBoolean("responsible_use_ack", true).apply()
                    currentView = LumniView.SETTINGS
                    showAboutDialog = true
                }) {
                    Text("Hakkında'ya Bak", color = Color(0xFF536DFE), fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    showResponsibleUseNotice = false
                    prefs.edit().putBoolean("responsible_use_ack", true).apply()
                }) {
                    Text("Kapat", color = Color(0xFFA1A1AA))
                }
            }
        )
    }

    if (showAboutDialog) {
        AlertDialog(
            onDismissRequest = { showAboutDialog = false },
            containerColor = Color(0xFF1F1F26),
            title = { Text("ℹ Lumni VPN Hakkında", color = Color.White, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Ne İçin Kullanılmalı?", color = Color(0xFF22D3EE), fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    Text(
                        "• Halka açık Wi-Fi ağlarında verilerinizi şifrelemek\n• Çevrimiçi gizlilik ve IP koruması sağlamak\n• Oyun ve günlük trafikte güvenli WireGuard tüneli kurmak\n• Yalnızca yasal ve etik amaçlarla kullanmak",
                        color = Color(0xFFE4E4E7),
                        fontSize = 12.sp
                    )
                    Text("Temel Özellikler", color = Color(0xFF22D3EE), fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    Text(
                        "• WireGuard (ChaCha20-256) + Double VPN (Multi-Hop)\n• Kill Switch & Always-On VPN tam tünel koruması\n• DNS Tehdit & Reklam Koruması (AdGuard / Quad9)\n• Oyun Modu (Split Tunneling) ve Dahili Hız Testi",
                        color = Color(0xFFE4E4E7),
                        fontSize = 12.sp
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showAboutDialog = false }) {
                    Text("Anladım", color = Color(0xFF536DFE), fontWeight = FontWeight.Bold)
                }
            }
        )
    }

    if (showPrivacyPolicyDialog) {
        AlertDialog(
            onDismissRequest = { showPrivacyPolicyDialog = false },
            containerColor = Color(0xFF1F1F26),
            title = { Text(" Gizlilik & No-Logs Beyanı", color = Color.White, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "• Trafik içeriği, ziyaret edilen siteler, DNS sorguları ve gerçek IP adresiniz kaydedilmez (No-Logs).\n" +
                        "• WireGuard özel anahtarları Android Keystore (AES256-GCM) ile şifrelenir ve bulut yedeklemeye kapatılır.\n" +
                        "• Giriş/ödeme ekranları FLAG_SECURE ile ekran görüntüsüne karşı korunur.\n" +
                        "• Android VpnService yalnızca cihazınız ile seçili Lumni sunucusu arasında şifreli tünel kurmak için kullanılır.",
                    color = Color(0xFFE4E4E7),
                    fontSize = 12.sp
                )
            },
            confirmButton = {
                TextButton(onClick = { showPrivacyPolicyDialog = false }) {
                    Text("Tamam", color = Color(0xFF536DFE), fontWeight = FontWeight.Bold)
                }
            }
        )
    }

    if (showVpnDisclosureDialog) {
        AlertDialog(
            onDismissRequest = {
                showVpnDisclosureDialog = false
                pendingConnectAction = null
            },
            containerColor = Color(0xFF1F1F25),
            title = {
                Text("VpnService Kullanımı ve Gizlilik Bildirimi", color = Color.White, fontWeight = FontWeight.Bold)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Lumni VPN, cihazınız ile seçtiğiniz uzak Lumni sunucusu arasında uçtan uca şifreli (ChaCha20-256 / WireGuard) bir ağ tüneli kurmak için Android VpnService API\'sini kullanır.",
                        color = Color(0xFFD4D4D8),
                        fontSize = 13.sp
                    )
                    Text(
                        "• Yalnızca temel VPN tüneli işlevi için ağ trafiği şifreli sunucuya yönlendirilir.\n• Tarama geçmişi, DNS sorguları ve oturum içerikleri kaydedilmez.\n• Üçüncü taraf reklam veya gelir amaçlı trafik yönlendirmesi yapılmaz.",
                        color = Color(0xFFA1A1AA),
                        fontSize = 12.sp
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    vpnDisclosureAccepted = true
                    prefs.edit().putBoolean("vpn_disclosure_accepted", true).apply()
                    showVpnDisclosureDialog = false
                    pendingConnectAction?.invoke()
                    pendingConnectAction = null
                }) {
                    Text("Kabul Et ve Bağlan", color = Color(0xFF8C9EFF), fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    showVpnDisclosureDialog = false
                    pendingConnectAction = null
                    statusError = "VPN bağlantısı için VpnService onayı gereklidir."
                }) {
                    Text("Reddet", color = Color(0xFFA1A1AA))
                }
            }
        )
    }
}

@Composable
private fun IntraDarkHome(
    isConnected: Boolean,
    selectedLocation: ServerLocation,
    dnsProfile: DnsProfile,
    statusError: String?,
    detailsExpanded: Boolean,
    trafficText: String,
    blockedAdsCount: Int,
    blockedTrackersCount: Int,
    blockedMalwareCount: Int,
    protectedQueriesCount: Int,
    onResetDnsStats: () -> Unit,
    lastStats: PingStats?,
    gameMode: Boolean,
    onToggleDetails: () -> Unit,
    onOpenServers: () -> Unit,
    onTestPing: () -> Unit,
    onToggleSwitch: (Boolean) -> Unit
) {
    val accentColor by animateColorAsState(
        targetValue = if (isConnected) Color(0xFF22C55E) else Color(0xFFE9407A),
        label = "accentColor"
    )

    val infiniteTransition = rememberInfiniteTransition(label = "wave")
    val wavePhase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 6.28318f,
        animationSpec = infiniteRepeatable(
            animation = tween(1800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "wavePhase"
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            if (isConnected) Color(0xFF0F2E1E) else Color(0xFF2A1422),
                            Color(0xFF1D1D21)
                        )
                    )
                )
                .padding(horizontal = 20.dp, vertical = 18.dp)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    color = if (isConnected) Color(0xFF14532D) else Color(0xFF3B1828),
                    shape = RoundedCornerShape(999.dp)
                ) {
                    Text(
                        text = if (isConnected) "VPN AÇIK" else "KORUNMASIZ",
                        color = if (isConnected) Color(0xFF4ADE80) else Color(0xFFFB7185),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                    )
                }

                Text(
                    text = if (isConnected) "Korunuyorsunuz" else "Korunmuyorsunuz",
                    color = if (isConnected) Color(0xFF22C55E) else Color(0xFFF43F5E),
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Bold
                )

                Text(
                    text = statusError ?: if (isConnected) {
                        "${selectedLocation.country} · ${selectedLocation.city} üzerinden şifreli bağlantı aktif."
                    } else {
                        "Bağlantınız şifrelenmemiş ve ağ takibine açık."
                    },
                    color = Color(0xFFB8B8C2),
                    fontSize = 13.sp
                )

                Spacer(Modifier.height(4.dp))

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF25252D), RoundedCornerShape(16.dp))
                        .border(1.dp, if (isConnected) Color(0xFF22C55E) else Color(0xFF343440), RoundedCornerShape(16.dp))
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Ücretsiz bağlantı", color = Color(0xFFA1A1AA), fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        Text(
                            text = "Sunucu Değiştir →",
                            color = Color(0xFF38BDF8),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.clickable { onOpenServers() }
                        )
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0xFF1C1C23), RoundedCornerShape(12.dp))
                            .clickable { onOpenServers() }
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Surface(color = Color(0xFF2B2B36), shape = RoundedCornerShape(8.dp)) {
                                Text(selectedLocation.flag, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp))
                            }
                            Column {
                                Text("En hızlı Lumni sunucusu", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                Text("${selectedLocation.country} · ${selectedLocation.city} (${dnsProfile.name})", color = Color(0xFFA1A1AA), fontSize = 12.sp)
                            }
                        }
                    }

                    Button(
                        onClick = { onToggleSwitch(!isConnected) },
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isConnected) Color(0xFFDC2626) else Color(0xFF6D5DF6)
                        )
                    ) {
                        Text(
                            text = if (isConnected) "Bağlantıyı Kes" else "Bağlan",
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    if (!isConnected) {
                        Text(
                            text = "Reklam İzle · 30 sn",
                            color = Color(0xFFA1A1AA),
                            fontSize = 11.sp,
                            modifier = Modifier.align(Alignment.CenterHorizontally)
                        )
                    }
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF17171B))
                .clickable { onToggleDetails() }
                .padding(horizontal = 20.dp, vertical = 16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Sistem detayları", color = Color(0xFFE4E4E7), fontSize = 14.sp)
                Text(
                    text = "${selectedLocation.flag} ${selectedLocation.city} · ${dnsProfile.name}",
                    color = Color(0xFFA1A1AA),
                    fontSize = 12.sp
                )
            }

            AnimatedVisibility(visible = detailsExpanded) {
                Column(
                    modifier = Modifier.padding(top = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val pathNote = if (isConnected) {
                            if (gameMode) " (Tünel dışı)" else " (Tünel içi)"
                        } else ""
                        val pingLabel = lastStats?.let {
                            if (it.avgMs > 0) "Ping: ${it.avgMs} ms · Jitter: ${it.jitterMs} ms · Kayıp: %${it.packetLossPct}$pathNote"
                            else "Erişilemedi (ICMP/TCP engelli)"
                        } ?: "Ping: Ölçülmedi"
                        Text(pingLabel, color = Color(0xFFA1A1AA), fontSize = 12.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(
                                "Ölç",
                                color = accentColor,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.clickable { onTestPing() }
                            )
                            Text(
                                "Konum Değiştir",
                                color = accentColor,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.clickable { onOpenServers() }
                            )
                        }
                    }
                    if (isConnected) {
                        Text(trafficText, color = Color(0xFF93C5FD), fontSize = 12.sp)
                    }
                }
            }
        }

        // DNS Tehdit ve Reklam Koruması İstatistik Kartı
        val shieldActive = dnsProfile == DnsProfile.ADGUARD || dnsProfile == DnsProfile.QUAD9
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF23232A), RoundedCornerShape(14.dp))
                .border(1.dp, if (shieldActive) Color(0xFF3F51B5) else Color(0xFF32323A), RoundedCornerShape(14.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Lumni Pro özelliklerini keşfedin", color = Color(0xFFCBD5E1), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(
                    listOf(
                        "Küresel Sunucu Ağı" to "Düşük pingli WireGuard konumları",
                        "Daha Hızlı Gezinin" to "ChaCha20-256 ve optimize MTU hızı",
                        "DNS Kalkanı" to "Reklam, izleyici ve zararlı engelleme",
                        "Double VPN" to "Çift katmanlı şifreleme",
                        "Oyun Modu" to "Split Tunneling ile düşük ping",
                        "20 Cihaza Kadar" to "Tüm cihazlarınız için tek koruma"
                    )
                ) { (title, desc) ->
                    Surface(
                        color = Color(0xFF1F1F27),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.width(150.dp)
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text(title, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(4.dp))
                            Text(desc, color = Color(0xFF94A3B8), fontSize = 11.sp)
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Text("DNS Tehdit & Reklam Koruması", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Text(dnsProfile.label, color = Color(0xFFA1A1AA), fontSize = 11.sp)
                }
                Text(
                    text = if (shieldActive) "Koruma Aktif" else "Filtre Kapalı",
                    color = if (shieldActive) Color(0xFF4ADE80) else Color(0xFFFBBF24),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(
                    "Reklam" to blockedAdsCount.toString(),
                    "İzleyici" to blockedTrackersCount.toString(),
                    "Tehdit" to blockedMalwareCount.toString()
                ).forEach { (label, value) ->
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .background(Color(0xFF1A1A20), RoundedCornerShape(10.dp))
                            .padding(vertical = 10.dp, horizontal = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(value, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        Text(label, color = Color(0xFFA1A1AA), fontSize = 11.sp)
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Korunan Sorgu: $protectedQueriesCount", color = Color(0xFFA1A1AA), fontSize = 11.sp)
                Text(
                    "Sıfırla",
                    color = accentColor,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clickable { onResetDnsStats() }
                )
            }
        }
    }
}

@Composable
private fun IntraServersView(
    selectedLocationId: String,
    doubleVpnEnabled: Boolean,
    exitLocationId: String,
    serverPings: Map<String, Int>,
    isScanningPings: Boolean,
    onToggleDoubleVpn: (Boolean) -> Unit,
    onSelectExitLocation: (ServerLocation) -> Unit,
    onAutoSelectFastest: () -> Unit,
    isLocationReady: (String) -> Boolean,
    onSelectLocation: (ServerLocation) -> Unit
) {
    val context = LocalContext.current
    var searchQuery by remember { mutableStateOf("") }
    var selectedFilter by remember { mutableStateOf("Tümü") }
    var comingSoonNotice by remember { mutableStateOf<String?>(null) }

    val filtered = ServerLocations.all.filter { loc ->
        val matchesSearch = searchQuery.isBlank() ||
            loc.country.contains(searchQuery, ignoreCase = true) ||
            loc.city.contains(searchQuery, ignoreCase = true)
        val matchesFilter = selectedFilter == "Tümü" || loc.features.contains(selectedFilter)
        matchesSearch && matchesFilter
    }
    val freeList = filtered.filter { it.isFree }
    val proList = filtered.filter { !it.isFree }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            placeholder = { Text("Ülke veya şehir ara...", color = Color(0xFF71717A), fontSize = 13.sp) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp)
        )

        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf("Tümü", "Double VPN", "P2P", "Gizlilik").forEach { chip ->
                FilterChip(
                    selected = selectedFilter == chip,
                    onClick = { selectedFilter = chip },
                    label = { Text(chip, fontSize = 12.sp) }
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF1E2235), RoundedCornerShape(14.dp))
                .border(1.dp, Color(0xFF3B4268), RoundedCornerShape(14.dp))
                .clickable { context.startActivity(Intent(context, PlansActivity::class.java)) }
                .padding(14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Lumni Pro ile tüm ülkelere erişin", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Text("Öncelikli hatlar ve reklamsız tam hız.", color = Color(0xFFA1A1AA), fontSize = 12.sp)
            }
            Text("Planlar →", color = Color(0xFF38BDF8), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }

        if (comingSoonNotice != null) {
            Surface(color = Color(0xFF272730), shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = comingSoonNotice!!,
                    color = Color(0xFF38BDF8),
                    fontSize = 12.sp,
                    modifier = Modifier.padding(12.dp)
                )
            }
        }

        if (freeList.isNotEmpty()) {
            Text("ÜCRETSİZ ÜLKELER (${freeList.size})", color = Color(0xFFA1A1AA), fontSize = 11.sp, fontWeight = FontWeight.Bold)
            freeList.forEach { loc ->
                val selected = loc.id == selectedLocationId
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(if (selected) Color(0xFF1B2E25) else Color(0xFF25252B), RoundedCornerShape(12.dp))
                        .border(1.dp, if (selected) Color(0xFF22C55E) else Color(0xFF32323A), RoundedCornerShape(12.dp))
                        .clickable { onSelectLocation(loc) }
                        .padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Surface(color = Color(0xFF1F2937), shape = RoundedCornerShape(8.dp)) {
                            Text(loc.flag, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp))
                        }
                        Column {
                            Text(loc.country, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                            Text("${loc.city} · ${serverPings[loc.id] ?: loc.pingMs} ms", color = Color(0xFF4ADE80), fontSize = 12.sp)
                        }
                    }
                    Surface(color = Color(0xFF14532D), shape = RoundedCornerShape(999.dp)) {
                        Text("Ücretsiz", color = Color(0xFF4ADE80), fontSize = 11.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp))
                    }
                }
            }
        }

        if (proList.isNotEmpty()) {
            Text("PRO ÜLKELERİ (${proList.size})", color = Color(0xFFA1A1AA), fontSize = 11.sp, fontWeight = FontWeight.Bold)
            proList.forEach { loc ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF222228), RoundedCornerShape(12.dp))
                        .border(1.dp, Color(0xFF2E2E36), RoundedCornerShape(12.dp))
                        .clickable { comingSoonNotice = "${loc.country} (${loc.city}) sunucusu çok yakında aktif olacak." }
                        .padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Surface(color = Color(0xFF1F2937), shape = RoundedCornerShape(8.dp)) {
                            Text(loc.flag, color = Color(0xFFA1A1AA), fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp))
                        }
                        Column {
                            Text(loc.country, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                            Text(loc.city, color = Color(0xFFA1A1AA), fontSize = 12.sp)
                        }
                    }
                    Surface(color = Color(0xFF2B2B35), shape = RoundedCornerShape(999.dp)) {
                        Text("Çok Yakında", color = Color(0xFFA1A1AA), fontSize = 11.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun IntraProfilesView(
    selectedProfileName: String,
    onSelectProfile: (String, Int, DnsProfile, Boolean) -> Unit
) {
    val profiles = listOf(
        Triple("Oyun (Düşük Ping)", "En hızlı WireGuard sunucusu · MTU 1280", Triple(1280, DnsProfile.CLOUDFLARE, true)),
        Triple("Yayın Akışı", "Yüksek bant genişliği optimizasyonu · MTU 1420", Triple(1420, DnsProfile.CLOUDFLARE, false)),
        Triple("Sansürü Açma", "En hızlı dış konum · 443/UDP uyumlu", Triple(1280, DnsProfile.ADGUARD, false)),
        Triple("En Yüksek Güvenlik", "AdGuard + Quad9 DNS Kalkanı", Triple(1280, DnsProfile.QUAD9, false)),
        Triple("İş / Geliştirici", "Kararlı tünel · Split Tunneling", Triple(1380, DnsProfile.CLOUDFLARE, true))
    )
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("Tek dokunuşla bağlantı profili seçin (otomatik yapılandırılır):", color = Color(0xFFA1A1AA), fontSize = 12.sp)
        profiles.forEach { (title, desc, cfg) ->
            val active = selectedProfileName == title
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(if (active) Color(0xFF23273D) else Color(0xFF25252B), RoundedCornerShape(12.dp))
                    .border(1.dp, if (active) Color(0xFF6D5DF6) else Color(0xFF32323A), RoundedCornerShape(12.dp))
                    .clickable { onSelectProfile(title, cfg.first, cfg.second, cfg.third) }
                    .padding(16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Text(desc, color = Color(0xFFA1A1AA), fontSize = 12.sp)
                }
                Text(if (active) "Seçili" else "Seç →", color = if (active) Color(0xFF4ADE80) else Color(0xFF8C9EFF), fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun IntraSettingsView(
    selectedLocation: ServerLocation,
    detectedEndpoint: Pair<String, Int>?,
    gameMode: Boolean,
    blockIpv6: Boolean,
    killSwitchEnabled: Boolean,
    dnsProfile: DnsProfile,
    selectedMtu: Int,
    selectedPort: Int,
    autoFailover: Boolean,
    targetApps: String,
    configText: String,
    onScanQrCode: () -> Unit,
    onImportConfFile: () -> Unit,
    onToggleGameMode: (Boolean) -> Unit,
    onToggleIpv6: (Boolean) -> Unit,
    onToggleKillSwitch: (Boolean) -> Unit,
    onDnsChange: (DnsProfile) -> Unit,
    onOpenAbout: () -> Unit,
    onOpenPrivacyPolicy: () -> Unit,
    onWipeLocalData: () -> Unit,
    onOpenKillSwitchSettings: () -> Unit,
    onRequestBatteryExemption: () -> Unit,
    onToggleAutoFailover: (Boolean) -> Unit,
    onPortChange: (Int) -> Unit,
    onMtuChange: (Int) -> Unit,
    onTargetAppsChange: (String) -> Unit,
    onConfigChange: (String) -> Unit
) {
    val context = LocalContext.current
    var showAppPicker by remember { mutableStateOf(false) }

    if (showAppPicker) {
        AppPickerDialog(
            currentCsv = targetApps,
            onDismiss = { showAppPicker = false },
            onConfirm = { newCsv ->
                onTargetAppsChange(newCsv)
                showAppPicker = false
            }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (!SecurePrefs.isHardwareEncrypted) {
            Text(
                "Uyarı: Donanım Keystore şifrelemesi başlatılamadı; profiller geçici modda saklanıyor.",
                color = Color(0xFFFBBF24),
                fontSize = 12.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF332614), RoundedCornerShape(8.dp))
                    .padding(10.dp)
            )
        }
        Text(
            "${selectedLocation.flag} ${selectedLocation.city} Profili",
            color = Color(0xFF8C9EFF),
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(onClick = onScanQrCode, modifier = Modifier.weight(1f)) {
                Text("QR Okut", color = Color(0xFF8C9EFF), fontSize = 12.sp)
            }
            OutlinedButton(onClick = onImportConfFile, modifier = Modifier.weight(1f)) {
                Text("Dosyadan Seç", color = Color(0xFF8C9EFF), fontSize = 12.sp)
            }
        }

        Text(
            text = detectedEndpoint?.let { "Algılanan Ping Hedefi: ${it.first}:${it.second}" }
                ?: "Algılanan Ping Hedefi: Endpoint satırı bulunamadı",
            color = Color(0xFF4ADE80),
            fontSize = 12.sp
        )

        OutlinedTextField(
            value = configText,
            onValueChange = onConfigChange,
            label = { Text("${selectedLocation.city} WireGuard .conf") },
            textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace, fontSize = 11.sp),
            minLines = 7,
            maxLines = 11,
            modifier = Modifier.fillMaxWidth()
        )

        HorizontalDivider(color = Color(0xFF2C2C34))
        Text("Gizlilik Araçları", color = Color(0xFF8C9EFF), fontSize = 13.sp, fontWeight = FontWeight.Bold)

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            DnsProfile.entries.forEach { profile ->
                val selected = profile == dnsProfile
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(if (selected) Color(0xFF272B42) else Color(0xFF25252B), RoundedCornerShape(10.dp))
                        .border(1.dp, if (selected) Color(0xFF536DFE) else Color(0xFF32323A), RoundedCornerShape(10.dp))
                        .clickable { onDnsChange(profile) }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(profile.label, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        Text(profile.servers, color = Color(0xFFA1A1AA), fontSize = 11.sp)
                    }
                    if (selected) Text("", color = Color(0xFF536DFE), fontWeight = FontWeight.Bold)
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("IPv6 Sızıntı Engelleme", color = Color.White, fontSize = 14.sp)
                Text("Tüm IPv6 (::/0) trafiğini tünel içine hapseder", color = Color(0xFFA1A1AA), fontSize = 12.sp)
            }
            Switch(checked = blockIpv6, onCheckedChange = onToggleIpv6)
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF25252B), RoundedCornerShape(12.dp))
                .border(1.dp, if (SecurePrefs.isHardwareEncrypted) Color(0xFF4ADE80) else Color(0xFFFBBF24), RoundedCornerShape(12.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(" Gizlilik & Play Store Koruması", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    if (SecurePrefs.isHardwareEncrypted) "Keystore AES256" else "Yazılım Depolama",
                    color = if (SecurePrefs.isHardwareEncrypted) Color(0xFF4ADE80) else Color(0xFFFBBF24),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            Text(
                "Sıfır kayıt (No-Logs), bulut yedekleme kapalı, FLAG_SECURE ekran koruması ve kişiselleştirilmemiş reklamlar (NPA) aktif.",
                color = Color(0xFFA1A1AA),
                fontSize = 11.sp
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(onClick = onOpenPrivacyPolicy, modifier = Modifier.weight(1f)) {
                    Text("No-Logs Politikası", fontSize = 11.sp)
                }
                OutlinedButton(onClick = onWipeLocalData, modifier = Modifier.weight(1f)) {
                    Text("Verileri Temizle", color = Color(0xFFFDA4AF), fontSize = 11.sp)
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF25252B), RoundedCornerShape(12.dp))
                .border(1.dp, Color(0xFF536DFE), RoundedCornerShape(12.dp))
                .clickable { onOpenAbout() }
                .padding(14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("ℹ Hakkında & Kullanım Rehberi", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Text("VPN'in ne için kullanılması gerektiği ve tüm özellikleri", color = Color(0xFFA1A1AA), fontSize = 11.sp)
            }
            Text("İncele ›", color = Color(0xFF536DFE), fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF25252B), RoundedCornerShape(12.dp))
                .border(1.dp, if (killSwitchEnabled) Color(0xFF536DFE) else Color(0xFF32323A), RoundedCornerShape(12.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Kill Switch (Tünel Kilidi)", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Text("Açıkken tam tünel + IPv6 kilidi zorunlu olur; ağ değişiminde sızıntıyı önler", color = Color(0xFFA1A1AA), fontSize = 11.sp)
                }
                Switch(checked = killSwitchEnabled, onCheckedChange = onToggleKillSwitch)
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF1C1C22), RoundedCornerShape(8.dp))
                    .clickable { onOpenKillSwitchSettings() }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Always-On VPN (Sistem Ayarı)", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    Text("Lumni VPN -> 'Her zaman açık VPN' ve 'VPN olmadan bağlantıları engelle'yi açın", color = Color(0xFFA1A1AA), fontSize = 11.sp)
                }
                Text("Ayarları Aç ›", color = Color(0xFF536DFE), fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF25252B), RoundedCornerShape(10.dp))
                .border(1.dp, Color(0xFF32323A), RoundedCornerShape(10.dp))
                .clickable { onRequestBatteryExemption() }
                .padding(14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Pil Optimizasyonunu Kapat", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                Text("Arka planda oyun sırasında VPN kopmasını önler", color = Color(0xFFA1A1AA), fontSize = 11.sp)
            }
            Text("İzin Ver ›", color = Color(0xFF536DFE), fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }

        HorizontalDivider(color = Color(0xFF2C2C34))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Yalnızca Seçili Uygulamalar", color = Color.White, fontSize = 14.sp)
                Text("Kapalıyken tüm telefon VPN'e bağlanır", color = Color(0xFFA1A1AA), fontSize = 12.sp)
            }
            Switch(checked = gameMode, onCheckedChange = onToggleGameMode)
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Hedef Uygulamalar", color = Color(0xFFA1A1AA), fontSize = 12.sp)
            TextButton(onClick = { showAppPicker = true }) {
                Text("Listeden Seç", color = Color(0xFF8C9EFF), fontSize = 12.sp)
            }
        }

        OutlinedTextField(
            value = targetApps,
            onValueChange = onTargetAppsChange,
            label = { Text("Split Tunnel Paketleri") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Otomatik Yedek Sunucu (Failover)", color = Color.White, fontSize = 14.sp)
                Text("Seçili sunucu düşerse hazır diğer şehre geçer", color = Color(0xFFA1A1AA), fontSize = 12.sp)
            }
            Switch(checked = autoFailover, onCheckedChange = onToggleAutoFailover)
        }

        Text("Bağlantı Portu (DPI Yedekleme)", color = Color(0xFFA1A1AA), fontSize = 12.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(51810 to "51810/UDP (Standart)", 51821 to "51821/UDP (Yedek)").forEach { (port, label) ->
                FilterChip(
                    selected = selectedPort == port,
                    onClick = { onPortChange(port) },
                    label = { Text(label) }
                )
            }
        }

        Text("MTU Profili", color = Color(0xFFA1A1AA), fontSize = 12.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(1280 to "Mobil", 1360 to "Dengeli", 1420 to "Fiber").forEach { (mtu, label) ->
                FilterChip(
                    selected = selectedMtu == mtu,
                    onClick = { onMtuChange(mtu) },
                    label = { Text("$label ($mtu)") }
                )
            }
        }
    }
}

@Composable
private fun AppPickerDialog(
    currentCsv: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    val context = LocalContext.current
    val pm = context.packageManager

    var installedApps by remember { mutableStateOf<List<Pair<String, String>>?>(null) }

    LaunchedEffect(Unit) {
        LumniAdManager.initAndPreload(context)
        installedApps = withContext(Dispatchers.IO) {
            pm.getInstalledApplications(PackageManager.GET_META_DATA)
                .filter { (it.flags and ApplicationInfo.FLAG_SYSTEM) == 0 && it.packageName != context.packageName }
                .map { it.loadLabel(pm).toString() to it.packageName }
                .sortedBy { it.first.lowercase() }
        }
    }

    val selectedSet = remember {
        mutableStateListOf<String>().apply {
            addAll(currentCsv.split(",").map { it.trim() }.filter { it.isNotEmpty() })
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF1F1F25),
        title = { Text("Uygulama Seç", color = Color.White) },
        text = {
            val apps = installedApps
            if (apps == null) {
                Box(modifier = Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = Color(0xFF8C9EFF))
                }
            } else {
            LazyColumn(modifier = Modifier.height(320.dp)) {
                items(apps) { (appName, pkg) ->
                    val checked = selectedSet.contains(pkg)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                if (checked) selectedSet.remove(pkg) else selectedSet.add(pkg)
                            }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = checked,
                            onCheckedChange = { isChecked ->
                                if (isChecked && !selectedSet.contains(pkg)) selectedSet.add(pkg)
                                else if (!isChecked) selectedSet.remove(pkg)
                            }
                        )
                        Column(modifier = Modifier.padding(start = 8.dp)) {
                            Text(appName, color = Color.White, fontSize = 14.sp)
                            Text(pkg, color = Color(0xFFA1A1AA), fontSize = 11.sp)
                        }
                    }
                }
            }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(selectedSet.joinToString(", ")) }) {
                Text("Kaydet", color = Color(0xFF8C9EFF))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("İptal", color = Color(0xFFA1A1AA))
            }
        }
    )
}

private fun getOrCreateDefaultConfig(prefs: SharedPreferences): String {
    val existing = prefs.getString("default_wg_config", null)
    if (!existing.isNullOrBlank() && !existing.contains("<") && !existing.contains("ornek-sunucu")) {
        return existing
    }
    val kp = KeyPair()
    val cfg = """[Interface]
PrivateKey = ${kp.privateKey.toBase64()}
Address = 10.66.0.2/32
DNS = 1.1.1.1, 1.0.0.1
MTU = 1280

[Peer]
PublicKey = wL4Bp3QyR/NjJ2FzaQUMC84k/dwphi+CjyVlc9hcMVk=
Endpoint = 77.216.227.10:51810
AllowedIPs = 0.0.0.0/0, ::/0
PersistentKeepalive = 25"""
    prefs.edit().putString("default_wg_config", cfg).putString("default_wg_pub", kp.publicKey.toBase64()).apply()
    return cfg
}

private suspend fun provisionGuestPeerIfNeeded(prefs: SharedPreferences, rawConfig: String): String =
    withContext(Dispatchers.IO) {
        val privLine = rawConfig.lines().firstOrNull { it.trim().startsWith("PrivateKey", true) && it.contains("=") }
            ?: return@withContext rawConfig
        val privB64 = privLine.substringAfter("=").trim()
        val pubB64 = prefs.getString("default_wg_pub", null)
            ?: return@withContext rawConfig

        if (prefs.getString("provisioned_pub_key", null) == pubB64) {
            return@withContext rawConfig
        }

        val result = runCatching {
            val conn = (URL("${BuildConfig.BACKEND_URL.trimEnd('/')}/api/guest/provision").openConnection() as HttpsURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 6000
                readTimeout = 6000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
            }
            val payload = JSONObject().put("publicKey", pubB64).toString()
            conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode in 200..299) {
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val json = JSONObject(body)
                val assignedIp = json.optString("address", "").trim()
                if (assignedIp.isNotEmpty()) {
                    val updated = rawConfig.lines().joinToString("\n") { line ->
                        if (line.trim().startsWith("Address", true) && line.contains("=")) "Address = $assignedIp" else line
                    }
                    prefs.edit()
                        .putString("provisioned_pub_key", pubB64)
                        .putString("default_wg_config", updated)
                        .apply()
                    updated
                } else rawConfig
            } else rawConfig
        }.getOrDefault(rawConfig)

        result
    }
