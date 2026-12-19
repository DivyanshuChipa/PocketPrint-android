package com.real.pocketprint.util

import android.app.Activity
import android.content.Context
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.google.android.gms.ads.AdListener
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.AdSize
import com.google.android.gms.ads.AdView
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.MobileAds
import com.google.android.gms.ads.interstitial.InterstitialAd
import com.google.android.gms.ads.interstitial.InterstitialAdLoadCallback
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Centralized AdMob helper using Google's official Test Ad Unit IDs.
 * Set [ADS_ENABLED] to false to cleanly disable all ads without touching UI screens.
 */
object AdManager {
    const val ADS_ENABLED = true

    // Official Google Test Ad Unit IDs (safe for development & testing; swap for release)
    private const val BANNER_AD_UNIT_ID = "ca-app-pub-3940256099942544/9214589741"
    private const val INTERSTITIAL_AD_UNIT_ID = "ca-app-pub-3940256099942544/1033173712"

    private const val PREFS_NAME = "pocketprint_ads"
    private const val KEY_LAST_INTERSTITIAL_MS = "last_interstitial_ms"
    private const val INTERSTITIAL_COOLDOWN_MS = 24L * 60L * 60L * 1000L

    private var initialized = false
    private val _isReady = MutableStateFlow(false)
    val isReady: StateFlow<Boolean> = _isReady
    private var interstitialAd: InterstitialAd? = null
    private var isLoadingInterstitial = false

    fun initialize(context: Context) {
        if (!ADS_ENABLED || initialized) return
        initialized = true
        val appContext = context.applicationContext
        MobileAds.initialize(appContext) {
            AppLogger.log("ADS", "MobileAds initialized.")
            _isReady.value = true
            preloadInterstitial(appContext)
        }
    }

    fun preloadInterstitial(context: Context) {
        if (!ADS_ENABLED || !_isReady.value || interstitialAd != null || isLoadingInterstitial) return
        isLoadingInterstitial = true
        val appContext = context.applicationContext
        InterstitialAd.load(
            appContext,
            INTERSTITIAL_AD_UNIT_ID,
            AdRequest.Builder().build(),
            object : InterstitialAdLoadCallback() {
                override fun onAdLoaded(ad: InterstitialAd) {
                    interstitialAd = ad
                    isLoadingInterstitial = false
                    AppLogger.log("ADS", "Test interstitial loaded.")
                }

                override fun onAdFailedToLoad(error: LoadAdError) {
                    interstitialAd = null
                    isLoadingInterstitial = false
                    AppLogger.log("ADS", "Interstitial failed (${error.code}): ${error.message}")
                }
            },
        )
    }

    fun showInterstitialIfEligible(activity: Activity) {
        if (!ADS_ENABLED) return
        val prefs = activity.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val lastShown = prefs.getLong(KEY_LAST_INTERSTITIAL_MS, 0L)
        val now = System.currentTimeMillis()
        if (now - lastShown < INTERSTITIAL_COOLDOWN_MS) return

        val ad = interstitialAd
        if (ad == null) {
            preloadInterstitial(activity)
            return
        }
        interstitialAd = null
        prefs.edit().putLong(KEY_LAST_INTERSTITIAL_MS, now).apply()
        ad.fullScreenContentCallback = object : FullScreenContentCallback() {
            override fun onAdDismissedFullScreenContent() {
                preloadInterstitial(activity)
            }
        }
        ad.show(activity)
    }
}

@Composable
fun AdaptiveBannerAd(modifier: Modifier = Modifier) {
    if (!AdManager.ADS_ENABLED) return
    val isReady by AdManager.isReady.collectAsState()
    if (!isReady) return
    val context = LocalContext.current
    var isAdLoaded by remember { mutableStateOf(false) }
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val widthDp = maxWidth.value.toInt().coerceAtLeast(320)
        val adSize = remember(widthDp) {
            AdSize.getCurrentOrientationAnchoredAdaptiveBannerAdSize(context, widthDp)
        }
        val adView = remember(adSize) {
            AdView(context).apply {
                adUnitId = "ca-app-pub-3940256099942544/9214589741"
                setAdSize(adSize)
                adListener = object : AdListener() {
                    override fun onAdLoaded() {
                        isAdLoaded = true
                        AppLogger.log("ADS", "Test banner loaded (${adSize.width}x${adSize.height}dp).")
                    }

                    override fun onAdFailedToLoad(error: LoadAdError) {
                        isAdLoaded = false
                        AppLogger.log("ADS", "Banner failed (${error.code}): ${error.message}")
                    }
                }
                loadAd(AdRequest.Builder().build())
            }
        }
        DisposableEffect(adView) {
            onDispose { adView.destroy() }
        }
        AndroidView(
            factory = { adView },
            modifier = Modifier
                .fillMaxWidth()
                .height(if (isAdLoaded) adSize.height.dp else 0.dp),
        )
    }
}
