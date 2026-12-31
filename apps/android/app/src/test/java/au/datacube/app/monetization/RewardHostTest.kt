package au.datacube.app.monetization

import java.time.Instant
import kotlinx.coroutines.*
import org.junit.Test

class RewardHostTest {
    @Test fun verifiedRewardRoutingIsBuildBound() {
        for (channel in DistributionAdChannel.entries) {
            check(!channel.supportsVerifiedRewards(true, "unit"))
            check(!channel.supportsVerifiedRewards(false, " "))
            check(channel.supportsVerifiedRewards(false, "unit") == (channel == DistributionAdChannel.OPPO))
        }
    }

    @Test fun consentRequiresFreshVideoAndEligibility() {
        val host = RewardHost("account")
        host.eligible = true
        host.preload(RewardVideo { error("Must await consent") }, 10L)
        check(host.playable(11L))
        check(!host.playable(1_800_010L))
        host.eligible = false
        check(!host.playable(12L))
    }

    private val deadline = Instant.parse("2026-12-27T14:00:00Z")

    @Test fun oneVideoAndOneDebitAfterDelayedVerificationForEveryFeature() = runBlocking {
        check(RewardFeature.entries.map { it.wire }.toSet() == setOf("image", "voice", "podcast"))
        val host = RewardHost("account")
        for (feature in RewardFeature.entries) {
            val calls = mutableListOf<String>()
            var shows = 0
            host.preload(RewardVideo { id ->
                shows++
                check(id == "ticket")
                RewardPlayback.COMPLETED
            }, 0L)
            val result = async(start = CoroutineStart.UNDISPATCHED) {
                host.authorize(feature, request = { verb ->
                    calls += verb
                    when (verb) {
                        "use" -> if (calls.size == 1) RewardReply("watch", deadline) else RewardReply("allowed")
                        "intent" -> RewardReply("ready", deadline, "ticket")
                        "status" -> if (calls.size == 3) throw java.io.IOException() else RewardReply("active")
                        else -> error("unexpected request")
                    }
                }, canShow = { true }, now = { 10L })
            }
            val offer = checkNotNull(host.prompt)
            check(offer.message.contains(feature.label) && offer.message.contains("until"))
            check(offer.choice.complete(true))
            check(!offer.choice.complete(true))
            check(result.await())
            check(calls == listOf("use", "intent", "status", "status", "use"))
            check(!host.busy && !host.showing && host.prompt == null && shows == 1)
        }
    }

    @Test fun cancellationReleasesOtherFeaturesAndDoesNotSpendOrShow() = runBlocking {
        val host = RewardHost("account")
        host.preload(RewardVideo { error("Cancelled") }, 0L)
        val first = launch(start = CoroutineStart.UNDISPATCHED) {
            host.authorize(RewardFeature.IMAGE, { check(it == "use"); RewardReply("watch") }, { true }, { 1L })
        }
        val prompt = checkNotNull(host.prompt)
        check(!host.authorize(RewardFeature.VOICE, { error("overlapping call") }, { false }))
        first.cancelAndJoin()
        check(!host.busy && host.prompt == null)
        prompt.choice.complete(true)
        for (state in listOf("allowed", "exempt")) {
            check(host.authorize(RewardFeature.PODCAST, { check(it == "use"); RewardReply(state) }, { false }))
        }
        check(host.prompt == null)
    }

    @Test fun staleOffersAndSkippedVideosNeverAuthorize() = runBlocking {
        for (scenario in listOf("expired", "changed", "ineligible", "failed", "unverified", "declined")) {
            val host = RewardHost("account")
            var shows = 0
            val calls = mutableListOf<String>()
            host.preload(RewardVideo {
                shows++
                if (scenario == "failed") RewardPlayback.FAILED else RewardPlayback.COMPLETED
            }, 0L)
            val result = async(start = CoroutineStart.UNDISPATCHED) {
                host.authorize(RewardFeature.IMAGE, request = { verb ->
                    calls += verb
                    when (verb) {
                        "use" -> RewardReply("watch", deadline)
                        "intent" -> RewardReply("ready", if (scenario == "changed") null else deadline, "ticket")
                        else -> throw java.io.IOException()
                    }
                }, canShow = { scenario != "ineligible" }, now = { if (scenario == "expired") 1_800_000L else 1L })
            }
            if (scenario in listOf("ineligible", "expired")) check(host.prompt == null)
            else checkNotNull(host.prompt).choice.complete(scenario != "declined")
            check(!result.await() && !host.busy && !host.showing)
            check(shows == if (scenario in listOf("failed", "unverified")) 1 else 0)
            check(calls.count { it == "use" } == 1)
            if (scenario == "declined") check(calls == listOf("use"))
        }
    }

