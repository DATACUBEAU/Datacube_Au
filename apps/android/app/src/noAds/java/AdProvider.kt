package au.datacube.app.monetization

internal object AdProvider {
    suspend fun loadReward(activity: android.app.Activity): RewardVideo? = null
    suspend fun prepare(activity: android.app.Activity): NativeAdAdapter? = null
    suspend fun loadWelcome(activity: android.app.Activity): WelcomeAd? = null
    fun privacy(activity: android.app.Activity, onClosed: () -> Unit) = Unit
}
