package au.datacube.app.monetization

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import au.datacube.app.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

private fun Context.hostActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.hostActivity()
    else -> null
}

private fun Context.online(): Boolean {
    val manager = getSystemService(ConnectivityManager::class.java) ?: return false
    return manager.getNetworkCapabilities(manager.activeNetwork)?.hasCapability(
        NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
}

private fun Context.choices() = getSharedPreferences("au_native_choices_v1", Context.MODE_PRIVATE)
private var consentRevision by mutableIntStateOf(0)

@Composable
internal fun NativeAdPrivacy(account: String) {
    val activity = LocalContext.current.hostActivity() ?: return
    val prefs = activity.choices()
    val optedIn = remember(account, consentRevision) { prefs.getBoolean(account, false) }
    TextButton(onClick = {
        prefs.edit().remove(account).apply()
        consentRevision++
    }) { Text(if (optedIn) "Withdraw ad consent and review options" else "Review advertising choices") }
    if (optedIn) TextButton(onClick = {
        runCatching { AdProvider.privacy(activity) }
    }) { Text("Ad provider privacy options") }
}

@Composable
internal fun rememberProductionAds(account: String, visible: Boolean): NativeAdSession? {
    if (BuildConfig.DEBUG || BuildConfig.NATIVE_APP_ID.isBlank()) return null
    val activity = LocalContext.current.hostActivity() ?: return null
    val state by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    if (!visible || state != Lifecycle.State.RESUMED) return null
    val config = remember { NativeAdConfiguration.current().copy(mode = AdServingMode.LIVE) }
    val prefs = activity.choices()
    val consent = remember(account, consentRevision) {
        if (prefs.contains(account)) prefs.getBoolean(account, false) else null
    }
    if (consent == false) return null
    var eligible by remember(account, activity) { mutableStateOf(false) }
    LaunchedEffect(account, activity) {
        try {
            eligible = activity.online() && LocalMembershipClient.fetch(account, native = true).nativeAllowed
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { eligible = false }
    }
    if (!eligible) return null
    if (consent == null) {
        fun choose(agreed: Boolean) {
            prefs.edit().putBoolean(account, agreed).apply()
            consentRevision++
        }
        val name = if (config.channel == DistributionAdChannel.WEBSITE) "Start.io" else "Google AdMob"
        AlertDialog(onDismissRequest = { choose(false) },
            title = { Text("Support AU with native ads?") },
            text = { Text("If you are 18 or older, you can allow $name to use device identifiers, IP address and ad interactions to deliver and measure ads. AU keeps your documents, chat and recordings private. You can decline and keep studying, or change your choice in Settings.") },
            confirmButton = { TextButton(onClick = { choose(true) }) { Text("I’m 18+ and agree") } },
            dismissButton = { TextButton(onClick = { choose(false) }) { Text("No thanks") } })
        return null
    }
    val session by produceState<NativeAdSession?>(null, account, activity, consentRevision) {
        try {
            val adapter = withTimeoutOrNull(90_000L) { AdProvider.prepare(activity) } ?: return@produceState
            val policy = NativeAdEligibility(providerReady = adapter.provider == config.provider,
                consentAllowsAds = consent, ageEligible = consent, online = activity.online(),
                foreground = true, adFree = false, busy = false)
            value = NativeAdSession(account, config, NativeAdRouter(listOf(adapter)), policy)
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { value = null }
    }
    return session?.takeIf { it.accountId == account }
}
