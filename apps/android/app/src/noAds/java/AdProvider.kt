package au.datacube.app.monetization

internal object AdProvider {
    suspend fun prepare(activity: android.app.Activity): NativeAdAdapter? = null
    fun privacy(activity: android.app.Activity, onClosed: () -> Unit) = Unit
}
