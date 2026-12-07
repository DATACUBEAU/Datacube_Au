package au.datacube.app.monetization

import android.app.Activity
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.OnUserEarnedRewardListener
import com.google.android.gms.ads.rewarded.RewardedAd
import com.google.android.gms.ads.rewarded.ServerSideVerificationOptions
import com.startapp.sdk.adsbase.StartAppAd
import com.startapp.sdk.adsbase.adlisteners.AdDisplayListener
import com.startapp.sdk.adsbase.adlisteners.AdEventListener
import com.startapp.sdk.adsbase.adlisteners.VideoListener

// Capture provider-controlled presentation and callback signatures without granting a reward.
// The opaque challenge is the only custom data in the AdMob SSV contract.
@Suppress("unused")
private fun presentAdMobReward(activity: Activity, ad: RewardedAd, challenge: String,
    lifecycle: FullScreenContentCallback, earned: OnUserEarnedRewardListener) {
    ad.setServerSideVerificationOptions(ServerSideVerificationOptions.Builder().setCustomData(challenge).build())
    ad.fullScreenContentCallback = lifecycle
    ad.show(activity, earned)
}

@Suppress("unused")
private fun loadStartIoReward(ad: StartAppAd, loaded: AdEventListener, completed: VideoListener) {
    ad.setVideoListener(completed)
    ad.loadAd(StartAppAd.AdMode.REWARDED_VIDEO, loaded)
}

@Suppress("unused")
private fun presentStartIoReward(ad: StartAppAd, lifecycle: AdDisplayListener): Boolean = ad.showAd(lifecycle)
