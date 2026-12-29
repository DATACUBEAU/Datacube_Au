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

    @Test fun retryNeedsEligibilityAndNeverReplaysOrSpends() {
        val host = RewardHost("account")
        host.unavailable()
        host.retry()
        check(host.loadFailed && !host.retrying)
        host.eligible = true
        host.retry()
        host.retry()
        check(host.retrying && !host.loadFailed && !host.busy && !host.showing)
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
            check(offer.needsVideo && offer.message.contains(feature.label) && offer.message.contains("still ends"))
            check(offer.choice.complete(true))
            check(!offer.choice.complete(true))
            yield()
            val retry = checkNotNull(host.prompt)
            check(!retry.needsVideo && retry !== offer && shows == 1 && host.video == null)
            check(retry.choice.complete(true))
            check(result.await())
            check(calls == listOf("use", "intent", "status", "status", "use"))
            check(!host.busy && !host.showing && host.prompt == null && shows == 1)
        }
    }

    @Test fun cancellationReleasesOtherFeaturesAndDoesNotSpendOrShow() = runBlocking {
        val host = RewardHost("account")
        val first = launch(start = CoroutineStart.UNDISPATCHED) {
            host.authorize(RewardFeature.IMAGE, { check(it == "use"); RewardReply("watch") }, { false })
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
            checkNotNull(host.prompt).choice.complete(scenario != "declined")
            yield()
            host.prompt?.choice?.complete(false)
            check(!result.await() && !host.busy && !host.showing)
            check(shows == if (scenario in listOf("failed", "unverified")) 1 else 0)
            check(calls.count { it == "use" } == 1)
            if (scenario == "declined") check(calls == listOf("use"))
        }
    }

    @Test fun dismissalChecksOnceAndOnlyAVerifiedRetryCanSpend() = runBlocking {
        for (retry in listOf(false, true)) {
            val host = RewardHost("account")
            var checks = 0
            var uses = 0
            var shows = 0
            host.preload(RewardVideo {
                shows++
                RewardPlayback.DISMISSED
            }, 0L)
            val result = async(start = CoroutineStart.UNDISPATCHED) {
                host.authorize(RewardFeature.VOICE, request = { verb ->
                    when (verb) {
                        "use" -> if (++uses == 1) RewardReply("watch") else RewardReply("allowed")
                        "intent" -> RewardReply("ready", intent = "ticket")
                        "status" -> if (++checks == 1) RewardReply("watch") else RewardReply("active")
                        else -> error("unexpected request")
                    }
                }, canShow = { true }, now = { 1L })
            }
            checkNotNull(host.prompt).choice.complete(true)
            yield()
            val recheck = checkNotNull(host.prompt)
            check(!recheck.needsVideo && checks == 1 && uses == 1)
            recheck.choice.complete(retry)
            check(result.await() == retry)
            check(shows == 1 && !host.busy && !host.showing)
            check(checks == uses && uses == if (retry) 2 else 1)
        }
    }

    @Test fun missingCallbackRequiresExplicitRecheckAndCannotReplay() = runBlocking {
        for (feature in RewardFeature.entries) for (recheck in listOf(false, true)) {
            val host = RewardHost("account", playbackTimeoutMs = 40L)
            val calls = mutableListOf<String>()
            val callback = CompletableDeferred<RewardPlayback>()
            var shows = 0
            host.preload(RewardVideo { shows++; callback.await() }, 0L)
            val action = async(start = CoroutineStart.UNDISPATCHED) {
                host.authorize(feature, request = { verb ->
                    calls += verb
                    when (verb) {
                        "use" -> if (calls.size == 1) RewardReply("watch") else RewardReply("allowed")
                        "intent" -> RewardReply("ready", intent = "ticket")
                        "status" -> RewardReply("active")
                        else -> error("unexpected request")
                    }
                }, canShow = { true }, now = { 1L })
            }
            val offer = checkNotNull(host.prompt)
            offer.choice.complete(true)
            withTimeout(3_000L) {
                while (host.prompt == null || host.prompt === offer) delay(5L)
            }
            check(!host.showing && host.video == null && shows == 1)
            callback.complete(RewardPlayback.COMPLETED)
            yield()
            check(calls == listOf("use", "intent"))
            val prompt = checkNotNull(host.prompt)
            check(!prompt.needsVideo && prompt.button == "Check again")
            prompt.choice.complete(recheck)
            check(action.await() == recheck)
            check(!host.busy && host.prompt == null && shows == 1)
            check(calls == if (recheck) listOf("use", "intent", "status", "use")
                else listOf("use", "intent"))
        }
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
}