    @Test fun missingOrDismissedVideoDoesNotBlockOrSpend() = runBlocking {
        for (scenario in listOf("empty", "dismissed", "timeout")) {
            val host = RewardHost("account", playbackTimeoutMs = 50L)
            var shows = 0
            val calls = mutableListOf<String>()
            val late = CompletableDeferred<RewardPlayback>()
            if (scenario != "empty") host.preload(RewardVideo {
                shows++
                if (scenario == "timeout") late.await() else RewardPlayback.DISMISSED
            }, 0L)
            val result = async(start = CoroutineStart.UNDISPATCHED) {
                host.authorize(RewardFeature.VOICE, request = { verb ->
                    calls += verb
                    if (verb == "intent") RewardReply("ready", intent = "ticket") else RewardReply("watch")
                }, canShow = { true }, now = { 1L })
            }
            if (scenario == "empty") check(host.prompt == null)
            else checkNotNull(host.prompt).choice.complete(true)
            check(!withTimeout(3_000L) { result.await() })
            late.complete(RewardPlayback.COMPLETED)
            yield()
            check(!host.busy && !host.showing && host.prompt == null)
            check(shows == if (scenario == "empty") 0 else 1)
            check(calls == if (shows == 0) listOf("use") else listOf("use", "intent"))
        }
    }

    @Test fun lateReceiptDoesNotRequireAnotherVideoOrManualCheck() = runBlocking {
        val host = RewardHost("account")
        var shows = 0
        var granted = false
        val calls = mutableListOf<String>()
        val request: suspend (String) -> RewardReply = { verb ->
            calls += verb
            when (verb) {
                "use" -> RewardReply(if (granted) "allowed" else "watch")
                "intent" -> RewardReply("ready", intent = "ticket")
                else -> RewardReply("watch")
            }
        }
        host.preload(RewardVideo { shows++; RewardPlayback.COMPLETED }, 0L)
        val first = async(start = CoroutineStart.UNDISPATCHED) {
            host.authorize(RewardFeature.IMAGE, request, { true }, { 1L })
        }
        checkNotNull(host.prompt).choice.complete(true)
        check(!withTimeout(8_000L) { first.await() })
        check(calls.count { it == "status" } == 4 && host.prompt == null && !host.busy)
        host.preload(RewardVideo { error("No replay") }, 2L)
        check(!host.authorize(RewardFeature.IMAGE, request, { true }, { 3L }))
        granted = true
        check(host.authorize(RewardFeature.IMAGE, request, { true }, { 4L }))
        check(shows == 1 && calls.count { it == "intent" } == 1 && host.prompt == null)
    }

    @Test fun cancellingDuringPlaybackReleasesHostWithoutDebiting() = runBlocking {
        val host = RewardHost("account")
        val started = CompletableDeferred<Unit>()
        host.preload(RewardVideo { started.complete(Unit); awaitCancellation() }, 0L)
        val calls = mutableListOf<String>()
        val action = launch(start = CoroutineStart.UNDISPATCHED) {
            host.authorize(RewardFeature.IMAGE, request = { verb ->
                calls += verb
                if (verb == "intent") RewardReply("ready", intent = "ticket") else RewardReply("watch")
            }, canShow = { true }, now = { 1L })
        }
        checkNotNull(host.prompt).choice.complete(true)
        withTimeout(3_000L) { started.await() }
        action.cancelAndJoin()
        check(!host.showing && !host.busy && host.prompt == null && host.video == null)
        check(calls == listOf("use", "intent"))
        check(host.authorize(RewardFeature.VOICE, { RewardReply("exempt") }, { false }))
    }
    @Test fun deviceCreditRequiresCompletionAndRefillsUntilOriginalExpiry() = runBlocking {
        val store = mutableMapOf<String,String>()
        var time = 1000L
        fun open() = DeviceRewards(store::get, { k,v -> store[k] = v }, { time })
        val ledger = open()
        val host = RewardHost("free", device=ledger)
        for (feature in RewardFeature.entries) {
            suspend fun runVideo(outcome: RewardPlayback): Boolean {
                host.preload(RewardVideo { outcome }, time)
                val pending = async(start=CoroutineStart.UNDISPATCHED) {
                    host.authorize(feature, { error("Unexpected remote request") }, { true }, { time })
                }
                checkNotNull(host.prompt).choice.complete(true)
                return pending.await()
            }
            check(!runVideo(RewardPlayback.DISMISSED))
            check(!runVideo(RewardPlayback.FAILED))
            check(ledger.balance(feature).left == 0)
            check(runVideo(RewardPlayback.COMPLETED))
            check(open().balance(feature).left == 4)
            val original = requireNotNull(ledger.balance(feature).end)
            check(original.toEpochMilli() == time + 7200000L)
            repeat(4) { check(host.authorize(feature, { error("Unexpected remote request") }, { false })) }
            time += 1800000L
            check(runVideo(RewardPlayback.COMPLETED))
            check(ledger.balance(feature) == DeviceRewards.Balance(4, original))
            val refund = ledger.refundOnFailure(feature)
            refund()
            check(ledger.balance(feature).left == 5)
            ledger.request(feature, "use")
            refund()
            check(ledger.balance(feature).left == 4)
            val late = ledger.refundOnFailure(feature)
            time = original.toEpochMilli()
            late()
            check(ledger.balance(feature).left == 0)
        }
    }

