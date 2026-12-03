package au.datacube.app.monetization

import com.google.android.gms.ads.AdLoader
import com.google.android.gms.ads.nativead.NativeAd
import com.startapp.sdk.ads.nativead.StartAppNativeAd

/** Compile contracts only. These functions never construct or initialize an SDK,
 * and are never invoked. Tests use synthetic eligibility and local adapters. */
@Suppress("unused")
private interface AdMobNativeContract {
    fun loader(): AdLoader
    fun onNativeAd(ad: NativeAd)
}
@Suppress("unused")
private interface StartIoNativeContract {
    fun loader(): StartAppNativeAd
}

