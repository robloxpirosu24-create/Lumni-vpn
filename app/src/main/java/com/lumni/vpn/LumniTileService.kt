package com.lumni.vpn

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.wireguard.android.backend.GoBackend
import com.wireguard.android.backend.Tunnel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class LumniTileService : TileService() {

    private var scope: CoroutineScope? = null

    override fun onStartListening() {
        super.onStartListening()
        scope?.cancel()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        updateTileUi()
    }

    override fun onStopListening() {
        // NOT: scope burada iptal EDILMEZ; aksi halde devam eden baglanti islemi
        // yarida kesilir. Yalnizca onDestroy'da temizlenir.
        super.onStopListening()
    }

    override fun onDestroy() {
        scope?.cancel()
        scope = null
        super.onDestroy()
    }

    override fun onClick() {
        super.onClick()
        val manager = LumniTunnelManager.getInstance(this)
        val isCurrentlyUp = manager.state.value == Tunnel.State.UP

        if (isCurrentlyUp) {
            scope?.launch {
                runCatching { manager.disconnect() }
                updateTileUi()
            }
            return
        }

        // VPN izni yoksa: izni ISTEYEN Activity'yi baslat (eskiden sadece uygulama aciliyordu).
        val prepareIntent = GoBackend.VpnService.prepare(this)
        if (prepareIntent != null) {
            openMainApp()
            return
        }

        val prefs = SecurePrefs.get(this)
        if (!prefs.getBoolean("vpn_disclosure_accepted", false)) {
            openMainApp()
            return
        }

        val authEmail = prefs.getString("auth_email", "").orEmpty()
        val activePlan = prefs.getString("active_plan", "").orEmpty()
        val isFreeTier = prefs.getBoolean("is_free_tier", true)
        if (authEmail.isBlank() || activePlan.isBlank() || isFreeTier) {
            openMainApp()
            return
        }

        val locationId = prefs.getString("selected_location", "de-fra") ?: "de-fra"
        val rawConfig = prefs.getString("config_$locationId", null)
        if (rawConfig == null || manager.validateConfig(rawConfig) != null) {
            openMainApp()
            return
        }

        val gameMode = prefs.getBoolean("game_mode", false)
        val targetApps = prefs.getString("target_apps", LumniTunnelManager.DEFAULT_GAME_PACKAGE)
            ?: LumniTunnelManager.DEFAULT_GAME_PACKAGE
        val mtu = prefs.getInt("mtu", 1280)
        val dnsProfile = DnsProfile.fromId(prefs.getString("dns_profile", "cloudflare"))
        val blockIpv6 = prefs.getBoolean("block_ipv6", true)
        val killSwitch = prefs.getBoolean("kill_switch_enabled", false)
        val selectedPort = prefs.getInt("vpn_port", 51810)

        scope?.launch {
            runCatching {
                qsTile?.let { tile ->
                    tile.state = Tile.STATE_UNAVAILABLE
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        tile.subtitle = getString(R.string.tile_connecting)
                    }
                    tile.updateTile()
                }
            }

            val res = manager.connect(
                rawConfig, gameMode, targetApps, mtu, dnsProfile, blockIpv6, selectedPort, killSwitch
            )
            if (res.isFailure) openMainApp()
            updateTileUi()
        }
    }

    private fun updateTileUi() {
        runCatching {
            val tile = qsTile ?: return
            val manager = LumniTunnelManager.getInstance(this)
            val isUp = manager.state.value == Tunnel.State.UP

            tile.state = if (isUp) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            tile.label = getString(R.string.tile_label)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val prefs = SecurePrefs.get(this)
                val loc = ServerLocations.findById(prefs.getString("selected_location", "de-fra"))
                tile.subtitle = if (isUp) {
                    getString(R.string.tile_subtitle_connected, loc.city)
                } else {
                    getString(R.string.tile_subtitle_disconnected)
                }
            }
            tile.updateTile()
        }
    }

    private fun openMainApp() {
        runCatching {
            val intent = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val pendingIntent = PendingIntent.getActivity(
                    this,
                    0,
                    intent,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
                startActivityAndCollapse(pendingIntent)
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(intent)
            }
        }
    }
}
