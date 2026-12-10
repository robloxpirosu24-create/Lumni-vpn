package com.lumni.vpn

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * PrivateKey ve .conf profillerini Android Keystore (AES256-GCM) ile sifreli saklar.
 *
 * Guvenlik notu: Keystore kullanilamazsa SESSIZCE sifresiz depoya DUSULMEZ.
 * Bunun yerine surec-ici (in-memory) gecici depo kullanilir; boylece ozel anahtarlar
 * hicbir zaman diskte duz metin olarak kalmaz. isHardwareEncrypted = false oldugunda
 * arayuz kullaniciyi acikca uyarir ve baglanti kurmadan once onay ister.
 */
object SecurePrefs {

    private const val TAG = "SecurePrefs"
    private const val SECURE_FILE = "lumni_secure_prefs"

    @Volatile
    private var cached: SharedPreferences? = null

    @Volatile
    var isHardwareEncrypted: Boolean = true
        private set

    /** Keystore tamamen kullanilamazsa true olur; bu durumda kalici kayit yapilmaz. */
    @Volatile
    var isVolatileFallback: Boolean = false
        private set

    fun get(context: Context): SharedPreferences {
        return cached ?: synchronized(this) {
            cached ?: create(context.applicationContext).also { cached = it }
        }
    }

    private fun create(appContext: Context): SharedPreferences {
        val secure = runCatching {
            val masterKey = MasterKey.Builder(appContext)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()

            EncryptedSharedPreferences.create(
                appContext,
                SECURE_FILE,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        }.getOrNull()

        if (secure != null) {
            isHardwareEncrypted = true
            isVolatileFallback = false
            return secure
        }

        // Keystore bozuk (nadiren: kilit ekrani degistirilmis, keystore sifirlanmis cihaz).
        // Eski sifresiz dosyayi temizle, kalici duz-metin depo OLUSTURMA.
        Log.e(TAG, "Keystore kullanilamadi; sifreli depo acilamadi.")
        runCatching { appContext.deleteSharedPreferences("lumni_prefs_fallback") }

        isHardwareEncrypted = false
        isVolatileFallback = true
        return InMemoryPreferences()
    }
}

/**
 * Diske hicbir sey yazmayan, surec sonlaninca kaybolan gecici depo.
 * Sadece Keystore tamamen coktugunde devreye girer.
 */
private class InMemoryPreferences : SharedPreferences {

    private val map = java.util.concurrent.ConcurrentHashMap<String, Any?>()

    override fun getAll(): MutableMap<String, *> = HashMap(map)

    override fun getString(key: String?, defValue: String?): String? =
        (map[key] as? String) ?: defValue

    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
        (map[key] as? MutableSet<String>) ?: defValues

    override fun getInt(key: String?, defValue: Int): Int = (map[key] as? Int) ?: defValue
    override fun getLong(key: String?, defValue: Long): Long = (map[key] as? Long) ?: defValue
    override fun getFloat(key: String?, defValue: Float): Float = (map[key] as? Float) ?: defValue
    override fun getBoolean(key: String?, defValue: Boolean): Boolean =
        (map[key] as? Boolean) ?: defValue

    override fun contains(key: String?): Boolean = map.containsKey(key)
    override fun edit(): SharedPreferences.Editor = Editor()

    override fun registerOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?
    ) = Unit

    override fun unregisterOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?
    ) = Unit

    private inner class Editor : SharedPreferences.Editor {
        private val pending = HashMap<String, Any?>()
        private val removals = HashSet<String>()
        private var clearAll = false

        override fun putString(key: String, value: String?) = apply { pending[key] = value }
        override fun putStringSet(key: String, values: MutableSet<String>?) =
            apply { pending[key] = values }

        override fun putInt(key: String, value: Int) = apply { pending[key] = value }
        override fun putLong(key: String, value: Long) = apply { pending[key] = value }
        override fun putFloat(key: String, value: Float) = apply { pending[key] = value }
        override fun putBoolean(key: String, value: Boolean) = apply { pending[key] = value }
        override fun remove(key: String) = apply { removals.add(key) }
        override fun clear() = apply { clearAll = true }

        override fun commit(): Boolean {
            applyChanges()
            return true
        }

        override fun apply() {
            applyChanges()
        }

        private fun applyChanges() {
            if (clearAll) map.clear()
            removals.forEach { map.remove(it) }
            pending.forEach { (k, v) -> if (v == null) map.remove(k) else map[k] = v }
        }
    }
}
