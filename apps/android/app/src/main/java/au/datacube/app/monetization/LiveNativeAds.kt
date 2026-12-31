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

internal fun Context.hostActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.hostActivity()
    else -> null
}

internal fun Context.online(): Boolean {
    val manager = getSystemService(ConnectivityManager::class.java) ?: return false
    val network = manager.getNetworkCapabilities(manager.activeNetwork) ?: return false
    // A failed Android connectivity probe need not mean the membership server is
    // unreachable. Still require a verified HTTPS response before initializing.
    return network.canReachMembership()
}

private fun NetworkCapabilities.canReachMembership(): Boolean =
    hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
        !hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL)

private fun ConnectivityManager.reachableNetwork(): Network? =
    activeNetwork?.takeIf { getNetworkCapabilities(it)?.canReachMembership() == true }

// Observe only while a supported screen is resumed. A new reachable network
// cancels stale loads and rechecks membership before another request.
@Composable
private fun rememberAdNetwork(activity: Activity): Network? {
    val manager = activity.getSystemService(ConnectivityManager::class.java) ?: return null
    var reachable by remember(activity) {
        mutableStateOf(manager.reachableNetwork())
    }
    DisposableEffect(activity) {
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                reachable = network.takeIf {
                    capabilities.canReachMembership()
                }
            }

            override fun onLost(network: Network) {
                if (reachable == network) reachable = null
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
    return reachable
}

private fun Context.choices() = getSharedPreferences("au_native_choices_v1", Context.MODE_PRIVATE)
private var consentRevision by mutableIntStateOf(0)
internal val adPrivacyRevision: Int get() = consentRevision

@Composable
internal fun NativeAdPrivacy(account: String) {
    val activity = LocalContext.current.hostActivity() ?: return
    val prefs = activity.choices()
    val restricted = remember(account, consentRevision) { !prefs.getBoolean(account, true) }
    if (restricted) TextButton(onClick = {
        // Only an explicit user action can undo a refusal saved by older releases.
        // Retain this explicit choice so it can be withdrawn again.
        prefs.edit().putBoolean(account, true).apply()
        consentRevision++
    }) { Text("Allow ads") }
    if (!restricted) TextButton(onClick = {
        prefs.edit().putBoolean(account, false).apply()
        consentRevision++
    }) { Text("Withdraw ad consent") }
    if (!restricted) TextButton(onClick = {
        runCatching { AdProvider.privacy(activity) { consentRevision++ } }
    }) { Text("Ad choices") }
}

internal val LocalMembership = compositionLocalOf<MembershipView?> { null }

// One foreground check feeds both Settings and every ad placement.
@Composable
internal fun rememberMembershipCache(account: String): MembershipCache {
    val auth by au.datacube.app.auth.SupabaseClient.auth.sessionStatus.collectAsState()
    val onlineAccount = (auth as? io.github.jan.supabase.auth.status.SessionStatus.Authenticated)?.session?.user?.id
    return remember(account, onlineAccount) { MembershipCache { android.os.SystemClock.elapsedRealtime() } }
}

@Composable
internal fun rememberMembership(account: String, visible: Boolean, cache: MembershipCache): MembershipView {
    DisposableEffect(account) { onDispose { DeliveryTrace.clear() } }
    val activity = LocalContext.current.hostActivity() ?: return MembershipView(account)
    val state by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    if (!visible || state != Lifecycle.State.RESUMED) return MembershipView(account)
    val network = rememberAdNetwork(activity)
    return key(account, activity, network, cache) {
        val result by produceState(MembershipView(account)) {
            var retry = 5_000L
            while (true) {
                if (!activity.online()) {
                    value = MembershipView(account, pending = "Offline")
                    AdStage.OFFLINE.record()
                    kotlinx.coroutines.delay(5_000L)
                    continue
                }
                try {
                    val entry = cache.read {
                        AdStage.CHECKING.record()
                        LocalMembershipClient.fetch(account, native = true)
                    }
                    val status = entry.status
                    value = MembershipView(account, status)
                    when {
                        status.nativeAllowed -> AdStage.ELIGIBLE
                        status.plan == "free" -> AdStage.EDITION_DISABLED
                        else -> AdStage.ACCOUNT_EXCLUDED
                    }.record()
                    retry = 5_000L
                    kotlinx.coroutines.delay(cache.remaining(entry).coerceAtLeast(1_000L))
                } catch (e: CancellationException) {
                    throw e
                } catch (failure: Exception) {
                    val stage = when (failure) {
                        is LocalMembershipClient.MembershipUnauthorized -> AdStage.CHECK_AUTH
                        is LocalMembershipClient.MissingSession -> AdStage.CHECK_SESSION
                        is LocalMembershipClient.ServiceFailure -> AdStage.CHECK_HTTP
                        is java.net.SocketTimeoutException -> AdStage.CHECK_TIMEOUT
                        is java.io.IOException -> AdStage.CHECK_NETWORK_ERROR
                        is org.json.JSONException, is IllegalArgumentException -> AdStage.CHECK_INVALID
                        else -> AdStage.CHECK_FAILED
                    }
                    stage.record()
                    if (failure is LocalMembershipClient.ServiceFailure)
                        DeliveryTrace.add(stage, code=failure.status)
                    val signIn = stage == AdStage.CHECK_AUTH || stage == AdStage.CHECK_SESSION
                    value = MembershipView(account, pending = when {
                        signIn -> "Sign in again"
                        stage == AdStage.CHECK_INVALID -> "Check failed"
                        else -> "Retrying…"
                    })
                    kotlinx.coroutines.delay(retry)
                    retry = (retry * 2).coerceAtMost(300_000L)
                }
            }
        }
        result
    }
}

@Composable
internal fun rememberProductionAds(account: String, membership: MembershipView): NativeAdSession? {
    if (BuildConfig.DEBUG || !membership.allowsAdsFor(account)) return null
    if (BuildConfig.NATIVE_APP_ID.isBlank()) {
        LaunchedEffect(Unit) { AdStage.CONFIG_MISSING.record() }
        return null
    }
    val activity = LocalContext.current.hostActivity() ?: return null
    val config = remember { NativeAdConfiguration.current().copy(mode = AdServingMode.LIVE) }
    val networkAllowed = remember(account, consentRevision) { activity.choices().getBoolean(account, true) }
    if (!networkAllowed) {
        LaunchedEffect(account) { AdStage.PRIVACY_BLOCKED.record() }
        return null
    }
    return key(account, activity, consentRevision) {
        productionSession(account, activity, config, networkAllowed, membership.allowsAdsFor(account))
    }
}

@Composable
private fun productionSession(account: String, activity: Activity, config: NativeAdConfiguration,
    networkAllowed: Boolean, eligible: Boolean): NativeAdSession? {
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
                    value = null
                    // Do not repeatedly reopen a provider privacy form.
                    if (returned && adapter == null && config.channel == DistributionAdChannel.OPPO) return@produceState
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
                value = null
                kotlinx.coroutines.delay(60_000L)
            }
        }
    }
    val live = session
    if (live != null) {
        DisposableEffect(live) { onDispose { live.preloads.close() } }
        LaunchedEffect(live) { live.preloads.warm(live) }
    }
    return session?.takeIf { it.accountId == account }
}
