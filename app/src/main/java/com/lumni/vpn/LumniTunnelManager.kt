package com.lumni.vpn

import android.content.ComponentName
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.service.quicksettings.TileService
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import com.wireguard.android.backend.GoBackend
import com.wireguard.android.backend.Statistics
import com.wireguard.android.backend.Tunnel
import com.wireguard.config.Config

enum class DnsProfile(val id: String, val label: String, val servers: String, val protectionSummary: String) {
    CLOUDFLARE("cloudflare", "Cloudflare (Hızlı)", "1.1.1.1, 1.0.0.1", "Standart yüksek hızlı DNS (filtreleme kapalı)"),
    ADGUARD("adguard", "AdGuard (Reklam & İzleyici)", "94.140.14.14, 94.140.15.15", "Reklam, izleyici ve zararlı alan adı engelleme"),
    QUAD9("quad9", "Quad9 (Güvenlik & Malware)", "9.9.9.9, 149.112.112.112", "Zararlı yazılım ve oltalama (phishing) koruması");

    companion object {
        fun fromId(id: String?): DnsProfile = entries.firstOrNull { it.id == id } ?: CLOUDFLARE
    }
}

/**
 * Lumni VPN tunel yoneticisi (Singleton).
 *
 * - .conf on dogrulama (Tumce bazli, satir enjeksiyonuna kapali)
 * - Yalnizca fiziksel ag degisiminde tunel yenileme (VPN self-loop engelli)
 * - DNS, IPv6 sizinti engelleme, MTU ve Split Tunneling
 * - Kill Switch, Oyun Modu ayarini EZMEZ; yalnizca IPv6 kilidini zorunlu kilar
 */
class LumniTunnelManager private constructor(context: Context) {

