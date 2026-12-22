package au.datacube.app.monetization

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import java.security.PublicKey
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext
import au.datacube.app.monetization.SyntheticOfflineRewardLedger.Outcome
import au.datacube.app.monetization.SyntheticOfflineRewardLedger.WindowStatus

internal data class OptionalRewardRequest(val feature: RewardFeature, val operationId: String) {
    init { require(operationId.matches(Regex("[A-Za-z0-9_-]{16,128}"))) }
}
internal data class SignedFixtureLease(val payload: String, val signature: String)
internal enum class FixtureRequestResult { COMPLETED, DECLINED, UNAVAILABLE, ALREADY_HANDLED, OPERATION_FAILED }

/** Only the unique SQLite reservation winner may run the optional operation. */
internal suspend fun resumeRequestedOperation(
    ledger: SyntheticOfflineRewardLedger,
    request: OptionalRewardRequest,
    serverNow: () -> Long,
    perform: (OptionalRewardRequest) -> Deferred<Boolean>
): FixtureRequestResult? {
    val caller = currentCoroutineContext()
    // After the feature accepts ownership, navigation can remove the offer while
    // the chat or podcast continues. Settle from the feature's actual outcome.
    return withContext(NonCancellable) {
        caller.ensureActive()
        when (withContext(Dispatchers.IO) { ledger.reserve(request.feature, request.operationId, serverNow()) }) {
            Outcome.RESERVED -> {
                var success = false
                val settled: Outcome
                try {
                    caller.ensureActive()
                    val operation = perform(request)
                    success = try { operation.await() } catch (_: CancellationException) { false }
                } finally {
                    settled = withContext(Dispatchers.IO) {
                        ledger.finish(request.feature, request.operationId, success, serverNow())
                    }
                }
                when (settled) {
                    Outcome.COMMITTED -> FixtureRequestResult.COMPLETED
                    Outcome.RELEASED -> FixtureRequestResult.OPERATION_FAILED
                    else -> FixtureRequestResult.UNAVAILABLE
                }
            }
            Outcome.REJECTED -> null
            else -> FixtureRequestResult.ALREADY_HANDLED
        }
    }
}

/**
 * Debug-only acceptance host. The caller supplies an explicit pending optional request and a scoped
 * ledger. The presentation boundary returns a signed fixture-server response or null on dismissal,
 * no fill or verification failure. An SDK dismissal or client completion alone cannot grant units.
 */
@Composable
internal fun SyntheticRewardOffer(
    request: OptionalRewardRequest?,
    channel: DistributionAdChannel,
    eligibility: NativeAdEligibility,
    ledger: SyntheticOfflineRewardLedger,
    fixtureKey: PublicKey,
    serverNow: () -> Long,
    presentAndAwaitLease: suspend (String, RewardFeature) -> SignedFixtureLease?,
    onGrant: (RewardFeature) -> Unit,
    perform: (OptionalRewardRequest) -> Deferred<Boolean>,
    onFinished: (FixtureRequestResult) -> Unit
) {
    if (request == null) return
    key(ledger, request, channel, fixtureKey) {
        // OPPO's policy on task-completion ads requires a separate publisher decision.
        val allowed by rememberUpdatedState(channel == DistributionAdChannel.WEBSITE &&
            eligibility.providerReady && eligibility.networkAllowed && eligibility.membershipAllowed &&
            eligibility.online && eligibility.foreground && !eligibility.busy && !eligibility.adFree)
        val choice = remember { CompletableDeferred<Boolean>() }
        var offering by remember { mutableStateOf(false) }
        var presentation by remember { mutableStateOf<Deferred<SignedFixtureLease?>?>(null) }

        LaunchedEffect(allowed) {
            if (!allowed) {
                if (offering) choice.complete(false)
                presentation?.cancel()
            }
        }
        LaunchedEffect(Unit) {
            val result = try {
                supervisorScope {
                    val existing = resumeRequestedOperation(ledger, request, serverNow, perform)
                    if (existing != null) return@supervisorScope existing
                    val status = withContext(Dispatchers.IO) { ledger.snapshot(request.feature, serverNow()).status }
                    if (!allowed || status !in setOf(WindowStatus.ABSENT, WindowStatus.EXPIRED)) {
                        return@supervisorScope FixtureRequestResult.UNAVAILABLE
                    }
                    offering = true
                    val accepted = choice.await()
                    offering = false
                    if (!accepted) return@supervisorScope FixtureRequestResult.DECLINED
                    if (!allowed) return@supervisorScope FixtureRequestResult.UNAVAILABLE
                    val offerId = UUID.randomUUID().toString()
                    val response = async { presentAndAwaitLease(offerId, request.feature) }
                    presentation = response
                    val lease = response.await()
                    if (lease == null || !allowed) return@supervisorScope FixtureRequestResult.UNAVAILABLE
                    val installed = withContext(Dispatchers.IO) {
                        ledger.installOffer(lease.payload, lease.signature, fixtureKey, serverNow(), offerId, request.feature)
                    }
                    if (!installed) return@supervisorScope FixtureRequestResult.UNAVAILABLE
                    onGrant(request.feature)
                    resumeRequestedOperation(ledger, request, serverNow, perform) ?: FixtureRequestResult.UNAVAILABLE
                }
            } catch (cancelled: CancellationException) {
                currentCoroutineContext().ensureActive()
                FixtureRequestResult.UNAVAILABLE
            } catch (_: Exception) {
                FixtureRequestResult.UNAVAILABLE
            } finally {
                presentation = null
                offering = false
            }
            currentCoroutineContext().ensureActive()
            onFinished(result)
        }

        if (offering && allowed) {
            val description = when (request.feature) {
                RewardFeature.IMAGE -> "image operations"
                RewardFeature.VOICE -> "voice-note sends"
                RewardFeature.PODCAST -> "podcast generations"
            }
            AlertDialog(
                onDismissRequest = { choice.complete(false) },
                title = { Text("Unlock additional $description") },
                text = { Text("Watch a rewarded video to unlock five additional $description for two hours.") },
                confirmButton = { TextButton(onClick = { choice.complete(true) }) { Text("Watch ad") } },
                dismissButton = { TextButton(onClick = { choice.complete(false) }) { Text("Not now") } }
            )
        }
    }
}
