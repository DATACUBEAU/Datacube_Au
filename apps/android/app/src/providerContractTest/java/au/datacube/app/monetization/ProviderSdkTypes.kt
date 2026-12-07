package au.datacube.app.monetization

import android.app.Activity
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.OnUserEarnedRewardListener
import com.google.android.gms.ads.rewarded.RewardedAd
import com.google.android.gms.ads.rewarded.ServerSideVerificationOptions

// Capture provider-controlled presentation and callback signatures without granting a reward.
// The opaque challenge is the only custom data in the AdMob SSV contract.
@Suppress("unused")
private fun presentAdMobReward(activity: Activity, ad: RewardedAd, challenge: String,
    lifecycle: FullScreenContentCallback, earned: OnUserEarnedRewardListener) {
    ad.setServerSideVerificationOptions(ServerSideVerificationOptions.Builder().setCustomData(challenge).build())
    ad.fullScreenContentCallback = lifecycle
    ad.show(activity, earned)
}