    companion object {
        private const val TAG = "LumniTunnel"
        const val TUNNEL_NAME = "lumni_wg"
        const val DEFAULT_GAME_PACKAGE = "com.roblox.client"

        /** WireGuard Base64 anahtari: 44 karakter, sonu '='. */
        private val KEY_REGEX = Regex("^[A-Za-z0-9+/]{43}=$")
        /** Paket adi: en az iki nokta iceren gecerli Android paket adi. */
        private val PACKAGE_REGEX = Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z0-9_]+)+$")
        /** Host: harf, rakam, nokta, tire. */
        private val HOST_REGEX = Regex("^[a-zA-Z0-9.\\-]{1,253}$")

        @Volatile
        private var instance: LumniTunnelManager? = null

        fun getInstance(context: Context): LumniTunnelManager {
            return instance ?: synchronized(this) {
                instance ?: LumniTunnelManager(context.applicationContext).also { instance = it }
            }
        }
    }

    private val appContext = context.applicationContext
    private val backend = GoBackend(appContext)
    private val tunnelMutex = Mutex()
    private val connectivityManager =
        appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    private val _state = MutableStateFlow(Tunnel.State.DOWN)
    val state: StateFlow<Tunnel.State> = _state

    private val _networkChangedEvent = MutableStateFlow(0L)
    val networkChangedEvent: StateFlow<Long> = _networkChangedEvent

    private val _networkLostEvent = MutableStateFlow(0L)
    val networkLostEvent: StateFlow<Long> = _networkLostEvent

    private val _isInternetAvailable = MutableStateFlow(true)
    val isInternetAvailable: StateFlow<Boolean> = _isInternetAvailable

    @Volatile
    private var lastPhysicalNetworkHandle: Long? = null

    private val activeTunnel = object : Tunnel {
        override fun getName(): String = TUNNEL_NAME

        override fun onStateChange(newState: Tunnel.State) {
            _state.value = newState
            refreshInternetState()
            runCatching {
                TileService.requestListeningState(
                    appContext,
                    ComponentName(appContext, LumniTileService::class.java)
                )
            }
        }
    }

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            _isInternetAvailable.value = true
            val handle = network.networkHandle
            val prev = lastPhysicalNetworkHandle
            lastPhysicalNetworkHandle = handle
            if (prev != null && prev != handle && _state.value == Tunnel.State.UP) {
                _networkChangedEvent.value = System.currentTimeMillis()
            }
        }

        override fun onLost(network: Network) {
            refreshInternetState()
            if (_state.value == Tunnel.State.UP) {
                _networkLostEvent.value = System.currentTimeMillis()
            }
        }
    }

    init {
        runCatching {
            // NET_CAPABILITY_NOT_VPN sayesinde VPN kendi kendini tetiklemez
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                .build()
            connectivityManager.registerNetworkCallback(request, networkCallback)
        }.onFailure { Log.e(TAG, "Ag callback kaydedilemedi", it) }
    }

    /** Callback'i serbest birakir (uygulama kapanisi / test temizligi). */
    fun shutdown() {
        runCatching { connectivityManager.unregisterNetworkCallback(networkCallback) }
    }

    /**
     * Aktif agin gercekten internet erisimi saglayip saglamadigini olcer
     * ve _isInternetAvailable akisini TUTARLI sekilde gunceller.
     */
    fun checkInternetNow(): Boolean {
        val ok = try {
            val net = connectivityManager.activeNetwork
            val caps = if (net != null) connectivityManager.getNetworkCapabilities(net) else null
            caps != null &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        } catch (t: Throwable) {
            false
        }
        _isInternetAvailable.value = ok
        return ok
    }

    private fun refreshInternetState() {
        checkInternetNow()
    }

    // ------------------------------------------------------------------
    // .conf dogrulama
    // ------------------------------------------------------------------

    /**
     * WireGuard .conf dosyasini dogrular.
     * @return hata mesaji veya gecerliyse null.
     */
    fun validateConfig(rawConfig: String): String? {
        if (rawConfig.isBlank()) return "Yapılandırma (.conf) boş."

        // Kontrol karakterlerini (NUL, CR) reddet
        if (rawConfig.any { it == '\u0000' }) return "Yapılandırma geçersiz karakter içeriyor."

        val lines = rawConfig.lines().map { it.trim() }
        if (lines.none { it.equals("[Interface]", true) }) return ".conf içinde [Interface] bölümü eksik."
        if (lines.none { it.equals("[Peer]", true) }) return ".conf içinde [Peer] bölümü eksik."

        fun valueOf(key: String, fromLine: Int = 0): String? =
            lines.drop(fromLine).firstOrNull { l ->
                l.substringBefore("=").trim().equals(key, true) && l.contains("=")
            }?.substringAfter("=")?.trim()

        // --- [Interface] ---
        val ifaceIdx = lines.indexOfFirst { it.equals("[Interface]", true) }
        val peerIdx = lines.indexOfFirst { it.equals("[Peer]", true) }

        val privKey = valueOf("PrivateKey", ifaceIdx) ?: ""
        if (!KEY_REGEX.matches(privKey)) {
            return "Geçerli bir WireGuard PrivateKey (44 karakter Base64) girilmemiş."
        }

        val addr = valueOf("Address", ifaceIdx) ?: ""
        if (addr.isBlank()) return ".conf içinde [Interface] Address satırı eksik."
        if (!isValidCidrList(addr)) return "Address satırı geçersiz (örnek: 10.66.0.2/32)."

        valueOf("DNS", ifaceIdx)?.let { dns ->
            if (dns.isNotBlank() && !isValidIpList(dns)) return "DNS satırı geçersiz IP adresi içeriyor."
        }
        valueOf("MTU", ifaceIdx)?.let { mtu ->
            val v = mtu.toIntOrNull()
            if (v == null || v !in 576..1500) return "MTU 576-1500 aralığında olmalıdır."
        }

        // --- [Peer] ---
        val pubKey = valueOf("PublicKey", peerIdx) ?: ""
        if (!KEY_REGEX.matches(pubKey)) {
            return "Geçerli bir WireGuard PublicKey (44 karakter Base64) girilmemiş."
        }
        if (privKey == pubKey) return "PrivateKey ve PublicKey aynı olamaz."

        valueOf("PresharedKey", peerIdx)?.let { psk ->
            if (psk.isNotBlank() && !KEY_REGEX.matches(psk)) return "PresharedKey geçersiz."
        }

        val endpoint = valueOf("Endpoint", peerIdx) ?: ""
        if (endpoint.isBlank()) return ".conf içinde [Peer] Endpoint satırı eksik."
        val (epHost, epPort) = splitEndpoint(endpoint)
            ?: return "Endpoint biçimi geçersiz (örnek: vpn.ornek.com:51810)."
        if (epPort !in 1..65535) return "Endpoint portu 1-65535 aralığında olmalıdır."
        if (!HOST_REGEX.matches(epHost) && !isIpLiteral(epHost)) {
            return "Endpoint ana bilgisayar adı geçersiz."
        }
        val lowerHost = epHost.lowercase()
        if (lowerHost == "localhost" || lowerHost == "0.0.0.0" || lowerHost == "::" ||
            lowerHost.startsWith("127.") || lowerHost.startsWith("169.254.") ||
            lowerHost.startsWith("10.") || lowerHost.startsWith("192.168.") ||
            isPrivate172(lowerHost)
        ) {
            return "Endpoint genel (public) bir adres olmalıdır; yerel/özel adres kullanılamaz."
        }

        valueOf("AllowedIPs", peerIdx)?.let { allowed ->
            if (allowed.isNotBlank() && !isValidCidrList(allowed)) return "AllowedIPs satırı geçersiz."
        }

        // --- Komut calistiran satirlar yasak ---
        val forbidden = listOf("PreUp", "PostUp", "PreDown", "PostDown")
        if (lines.any { l -> forbidden.any { l.substringBefore("=").trim().equals(it, true) } }) {
            return "Güvenlik politikası: .conf dosyasında komut çalıştıran (PreUp/PostUp) satırlara izin verilmez."
        }

        // --- Interface altinda uygulama kisitlari kabul edilmez (biz yonetiyoruz) ---
        val appKeys = listOf("IncludedApplications", "ExcludedApplications")
        if (lines.any { l -> appKeys.any { l.substringBefore("=").trim().equals(it, true) } }) {
            Log.w(TAG, ".conf icindeki uygulama kisitlari yok sayilacak.")
        }

        return null
    }

    private fun isPrivate172(host: String): Boolean {
        if (!host.startsWith("172.")) return false
        val second = host.split(".").getOrNull(1)?.toIntOrNull() ?: return false
        return second in 16..31
    }

    private fun isIpLiteral(host: String): Boolean =
        host.matches(Regex("^[0-9.]{7,15}$")) || host.contains(":")

    private fun isValidIpList(value: String): Boolean =
        value.split(",").map { it.trim() }.filter { it.isNotEmpty() }.all { isIpLiteral(it) }

    private fun isValidCidrList(value: String): Boolean =
        value.split(",").map { it.trim() }.filter { it.isNotEmpty() }.all { cidr ->
            val body = cidr.substringBefore("/")
            val prefix = cidr.substringAfter("/", "")
            isIpLiteral(body) && (prefix.isEmpty() || prefix.toIntOrNull()?.let { it in 0..128 } == true)
        }

    /**
     * Endpoint degerini (host, port) olarak ayirir.
     * IPv6: [2001:db8::1]:51810 | IPv4/host: vpn.ornek.com:51810 | portsuz: vpn.ornek.com
     */
    fun splitEndpoint(value: String): Pair<String, Int>? {
        val v = value.trim()
        if (v.isEmpty()) return null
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
                if (host.isEmpty()) null else host to port
            }
            v.contains(":") -> null // kapsayicisiz IPv6 -> belirsiz, reddet
            else -> v to 51810
        }
    }

    // ------------------------------------------------------------------
    // BaglantI
    // ------------------------------------------------------------------

    suspend fun connect(
        rawConfig: String,
        gameModeEnabled: Boolean,
        targetPackagesCsv: String,
        mtu: Int,
        dnsProfile: DnsProfile = DnsProfile.CLOUDFLARE,
        blockIpv6Leak: Boolean = true,
        portOverride: Int? = null,
        killSwitchEnabled: Boolean = false
    ): Result<Unit> = withContext(Dispatchers.IO) {
        tunnelMutex.withLock {
            runCatching {
                val validationError = validateConfig(rawConfig)
                if (validationError != null) throw IllegalArgumentException(validationError)

                if (_state.value == Tunnel.State.UP) {
                    runCatching { backend.setState(activeTunnel, Tunnel.State.DOWN, null) }
                }

                val safeMtu = mtu.coerceIn(576, 1500)
                val safePort = portOverride?.takeIf { it in 1..65535 }

                // Kill Switch yalnizca IPv6 kilidini zorunlu kilar; Oyun Modu ayari KORUNUR.
                val effectiveBlockIpv6 = if (killSwitchEnabled) true else blockIpv6Leak

                val prepared = prepareConfig(
                    rawConfig = rawConfig,
                    gameModeEnabled = gameModeEnabled,
                    targetPackagesCsv = targetPackagesCsv,
                    mtu = safeMtu,
                    dnsProfile = dnsProfile,
                    blockIpv6Leak = effectiveBlockIpv6,
                    portOverride = safePort
                )
                val parsed = Config.parse(prepared.byteInputStream())
                try {
                    backend.setState(activeTunnel, Tunnel.State.UP, parsed)
                } catch (e: Exception) {
                    if (e.javaClass.simpleName == "BackgroundServiceStartNotAllowedException") {
                        throw IllegalStateException(
                            "Android arka plan kısıtlaması nedeniyle VPN başlatılamadı. Uygulamayı açıp bağlanın.",
                            e
                        )
                    }
                    throw e
                }
                Unit
            }
        }
    }

    suspend fun disconnect(): Result<Unit> = withContext(Dispatchers.IO) {
        tunnelMutex.withLock {
            runCatching {
                backend.setState(activeTunnel, Tunnel.State.DOWN, null)
                Unit
            }
        }
    }

    suspend fun getStatistics(): Statistics? = withContext(Dispatchers.IO) {
        runCatching { backend.getStatistics(activeTunnel) }.getOrNull()
    }

    // ------------------------------------------------------------------
    // .conf hazirlama
    // ------------------------------------------------------------------

    private fun prepareConfig(
        rawConfig: String,
        gameModeEnabled: Boolean,
        targetPackagesCsv: String,
        mtu: Int,
        dnsProfile: DnsProfile,
        blockIpv6Leak: Boolean,
        portOverride: Int?
    ): String {
        val managedKeys = setOf(
            "includedapplications", "excludedapplications", "mtu", "dns",
            "jc", "jmin", "jmax", "s1", "s2", "h1", "h2", "h3", "h4"
        )

        val cleaned = rawConfig.lines()
            .filterNot { line ->
                val key = line.substringBefore("=").trim().lowercase()
                key in managedKeys
            }
            .map { line ->
                val key = line.substringBefore("=").trim().lowercase()
                when {
                    key == "allowedips" ->
                        if (blockIpv6Leak) "AllowedIPs = 0.0.0.0/0, ::/0" else "AllowedIPs = 0.0.0.0/0"

                    portOverride != null && key == "endpoint" -> {
                        val host = splitEndpoint(line.substringAfter("=").trim())?.first
                        if (host == null) line else {
                            // IPv6 kapsayicisi korunur
                            if (host.contains(":")) "Endpoint = [$host]:$portOverride"
                            else "Endpoint = $host:$portOverride"
                        }
                    }
                    else -> line
                }
            }
            .toMutableList()

        val interfaceIdx = cleaned.indexOfFirst { it.trim().equals("[Interface]", true) }
        if (interfaceIdx != -1) {
            cleaned.add(interfaceIdx + 1, "DNS = ${dnsProfile.servers}")
            cleaned.add(interfaceIdx + 2, "MTU = $mtu")

            val packages = targetPackagesCsv
                .split(",")
                .map { it.trim() }
                .filter { it.isNotEmpty() && it != appContext.packageName && PACKAGE_REGEX.matches(it) }
                .distinct()
                .joinToString(", ")

            if (gameModeEnabled && packages.isNotEmpty()) {
                cleaned.add(interfaceIdx + 3, "IncludedApplications = $packages")
            }
        }

        val peerIdx = cleaned.indexOfFirst { it.trim().equals("[Peer]", true) }
        if (peerIdx != -1) {
            val peerBlock = cleaned.drop(peerIdx)
            if (peerBlock.none { it.substringBefore("=").trim().equals("AllowedIPs", true) }) {
                cleaned.add(peerIdx + 1, if (blockIpv6Leak) "AllowedIPs = 0.0.0.0/0, ::/0" else "AllowedIPs = 0.0.0.0/0")
            }
            if (peerBlock.none { it.substringBefore("=").trim().equals("PersistentKeepalive", true) }) {
                cleaned.add("PersistentKeepalive = 25")
            }
        }

        return cleaned.joinToString("\n")
    }
}
