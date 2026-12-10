plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.lumni.vpn"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.lumni.vpn"
        minSdk = 24
        targetSdk = 36
        versionCode = 2
        versionName = "1.0.1"

        // Bu değerler gradle.properties veya -P parametresi ile verilmelidir.
        // Repo içinde canlı sunucu adresi / reklam kimliği tutulmaz.
        val backendUrl = (project.findProperty("LUMNI_BACKEND_URL") as String?)
            ?: (System.getenv("LUMNI_BACKEND_URL"))
            ?: "https://can27.77-216-227-10.sslip.io"
        val admobAppId = (project.findProperty("LUMNI_ADMOB_APP_ID") as String?)
            ?: (System.getenv("LUMNI_ADMOB_APP_ID"))
            ?: "ca-app-pub-3940256099942544~3347511713"
        val admobRewardedId = (project.findProperty("LUMNI_ADMOB_REWARDED_ID") as String?)
            ?: (System.getenv("LUMNI_ADMOB_REWARDED_ID"))
            ?: "ca-app-pub-3940256099942544/5224354917"


        manifestPlaceholders["admobAppId"] = admobAppId
        buildConfigField("String", "BACKEND_URL", "\"$backendUrl\"")
        buildConfigField("String", "ADMOB_REWARDED_ID", "\"$admobRewardedId\"")
        ndk {
            abiFilters += listOf("armeabi-v7a", "arm64-v8a", "x86_64")
        }
    }

    signingConfigs {
        create("release") {
            val ksPath = System.getenv("LUMNI_KEYSTORE_PATH")
            val ksPass = System.getenv("LUMNI_KEYSTORE_PASS")
            val keyPass = System.getenv("LUMNI_KEY_PASS")
            val alias = System.getenv("LUMNI_KEY_ALIAS")
            if (!ksPath.isNullOrBlank()) {
                // Sabit/zayıf varsayılan şifre YOK. Eksikse derleme bilinçli olarak durur.
                require(!ksPass.isNullOrBlank()) { "LUMNI_KEYSTORE_PASS tanimli degil." }
                require(!keyPass.isNullOrBlank()) { "LUMNI_KEY_PASS tanimli degil." }
                require(!alias.isNullOrBlank()) { "LUMNI_KEY_ALIAS tanimli degil." }
                require(ksPass.length >= 12 && keyPass.length >= 12) {
                    "Imzalama sifreleri en az 12 karakter olmalidir."
                }
                storeFile = file(ksPath)
                storePassword = ksPass
                keyAlias = alias
                keyPassword = keyPass
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            val ksPath = System.getenv("LUMNI_KEYSTORE_PATH")
            if (!ksPath.isNullOrBlank()) {
                signingConfig = signingConfigs.getByName("release")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        jniLibs {
            useLegacyPackaging = false
        }
    }
}

dependencies {
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.2")

    // Resmi WireGuard Android tünel çekirdeği
    implementation("com.wireguard.android:tunnel:1.0.20260102")

    // Kamera izni gerektirmeyen Google Code Scanner (QR Okuyucu)
    implementation("com.google.android.gms:play-services-code-scanner:16.1.0")

    // Google AdMob SDK (Ödüllü Reklamlar)
    implementation("com.google.android.gms:play-services-ads:23.6.0")
    implementation("com.google.android.ump:user-messaging-platform:3.1.0")

    // Google Play Billing (Play Store Abonelik Politikası Uyumu)
    implementation("com.android.billingclient:billing-ktx:7.1.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")

    // Android Keystore destekli şifreli SharedPreferences
    implementation("androidx.security:security-crypto:1.1.0")

    // Jetpack Compose & Material 3
    implementation(platform("androidx.compose:compose-bom:2024.10.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.fragment:fragment-ktx:1.8.5")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    testImplementation("junit:junit:4.13.2")
}
