package au.datacube.app.monetization

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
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

// Observe only while a supported screen is resumed. A new validated network
// cancels stale loads and rechecks membership before another request.
@Composable
private fun rememberAdNetwork(activity: Activity): Network? {
    val manager = activity.getSystemService(ConnectivityManager::class.java) ?: return null
    var validated by remember(activity) {
        mutableStateOf(manager.activeNetwork?.takeIf { activity.online() })
    }
    DisposableEffect(activity) {
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                validated = network.takeIf {
                    capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                }
            }

            override fun onLost(network: Network) {
                if (validated == network) validated = null
            }
        }
        // Keep the existing polling path if callback registration is unavailable.
        val registered = runCatching {
            manager.registerDefaultNetworkCallback(callback, Handler(Looper.getMainLooper()))
        }.isSuccess
        onDispose {
            if (registered) runCatching { manager.unregisterNetworkCallback(callback) }
        }
    }
    return validated
}

private fun Context.choices() = getSharedPreferences("au_native_choices_v1", Context.MODE_PRIVATE)
private var consentRevision by mutableIntStateOf(0)

@Composable
internal fun NativeAdPrivacy(account: String) {
    val activity = LocalContext.current.hostActivity() ?: return
    val prefs = activity.choices()
    val restricted = remember(account, consentRevision) { !prefs.getBoolean(account, true) }
    Text("Free memberships include ads. Ad-free memberships do not.", style = MaterialTheme.typography.bodySmall)
    if (restricted) TextButton(onClick = {
        // Only an explicit user action can undo a refusal saved by older releases.
        prefs.edit().remove(account).apply()
        consentRevision++
    }) { Text("Allow network ads") }
    if (!restricted && prefs.contains(account)) TextButton(onClick = {
        prefs.edit().putBoolean(account, false).apply()
        consentRevision++
    }) { Text("Withdraw previous consent") }
    if (!restricted) TextButton(onClick = {
        runCatching { AdProvider.privacy(activity) { consentRevision++ } }
    }) { Text("Ad privacy options") }
}

@Composable
internal fun rememberProductionAds(account: String, visible: Boolean): NativeAdSession? {
    if (BuildConfig.DEBUG) return null
    if (BuildConfig.NATIVE_APP_ID.isBlank()) {
        LaunchedEffect(Unit) { AdStage.CONFIG_MISSING.record() }
        return null
    }
    val activity = LocalContext.current.hostActivity() ?: return null
    val state by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    if (!visible || state != Lifecycle.State.RESUMED) return null
    val config = remember { NativeAdConfiguration.current().copy(mode = AdServingMode.LIVE) }
    val prefs = activity.choices()
    val networkAllowed = remember(account, consentRevision) {
        prefs.getBoolean(account, true)
    }
    val network = rememberAdNetwork(activity)
    return key(account, activity, consentRevision, network) {
        productionSession(account, activity, config, networkAllowed)
    }
}

@Composable
private fun productionSession(account: String, activity: Activity, config: NativeAdConfiguration,
    networkAllowed: Boolean): NativeAdSession? {
    var eligible by remember(account, activity) { mutableStateOf(false) }
    LaunchedEffect(account, activity) {
        AdStage.CHECKING.record()
        var retryDelay = 5_000L
        while (true) {
            if (!activity.online()) {
                eligible = false
                AdStage.OFFLINE.record()
                kotlinx.coroutines.delay(5_000L)
                continue
            }
            val membership = try {
                LocalMembershipClient.fetch(account, native = true)
            } catch (e: CancellationException) { throw e }
            catch (failure: Exception) {
                when (failure) {
                    is java.net.SocketTimeoutException -> AdStage.CHECK_TIMEOUT
                    is java.io.IOException -> AdStage.CHECK_NETWORK_ERROR
                    is org.json.JSONException, is IllegalArgumentException -> AdStage.CHECK_INVALID
                    else -> AdStage.CHECK_FAILED
                }.record()
                eligible = false
                kotlinx.coroutines.delay(retryDelay)
                retryDelay = (retryDelay * 2).coerceAtMost(60_000L)
                continue
            }
            eligible = membership.nativeAllowed
            retryDelay = 5_000L
            when {
                eligible -> AdStage.ELIGIBLE
                membership.plan == "free" -> AdStage.EDITION_DISABLED
                else -> AdStage.ACCOUNT_EXCLUDED
            }.record()
            // Recheck in long-lived screens as well as on foreground entry.
            kotlinx.coroutines.delay(300_000L)
        }
    }
    if (!eligible) return null
    val localSession = remember(account, config) {
        NativeAdSession(account, config, NativeAdRouter(), NativeAdEligibility(
            providerReady = false, networkAllowed = false, membershipAllowed = eligible,
            online = false, foreground = true, adFree = false, busy = false))
    }
    if (!networkAllowed) {
        LaunchedEffect(account) { AdStage.LOCAL_ONLY.record() }
        return localSession
    }
    val session by produceState<NativeAdSession?>(null, account, activity, consentRevision) {
        while (true) {
            try {
                AdStage.PREPARING.record()
                var returned = false
                val adapter = withTimeoutOrNull(90_000L) {
                    AdProvider.prepare(activity).also { returned = true }
                }
                if (!returned) AdStage.SETUP_TIMEOUT.record()
                if (adapter == null || adapter.provider != config.provider || !activity.online()) {
                    AdStage.SETUP_UNAVAILABLE.record()
                    value = localSession
                    // Do not repeatedly reopen a provider privacy form.
                    if (adapter == null && config.channel == DistributionAdChannel.OPPO) return@produceState
                    kotlinx.coroutines.delay(60_000L)
                    continue
                }
                AdStage.READY.record()
                val policy = NativeAdEligibility(providerReady = adapter.provider == config.provider,
                    networkAllowed = networkAllowed, membershipAllowed = eligible, online = activity.online(),
                    foreground = true, adFree = false, busy = false)
                value = NativeAdSession(account, config, NativeAdRouter(listOf(adapter)), policy)
                return@produceState
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                AdStage.SETUP_FAILED.record()
                value = localSession
                kotlinx.coroutines.delay(60_000L)
            }
        }
    }
    return session?.takeIf { it.accountId == account }
}