    @Test fun settingsRefillLeavesFiveAndPreservesDeadline() = runBlocking {
        val store = mutableMapOf<String,String>()
        var time = 1000L
        val device = DeviceRewards(store::get, { k,v -> store[k] = v }, { time })
        val host = RewardHost("a", device = device)
        host.eligible = true
        for (feature in RewardFeature.entries) {
            var shows = 0
            suspend fun refill(outcome: RewardPlayback): Boolean =
                host.authorize(feature, { error("website uses local balance") }, { host.eligible },
                    { time }, refillOnly = true, load = { RewardVideo { shows++; outcome } })
            check(!refill(RewardPlayback.DISMISSED))
            check(!refill(RewardPlayback.FAILED))
            check(device.balance(feature).left == 0)
            check(refill(RewardPlayback.COMPLETED))
            val original = device.balance(feature)
            check(original.left == 5 && host.prompt == null)
            check(refill(RewardPlayback.COMPLETED))
            check(shows == 3 && device.balance(feature) == original)
            repeat(5) { check(device.request(feature, "use").state == "allowed") }
            time += 60000L
            check(refill(RewardPlayback.COMPLETED))
            check(device.balance(feature) == original)
        }
    }

    @Test fun settingsJoinsPreloadAndRequiresServerCreditWithoutDebit() = runBlocking {
        val host = RewardHost("a")
        host.eligible = true
        val loaded = CompletableDeferred<RewardVideo>()
        val preload = async(start = CoroutineStart.UNDISPATCHED) { host.obtain({ 1L }) { loaded.await() } }
        val calls = mutableListOf<String>()
        val refill = async(start = CoroutineStart.UNDISPATCHED) {
            host.authorize(RewardFeature.IMAGE, { verb ->
                calls += verb
                when (verb) {
                    "status" -> RewardReply(if (calls.size == 1) "watch" else "active")
                    "intent" -> RewardReply("ready", intent = "id")
                    else -> error("must not debit")
                }
            }, { true }, { 2L }, refillOnly = true, load = { error("duplicate load") })
        }
        check(host.busy)
        loaded.complete(RewardVideo { RewardPlayback.COMPLETED })
        check(preload.await() != null && refill.await())
        check(calls == listOf("status", "intent", "status"))
    }

    @Test fun noFillCanRetryAndLossOfEligibilityBlocksPlayback() = runBlocking {
        val host = RewardHost("a")
        host.eligible = true
        check(host.obtain({ 1L }) { null } == null)
        check(host.obtain({ 1L }) {
            host.eligible = false
            RewardVideo { error("lost eligibility") }
        } == null)
        check(host.video == null)
        host.eligible = true
        check(host.obtain({ 2L }) { RewardVideo { RewardPlayback.COMPLETED } } != null)
    }

    @Test fun cancellingPreloadReleasesWaitingRefillAndAllowsRetry() = runBlocking {
        val host = RewardHost("a")
        host.eligible = true
        val owner = launch(start = CoroutineStart.UNDISPATCHED) {
            host.obtain({ 1L }) { awaitCancellation() }
        }
        val refill = async(start = CoroutineStart.UNDISPATCHED) {
            host.authorize(RewardFeature.VOICE, { RewardReply("watch") }, { true },
                { 2L }, refillOnly = true, load = { error("duplicate load") })
        }
        check(host.busy)
        check(!host.authorize(RewardFeature.PODCAST, { error("overlap") }, { true }, refillOnly = true))
        owner.cancelAndJoin()
        check(!withTimeout(1000L) { refill.await() })
        check(!host.busy && host.video == null)
        check(host.obtain({ 3L }) { RewardVideo { RewardPlayback.COMPLETED } } != null)
    }

    @Test fun settingsSkipsPlaybackIfAnotherDeviceRefilledDuringLoad() = runBlocking {
        val host = RewardHost("a")
        host.eligible = true
        val calls = mutableListOf<String>()
        check(host.authorize(RewardFeature.PODCAST, { verb ->
            calls += verb
            if (verb == "status") RewardReply("watch") else RewardReply("active")
        }, { true }, { 1L }, refillOnly = true, load = {
            RewardVideo { error("already credited") }
        }))
        check(calls == listOf("status", "intent"))
        check(host.playable(2L) && !host.busy)
    }
}
