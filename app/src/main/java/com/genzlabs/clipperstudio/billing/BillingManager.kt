package com.genzlabs.clipperstudio.billing

import android.app.Activity
import android.content.Context
import com.android.billingclient.api.AcknowledgePurchaseParams
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.PurchasesUpdatedListener
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import com.genzlabs.clipperstudio.ads.AdManager
import com.genzlabs.clipperstudio.data.prefs.UserPreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Optional Google Play Billing manager for one-time "Clipper Pro / Remove Ads" unlock.
 */
@Singleton
class BillingManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val userPreferences: UserPreferences,
    private val adManager: AdManager,
) : PurchasesUpdatedListener {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val connecting = AtomicBoolean(false)

    private val billingClient: BillingClient by lazy {
        BillingClient.newBuilder(context)
            .setListener(this)
            .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
            .build()
    }

    fun connectAndRestore() {
        runCatching {
            if (billingClient.isReady) {
                queryExistingPurchases()
                return
            }
            if (!connecting.compareAndSet(false, true)) return
            billingClient.startConnection(object : BillingClientStateListener {
                override fun onBillingSetupFinished(result: BillingResult) {
                    connecting.set(false)
                    if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                        queryExistingPurchases()
                    }
                }

                override fun onBillingServiceDisconnected() {
                    connecting.set(false)
                }
            })
        }.onFailure {
            connecting.set(false)
        }
    }

    private fun queryExistingPurchases() {
        runCatching {
            val params = QueryPurchasesParams.newBuilder()
                .setProductType(BillingClient.ProductType.INAPP)
                .build()
            billingClient.queryPurchasesAsync(params) { result, purchases ->
                if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                    val unlocked = purchases.any { it.products.contains(PRODUCT_REMOVE_ADS) && it.purchaseState == Purchase.PurchaseState.PURCHASED }
                    scope.launch {
                        userPreferences.setProUnlocked(unlocked)
                        adManager.isAdFree = unlocked
                    }
                    purchases.filter { !it.isAcknowledged }.forEach { acknowledge(it) }
                }
            }
        }
    }

    fun launchRemoveAdsPurchase(activity: Activity, onUnavailable: () -> Unit) {
        if (activity.isFinishing || activity.isDestroyed) return
        if (!runCatching { billingClient.isReady }.getOrDefault(false)) {
            onUnavailable()
            return
        }
        runCatching {
            val params = QueryProductDetailsParams.newBuilder()
                .setProductList(
                    listOf(
                        QueryProductDetailsParams.Product.newBuilder()
                            .setProductId(PRODUCT_REMOVE_ADS)
                            .setProductType(BillingClient.ProductType.INAPP)
                            .build(),
                    ),
                )
                .build()
            billingClient.queryProductDetailsAsync(params) { result, list ->
                val details = list.firstOrNull()
                if (activity.isFinishing || activity.isDestroyed) return@queryProductDetailsAsync
                if (result.responseCode != BillingClient.BillingResponseCode.OK || details == null) {
                    activity.runOnUiThread(onUnavailable)
                    return@queryProductDetailsAsync
                }
                val flowParams = BillingFlowParams.newBuilder()
                    .setProductDetailsParamsList(
                        listOf(BillingFlowParams.ProductDetailsParams.newBuilder().setProductDetails(details).build()),
                    )
                    .build()
                activity.runOnUiThread {
                    if (!activity.isFinishing && !activity.isDestroyed) {
                        runCatching { billingClient.launchBillingFlow(activity, flowParams) }.onFailure { onUnavailable() }
                    }
                }
            }
        }.onFailure { onUnavailable() }
    }

    override fun onPurchasesUpdated(result: BillingResult, purchases: MutableList<Purchase>?) {
        if (result.responseCode == BillingClient.BillingResponseCode.OK && purchases != null) {
            purchases.forEach { purchase ->
                if (purchase.purchaseState == Purchase.PurchaseState.PURCHASED) {
                    if (!purchase.isAcknowledged) acknowledge(purchase)
                    if (purchase.products.contains(PRODUCT_REMOVE_ADS)) {
                        scope.launch {
                            userPreferences.setProUnlocked(true)
                            adManager.isAdFree = true
                        }
                    }
                }
            }
        }
    }

    private fun acknowledge(purchase: Purchase) {
        runCatching {
            billingClient.acknowledgePurchase(
                AcknowledgePurchaseParams.newBuilder().setPurchaseToken(purchase.purchaseToken).build(),
            ) { }
        }
    }

    companion object {
        const val PRODUCT_REMOVE_ADS = "clipper_pro_remove_ads"
    }
}
