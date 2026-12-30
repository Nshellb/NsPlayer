package com.nshell.nsplayer.ads

import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.AdView
import com.google.android.gms.ads.MobileAds
import com.nshell.nsplayer.R
import com.nshell.nsplayer.ui.main.MainActivity
import com.nshell.nsplayer.ui.settings.advanced.AdvancedSettingsActivity

internal fun MainActivity.configureBannerAds() {
    lifecycle.addObserver(BannerAds(this))
}

private class BannerAds(
    private val activity: MainActivity
) : DefaultLifecycleObserver {
    private val container = activity.findViewById<FrameLayout>(R.id.mainBannerContainer)
    private var banner: AdView? = null
    private var hasRequestedBanner = false
    private var destroyed = false

    override fun onCreate(owner: LifecycleOwner) {
        AdsConsentManager(activity).gatherConsent(activity) { canRequestAds ->
            if (canRequestAds) initializeAndLoadBanner()
        }
    }

    private fun initializeAndLoadBanner() {
        if (hasRequestedBanner || destroyed || activity.isFinishing || activity.isDestroyed) return
        hasRequestedBanner = true
        MobileAds.initialize(activity) {
            activity.runOnUiThread {
                if (destroyed || activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                val adView = activity.layoutInflater.inflate(
                    R.layout.view_main_banner, container, false
                ) as AdView
                banner = adView
                container.addView(adView)
                container.visibility = View.VISIBLE
                adView.loadAd(AdRequest.Builder().build())
                if (!activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                    adView.pause()
                }
            }
        }
    }

    override fun onResume(owner: LifecycleOwner) {
        banner?.resume()
    }

    override fun onPause(owner: LifecycleOwner) {
        banner?.pause()
    }

    override fun onDestroy(owner: LifecycleOwner) {
        destroyed = true
        banner?.destroy()
        banner = null
        container.removeAllViews()
        container.visibility = View.GONE
        owner.lifecycle.removeObserver(this)
    }
}

internal fun AdvancedSettingsActivity.configurePrivacyOptions() {
    val row = findViewById<View>(R.id.advancedPrivacyOptionsRow)
    val divider = findViewById<View>(R.id.advancedDividerPrivacyOptions)
    val consentManager = AdsConsentManager(this)
    if (!consentManager.isPrivacyOptionsRequired) return

    row.visibility = View.VISIBLE
    divider.visibility = View.VISIBLE
    row.findViewById<TextView>(R.id.settingsRowTitle).setText(R.string.advanced_settings_privacy_options)
    row.setOnClickListener {
        consentManager.showPrivacyOptions(this) { error ->
            if (error != null && !isFinishing && !isDestroyed) {
                Toast.makeText(this, R.string.privacy_options_open_failed, Toast.LENGTH_SHORT).show()
            }
        }
    }
}
