package com.lumni.vpn

import org.json.JSONArray

data class ServerLocation(
    val id: String,
    val flag: String,
    val country: String,
    val city: String,
    val tag: String,
    val defaultPort: Int = 51810,
    val isFree: Boolean = false,
    val isComingSoon: Boolean = false,
    val pingMs: Int = 28,
    val features: List<String> = emptyList()
)

object ServerLocations {

    private val builtIn = listOf(
        ServerLocation("de-fra", "DE", "Almanya", "Frankfurt", "28 ms", 51810, isFree = true, isComingSoon = false, pingMs = 28, features = listOf("Tümü", "P2P", "Gizlilik")),
        ServerLocation("tr-ist", "TR", "Türkiye", "İstanbul", "Çok Yakında", 51810, isFree = false, isComingSoon = true, pingMs = 18, features = listOf("Tümü", "Double VPN")),
        ServerLocation("nl-ams", "NL", "Hollanda", "Amsterdam", "Çok Yakında", 51810, isFree = false, isComingSoon = true, pingMs = 34, features = listOf("Tümü", "Double VPN", "P2P")),
        ServerLocation("ch-zrh", "CH", "İsviçre", "Zürih", "Çok Yakında", 51810, isFree = false, isComingSoon = true, pingMs = 39, features = listOf("Tümü", "Double VPN", "Gizlilik")),
        ServerLocation("uk-lon", "GB", "Birleşik Krallık", "Londra", "Çok Yakında", 51810, isFree = false, isComingSoon = true, pingMs = 42, features = listOf("Tümü", "P2P")),
        ServerLocation("us-nyc", "US", "ABD", "New York", "Çok Yakında", 51810, isFree = false, isComingSoon = true, pingMs = 95, features = listOf("Tümü", "Double VPN")),
        ServerLocation("fr-par", "FR", "Fransa", "Paris", "Çok Yakında", 51810, isFree = false, isComingSoon = true, pingMs = 44, features = listOf("Tümü", "Gizlilik")),
        ServerLocation("jp-tyo", "JP", "Japonya", "Tokyo", "Çok Yakında", 51810, isFree = false, isComingSoon = true, pingMs = 148, features = listOf("Tümü", "P2P")),
        ServerLocation("sg-sin", "SG", "Singapur", "Singapur", "Çok Yakında", 51810, isFree = false, isComingSoon = true, pingMs = 132, features = listOf("Tümü", "Gizlilik")),
        ServerLocation("ca-tor", "CA", "Kanada", "Toronto", "Çok Yakında", 51810, isFree = false, isComingSoon = true, pingMs = 102, features = listOf("Tümü", "P2P"))
    )

    @Volatile
    private var remote: List<ServerLocation>? = null

    val all: List<ServerLocation>
        get() = remote ?: builtIn

    fun findById(id: String?): ServerLocation =
        all.firstOrNull { it.id == id } ?: all.first()

    fun applyRemoteJson(json: String?): Boolean {
        if (json.isNullOrBlank()) return false
        return runCatching {
            val arr = JSONArray(json)
            val parsed = mutableListOf<ServerLocation>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id").trim()
                val city = o.optString("city").trim()
                val country = o.optString("country").trim()
                if (id.isEmpty() || city.isEmpty() || country.isEmpty()) continue
                if (!id.matches(Regex("^[a-z0-9\\-]{2,24}$"))) continue
                parsed += ServerLocation(
                    id = id,
                    flag = o.optString("flag", id.take(2).uppercase()),
                    country = country,
                    city = city,
                    tag = o.optString("tag", ""),
                    defaultPort = o.optInt("port", 51810).coerceIn(1, 65535),
                    isFree = o.optBoolean("isFree", id == "de-fra"),
                    isComingSoon = o.optBoolean("isComingSoon", id != "de-fra"),
                    pingMs = o.optInt("pingMs", 35)
                )
            }
            if (parsed.isEmpty()) return false
            remote = parsed
            true
        }.getOrDefault(false)
    }

    fun resetToBuiltIn() {
        remote = null
    }
}
