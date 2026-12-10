package com.lumni.vpn

import org.json.JSONArray

data class ServerLocation(
    val id: String,
    val flag: String,
    val country: String,
    val city: String,
    val tag: String,
    val defaultPort: Int = 51810
)

/**
 * Sunucu listesi. Uygulama acilirken backend'den guncellenebilir
 * (bkz. ServerLocations.refreshFromBackend). Cevrimdisi durumda gomulu liste kullanilir.
 */
object ServerLocations {

    private val builtIn = listOf(
        ServerLocation("de-fra", "\uD83C\uDDE9\uD83C\uDDEA", "Almanya", "Frankfurt", "En Düşük Ping · Önerilen"),
        ServerLocation("de-nue", "\uD83C\uDDE9\uD83C\uDDEA", "Almanya", "Nuremberg", "Düşük Jitter"),
        ServerLocation("nl-ams", "\uD83C\uDDF3\uD83C\uDDF1", "Hollanda", "Amsterdam", "AB Omurga"),
        ServerLocation("uk-lon", "\uD83C\uDDEC\uD83C\uDDE7", "İngiltere", "Londra", "Batı Avrupa"),
        ServerLocation("fi-hel", "\uD83C\uDDEB\uD83C\uDDEE", "Finlandiya", "Helsinki", "Kuzey Avrupa"),
        ServerLocation("us-nyc", "\uD83C\uDDFA\uD83C\uDDF8", "ABD", "New York", "Kuzey Amerika")
    )

    @Volatile
    private var remote: List<ServerLocation>? = null

    val all: List<ServerLocation>
        get() = remote ?: builtIn

    fun findById(id: String?): ServerLocation =
        all.firstOrNull { it.id == id } ?: all.first()

    /**
     * Backend'den sunucu listesini yeniler. Beklenmeyen/gecersiz kayitlar atlanir.
     * Hata durumunda gomulu liste korunur.
     */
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
                    flag = o.optString("flag", "\uD83C\uDF10"),
                    country = country,
                    city = city,
                    tag = o.optString("tag", ""),
                    defaultPort = o.optInt("port", 51810).coerceIn(1, 65535)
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
