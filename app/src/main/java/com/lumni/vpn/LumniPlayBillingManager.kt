package com.lumni.vpn

import kotlinx.coroutines.launch

import android.app.Activity
import android.content.Context
import com.android.billingclient.api.AcknowledgePurchaseParams
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.PurchasesUpdatedListener
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams

/**
 * Google Play BillingClient abonelik yoneticisi.
 *
 * Onemli: SatIn alma KARARI istemcide verilmez. purchaseToken backend'e gonderilir
 * ve Google Play Developer API ile sunucu tarafinda dogrulanir. Sunucu onaylamazsa
 * abonelik ACILMAZ.
 */
class LumniPlayBillingManager(
    context: Context,
    private val verifyOnServer: suspend (planId: String, purchaseToken: String) -> Boolean,
    private val onPurchaseVerified: (planId: String, purchaseToken: String) -> Unit,
    private val onPurchaseError: (message: String) -> Unit
) {
    companion object {
        val PLAN_TO_PRODUCT_ID = mapOf(
            "starter" to "lumni_vpn_starter_monthly",
            "pro" to "lumni_vpn_pro_monthly",
            "family" to "lumni_vpn_family_monthly"
        )
        val PRODUCT_ID_TO_PLAN = PLAN_TO_PRODUCT_ID.entries.associate { (k, v) -> v to k }
    }

    private val appContext = context.applicationContext
    private var pendingPlanId: String? = null

    private val purchasesUpdatedListener = PurchasesUpdatedListener { billingResult, purchases ->
        when (billingResult.responseCode) {
            BillingClient.BillingResponseCode.OK -> {
                purchases?.forEach { handlePurchase(it) }
            }
            BillingClient.BillingResponseCode.USER_CANCELED ->
                onPurchaseError("Satın alma işlemi iptal edildi.")
            else ->
                onPurchaseError("Google Play hatası: ${billingResult.debugMessage}")
        }
    }

    private val billingClient: BillingClient = BillingClient.newBuilder(appContext)
        .setListener(purchasesUpdatedListener)
        .enablePendingPurchases(
            PendingPurchasesParams.newBuilder()
                .enableOneTimeProducts()
                .enablePrepaidPlans()
                .build()
        )
        .build()

    fun launchSubscriptionPurchase(activity: Activity, planId: String) {
        val productId = PLAN_TO_PRODUCT_ID[planId]
        if (productId == null) {
            onPurchaseError("Geçersiz abonelik planı.")
            return
        }
        pendingPlanId = planId
        ensureConnected(
            onReady = {
                val productList = listOf(
                    QueryProductDetailsParams.Product.newBuilder()
                        .setProductId(productId)
                        .setProductType(BillingClient.ProductType.SUBS)
                        .build()
                )
                val params = QueryProductDetailsParams.newBuilder()
                    .setProductList(productList)
                    .build()

                billingClient.queryProductDetailsAsync(params) { result, detailsList ->
                    if (result.responseCode != BillingClient.BillingResponseCode.OK || detailsList.isEmpty()) {
                        onPurchaseError("Play Console abonelik ürünü ($productId) bulunamadı.")
                        return@queryProductDetailsAsync
                    }
                    val productDetails: ProductDetails = detailsList.first()
                    val offerToken = productDetails.subscriptionOfferDetails?.firstOrNull()?.offerToken
                    if (offerToken.isNullOrBlank()) {
                        onPurchaseError("Bu abonelik için aktif Play Store teklifi bulunamadı.")
                        return@queryProductDetailsAsync
                    }
                    val productParams = BillingFlowParams.ProductDetailsParams.newBuilder()
                        .setProductDetails(productDetails)
                        .setOfferToken(offerToken)
                        .build()
                    val flowParams = BillingFlowParams.newBuilder()
                        .setProductDetailsParamsList(listOf(productParams))
                        .build()

                    activity.runOnUiThread {
                        billingClient.launchBillingFlow(activity, flowParams)
                    }
                }
            },
            onError = onPurchaseError
        )
    }

    fun restorePurchases() {
        ensureConnected(
            onReady = {
                val params = QueryPurchasesParams.newBuilder()
                    .setProductType(BillingClient.ProductType.SUBS)
                    .build()
                billingClient.queryPurchasesAsync(params) { result, purchases ->
                    if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                        val active = purchases.firstOrNull {
                            it.purchaseState == Purchase.PurchaseState.PURCHASED
                        }
                        if (active != null) handlePurchase(active)
                        else onPurchaseError("Google Play hesabınızda aktif Lumni VPN aboneliği bulunamadı.")
                    } else {
                        onPurchaseError("Abonelikler sorgulanamadı: ${result.debugMessage}")
                    }
                }
            },
            onError = onPurchaseError
        )
    }

    private fun handlePurchase(purchase: Purchase) {
        if (purchase.purchaseState != Purchase.PurchaseState.PURCHASED) return

        val productId = purchase.products.firstOrNull()
        // Bilinmeyen urun -> plan tahmin etme, hata ver.
        val planId = PRODUCT_ID_TO_PLAN[productId]
        if (planId == null) {
            onPurchaseError("Bilinmeyen abonelik ürünü: ${productId ?: "-"}")
            return
        }

        // Sunucu dogrulamasi (Google Play Developer API) ZORUNLU.
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO).launch {
            val verified = runCatching { verifyOnServer(planId, purchase.purchaseToken) }.getOrDefault(false)
            if (!verified) {
                onPurchaseError("Abonelik doğrulanamadı. Ödeme alındıysa destek ile iletişime geçin.")
                return@launch
            }

            if (!purchase.isAcknowledged) {
                val ackParams = AcknowledgePurchaseParams.newBuilder()
                    .setPurchaseToken(purchase.purchaseToken)
                    .build()
                billingClient.acknowledgePurchase(ackParams) { ackResult ->
                    if (ackResult.responseCode == BillingClient.BillingResponseCode.OK) {
                        onPurchaseVerified(planId, purchase.purchaseToken)
                    } else {
                        onPurchaseError("Satın alma onaylanamadı: ${ackResult.debugMessage}")
                    }
                }
            } else {
                onPurchaseVerified(planId, purchase.purchaseToken)
            }
        }
    }

    private fun ensureConnected(onReady: () -> Unit, onError: (String) -> Unit) {
        if (billingClient.isReady) {
            onReady()
            return
        }
        billingClient.startConnection(object : BillingClientStateListener {
            override fun onBillingSetupFinished(billingResult: BillingResult) {
                if (billingResult.responseCode == BillingClient.BillingResponseCode.OK) onReady()
                else onError("Google Play Billing bağlantısı kurulamadı (${billingResult.responseCode}).")
            }

            override fun onBillingServiceDisconnected() {
                // Bir sonraki islemde yeniden baglanilir
            }
        })
    }

    fun endConnection() {
        runCatching { billingClient.endConnection() }
    }
}
