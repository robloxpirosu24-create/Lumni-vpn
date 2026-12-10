package com.lumni.vpn

/**
 * Test edilebilir, Android bagimliligi olmayan Endpoint ayristiricisi.
 * Uygulama kodu ile ayni kurallari uygular.
 */
object EndpointParser {
    fun split(value: String): Pair<String, Int>? {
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
            v.contains(":") -> null
            else -> v to 51810
        }
    }
}
