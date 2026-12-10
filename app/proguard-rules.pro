-keep class com.wireguard.** { *; }
# Resmi WireGuard Go JNI köprüsü ve yapılandırma sınıflarını koru
-keep class com.wireguard.android.backend.GoBackend { *; }
-keep class com.wireguard.android.backend.GoBackend$VpnService { *; }
-keep class com.wireguard.android.backend.Tunnel { *; }
-keep class com.wireguard.android.backend.Statistics { *; }
-keep class com.wireguard.android.backend.Backend { *; }
-keep class com.wireguard.config.** { *; }
-dontwarn com.wireguard.**

# Google Code Scanner & ML Kit (R8 full mode koruması)
-keep class com.google.mlkit.** { *; }
-keep class com.google.android.gms.internal.mlkit_code_scanner.** { *; }

# Google AdMob SDK
-keep class com.google.android.gms.ads.** { *; }
-keepattributes Signature,InnerClasses,EnclosingMethod

# Quick Settings Tile servisini koru
-keep class com.lumni.vpn.LumniTileService { *; }

# Billing / Compose / coroutines
-keep class com.android.billingclient.** { *; }
-dontwarn com.google.android.gms.**
-keepclassmembers class kotlinx.coroutines.** { volatile <fields>; }
