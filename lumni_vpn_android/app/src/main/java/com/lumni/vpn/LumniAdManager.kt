package com.lumni.vpn

import android.app.Activity
import android.content.Context
import android.os.Bundle
import com.google.ads.mediation.admob.AdMobAdapter
import com.google.android.gms.ads.AdError
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.MobileAds
import com.google.android.gms.ads.RequestConfiguration
import com.google.android.gms.ads.rewarded.RewardedAd
import com.google.android.gms.ads.rewarded.RewardedAdLoadCallback
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Ucretsiz surum icin Odullu Reklam yoneticisi.
 *
 * KVKK/GDPR/DMA uyumu: LumniConsentManager (Google UMP) uzerinden onay alinir.
 * Onay yoksa "npa=1" ile KISISELLESTIRILMEMIS reklam istenir; kisisellestirilmis
 * reklam yalnizca onay OBTAINED ise talep edilir.
 */
object LumniAdManager {

    private val REWARDED_AD_UNIT_ID = BuildConfig.ADMOB_REWARDED_ID

    @Volatile
    private var isInitialized = false

    @Volatile
    private var rewardedAd: RewardedAd? = null
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    fun initAndPreload(context: Context) {
        val appContext = context.applicationContext
        if (!isInitialized) {
            isInitialized = true
            ioScope.launch {
                runCatching {
                    // Onay durumuna gore reklam istegi yapilandirmasi.
                    // Onay yoksa "npa" -> kisisellestirilmemis reklam (KVKK/GDPR guvenli tarafi).
                    val builder = RequestConfiguration.Builder()
                    if (!LumniConsentManager.canRequestPersonalizedAds) {
                        builder.setTagForChildDirectedTreatment(
                            RequestConfiguration.TAG_FOR_CHILD_DIRECTED_TREATMENT_UNSPECIFIED
                        )
                        builder.setMaxAdContentRating(RequestConfiguration.MAX_AD_CONTENT_RATING_G)
                    }
                    MobileAds.setRequestConfiguration(builder.build())
                    MobileAds.initialize(appContext) {
                        mainScope.launch { loadAd(appContext) }
                    }
                }
            }
        } else if (rewardedAd == null) {
            loadAd(appContext)
        }
    }

    private fun loadAd(appContext: Context) {
        val requestBuilder = AdRequest.Builder()
        if (!LumniConsentManager.canRequestPersonalizedAds) {
            // Kisisellestirilmemis reklam istegi.
            requestBuilder.addNetworkExtrasBundle(AdMobAdapter::class.java, Bundle().apply { putString("npa", "1") })
        }
        val request = requestBuilder.build()
        RewardedAd.load(
            appContext,
            REWARDED_AD_UNIT_ID,
            request,
            object : RewardedAdLoadCallback() {
                override fun onAdLoaded(ad: RewardedAd) {
                    rewardedAd = ad
                }

                override fun onAdFailedToLoad(error: LoadAdError) {
                    rewardedAd = null
                }
            }
        )
    }

    fun showRewardedOrFallback(
        activity: Activity?,
        onRewardedComplete: () -> Unit,
        onFallbackCountdown: () -> Unit
    ) {
        val ad = rewardedAd
        if (activity == null || ad == null) {
            onFallbackCountdown()
            return
        }

        var earned = false
        ad.fullScreenContentCallback = object : FullScreenContentCallback() {
            override fun onAdDismissedFullScreenContent() {
                rewardedAd = null
                loadAd(activity.applicationContext)
                if (earned) onRewardedComplete() else onFallbackCountdown()
            }

            override fun onAdFailedToShowFullScreenContent(error: AdError) {
                rewardedAd = null
                loadAd(activity.applicationContext)
                onFallbackCountdown()
            }
        }

        ad.show(activity) { earned = true }
    }
}
