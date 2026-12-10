package com.lumni.vpn

/** Android bagimliligi olmayan .conf dogrulayici (uygulama ile ayni kurallar). */
object ConfigValidator {

    private val KEY_REGEX = Regex("^[A-Za-z0-9+/]{43}=$")
    private val HOST_REGEX = Regex("^[a-zA-Z0-9.\\-]{1,253}$")

    fun validate(rawConfig: String): String? {
        if (rawConfig.isBlank()) return "bos"
        if (rawConfig.any { it == '\u0000' }) return "gecersiz karakter"

        val lines = rawConfig.lines().map { it.trim() }
        if (lines.none { it.equals("[Interface]", true) }) return "Interface yok"
        if (lines.none { it.equals("[Peer]", true) }) return "Peer yok"

        val ifaceIdx = lines.indexOfFirst { it.equals("[Interface]", true) }
        val peerIdx = lines.indexOfFirst { it.equals("[Peer]", true) }

        fun valueOf(key: String, from: Int): String? = lines.drop(from)
            .firstOrNull { it.substringBefore("=").trim().equals(key, true) && it.contains("=") }
            ?.substringAfter("=")?.trim()

        val priv = valueOf("PrivateKey", ifaceIdx) ?: ""
        if (!KEY_REGEX.matches(priv)) return "PrivateKey gecersiz"

        val addr = valueOf("Address", ifaceIdx) ?: ""
        if (addr.isBlank()) return "Address yok"
        if (!isValidCidrList(addr)) return "Address gecersiz"

        valueOf("MTU", ifaceIdx)?.let {
            val v = it.toIntOrNull()
            if (v == null || v !in 576..1500) return "MTU gecersiz"
        }

        val pub = valueOf("PublicKey", peerIdx) ?: ""
        if (!KEY_REGEX.matches(pub)) return "PublicKey gecersiz"
        if (priv == pub) return "anahtarlar ayni"

        val endpoint = valueOf("Endpoint", peerIdx) ?: ""
        if (endpoint.isBlank()) return "Endpoint yok"
        val split = EndpointParser.split(endpoint) ?: return "Endpoint bicimi gecersiz"
        val host = split.first.lowercase()
        if (split.second !in 1..65535) return "port gecersiz"
        if (!HOST_REGEX.matches(host) && !host.contains(":")) return "host gecersiz"
        if (host == "localhost" || host == "0.0.0.0" || host == "::" ||
            host.startsWith("127.") || host.startsWith("169.254.") ||
            host.startsWith("10.") || host.startsWith("192.168.") || isPrivate172(host)
        ) return "yerel adres"

        val forbidden = listOf("PreUp", "PostUp", "PreDown", "PostDown")
        if (lines.any { l -> forbidden.any { l.substringBefore("=").trim().equals(it, true) } }) {
            return "komut satiri yasak"
        }
        return null
    }

    private fun isPrivate172(host: String): Boolean {
        if (!host.startsWith("172.")) return false
        val second = host.split(".").getOrNull(1)?.toIntOrNull() ?: return false
        return second in 16..31
    }

    private fun isIpLiteral(s: String) = s.matches(Regex("^[0-9.]{7,15}$")) || s.contains(":")

    private fun isValidCidrList(v: String) = v.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        .all { c ->
            val body = c.substringBefore("/")
            val prefix = c.substringAfter("/", "")
            isIpLiteral(body) && (prefix.isEmpty() || prefix.toIntOrNull()?.let { it in 0..128 } == true)
        }
}
