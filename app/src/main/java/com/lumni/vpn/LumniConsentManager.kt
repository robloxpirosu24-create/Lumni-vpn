package com.lumni.vpn

import android.app.Activity
import android.content.Context
import com.google.android.ump.ConsentDebugSettings
import com.google.android.ump.ConsentForm
import com.google.android.ump.ConsentInformation
import com.google.android.ump.ConsentRequestParameters
import com.google.android.ump.FormError
import com.google.android.ump.UserMessagingPlatform

/**
 * Google User Messaging Platform (UMP) onay yoneticisi.
 *
 * KVKK / GDPR / DMA uyumu:
 *  - Kullanici onayi ALINMADAN kisisellestirilmis reklam istenmez.
 *  - AB/AEA veya onay gereken bolgelerde UMP formu gosterilir.
 *  - Onay durumu, reklam isteklerinde "npa" (non-personalized ads) anahtarini belirler.
 *
 * Kullanim:
 *   LumniConsentManager.requestConsent(activity) { canRequestPersonalizedAds -> ... }
 */
object LumniConsentManager {

    @Volatile
    var canRequestPersonalizedAds: Boolean = false
        private set

    @Volatile
    var consentResolved: Boolean = false
        private set

    private var consentInformation: ConsentInformation? = null

    /**
     * Onay bilgisini guncelle ve gerekirse formu goster.
     * @param activity gecerli bir Activity (form gosterimi icin zorunlu)
     * @param onResolved onay akisi bittiginde (form gosterilse de gosterilmese de) cagrilir
     */
    fun requestConsent(
        activity: Activity,
        onResolved: (canRequestPersonalizedAds: Boolean) -> Unit
    ) {
        val paramsBuilder = ConsentRequestParameters.Builder()
            // Test sirasinda cografi bolge simulasyonu icin:
            // paramsBuilder.setConsentDebugSettings(
            //     ConsentDebugSettings.Builder(activity).setDebugGeography(
            //         ConsentDebugSettings.DebugGeography.DEBUG_GEOGRAPHY_EEA
            //     ).build()
            // )
        // Yayin oncesi test cihazi hash'lerini buraya ekleyin (istege bagli):
        // paramsBuilder.setTagForUnderAgeOfConsent(false)

        val params = paramsBuilder.build()
        val info = UserMessagingPlatform.getConsentInformation(activity)
        consentInformation = info

        info.requestConsentInfoUpdate(
            activity,
            params,
            {
                // Onay bilgisi guncellendi. Form gerekli mi?
                UserMessagingPlatform.loadAndShowConsentFormIfRequired(activity) { formError ->
                    if (formError != null) {
                        // Form yuklenemedi/gosterilemedi: guvenli taraf -> kisisellestirilmemis reklam.
                        canRequestPersonalizedAds = false
                    } else {
                        // Form gosterildi veya gerekmiyordu.
                        canRequestPersonalizedAds = info.canRequestAds() &&
                            info.getConsentStatus() == ConsentInformation.ConsentStatus.OBTAINED
                    }
                    consentResolved = true
                    onResolved(canRequestPersonalizedAds)
                }
            },
            { _: FormError ->
                // Bilgi guncellenemedi: guvenli taraf -> kisisellestirilmemis reklam.
                canRequestPersonalizedAds = false
                consentResolved = true
                onResolved(false)
            }
        )
    }

    /** Kullanicinin onayini geri cekmesine izin verir (Ayarlar > Gizlilik). */
    fun resetConsentForTesting() {
        consentInformation?.reset()
        canRequestPersonalizedAds = false
        consentResolved = false
    }

    /** Ayarlardan gizlilik tercihleri formunu yeniden acmak icin. */
    fun showPrivacyOptionsForm(activity: Activity, onDismissed: () -> Unit = {}) {
        UserMessagingPlatform.showPrivacyOptionsForm(activity) { _ ->
            canRequestPersonalizedAds = consentInformation?.getConsentStatus() ==
                ConsentInformation.ConsentStatus.OBTAINED
            onDismissed()
        }
    }
}
