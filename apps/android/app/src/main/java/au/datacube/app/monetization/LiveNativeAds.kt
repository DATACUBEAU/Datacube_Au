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
private var adStatus by mutableStateOf<Pair<String, String>?>(null)

internal fun reportAdState(account: String, message: String) {
    adStatus = account to message
}

@Composable
internal fun NativeAdPrivacy(account: String) {
    val activity = LocalContext.current.hostActivity() ?: return
    val prefs = activity.choices()
    val restricted = remember(account, consentRevision) { !prefs.getBoolean(account, true) }
    val provider = if (DistributionAdChannel.current() == DistributionAdChannel.WEBSITE) "Start.io" else "AdMob"
    val message = adStatus?.takeIf { it.first == account }?.second ?: "Checking availability…"
    Text("$provider · $message", style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (message.contains("failed") || message.startsWith("Provider unavailable") || message.startsWith("No ad")) {
        TextButton(onClick = { consentRevision++ }) { Text("Retry ad connection") }
    }
    Text("Free memberships include ads. Ad-free memberships do not.", style = MaterialTheme.typography.bodySmall)
    if (restricted) TextButton(onClick = {
        // Only an explicit user action can undo a refusal saved by older releases.
        prefs.edit().remove(account).apply()
        consentRevision++
    }) { Text("Allow provider ads") }
    if (!restricted && prefs.contains(account)) TextButton(onClick = {
        prefs.edit().putBoolean(account, false).apply()
        consentRevision++
    }) { Text("Withdraw previous consent") }
    if (!restricted) TextButton(onClick = {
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
    val networkAllowed = remember(account, consentRevision) {
        prefs.getBoolean(account, true)
    }
    return key(account, activity, consentRevision) { productionSession(account, activity, config, networkAllowed) }
}

@Composable
private fun productionSession(account: String, activity: Activity, config: NativeAdConfiguration,
    networkAllowed: Boolean): NativeAdSession? {
    var eligible by remember(account, activity) { mutableStateOf(false) }
    LaunchedEffect(account, activity) {
        reportAdState(account, "Checking availability…")
        while (true) {
            if (!activity.online()) {
                reportAdState(account, "Offline · waiting for a connection")
                kotlinx.coroutines.delay(5_000L)
                continue
            }
            val membership = try {
                LocalMembershipClient.fetch(account, native = true)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                reportAdState(account, "Membership check failed · retrying")
                kotlinx.coroutines.delay(60_000L)
                continue
            }
            if (!membership.nativeAllowed) {
                reportAdState(account, if (membership.plan == "free") "Ads unavailable for this edition"
                    else "This membership is ad-free")
                return@LaunchedEffect
            }
            eligible = true
            break
        }
    }
    if (!eligible) return null
    if (!networkAllowed) {
        LaunchedEffect(account) { reportAdState(account, "Local promotions only · previous privacy choice") }
        return remember(account, config) {
            NativeAdSession(account, config, NativeAdRouter(), NativeAdEligibility(
                providerReady = false, networkAllowed = false, membershipAllowed = eligible,
                online = false, foreground = true, adFree = false, busy = false))
        }
    }
    val session by produceState<NativeAdSession?>(null, account, activity, consentRevision) {
        try {
            reportAdState(account, "Connecting to provider…")
            val adapter = withTimeoutOrNull(90_000L) { AdProvider.prepare(activity) }
            if (adapter == null || adapter.provider != config.provider || !activity.online()) {
                reportAdState(account, "Provider unavailable · check connection and privacy options")
                return@produceState
            }
            val policy = NativeAdEligibility(providerReady = adapter.provider == config.provider,
                networkAllowed = networkAllowed, membershipAllowed = eligible, online = activity.online(),
                foreground = true, adFree = false, busy = false)
            value = NativeAdSession(account, config, NativeAdRouter(listOf(adapter)), policy)
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { reportAdState(account, "Provider setup failed"); value = null }
    }
    return session?.takeIf { it.accountId == account }
}
