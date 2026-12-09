package au.datacube.app.monetization

import android.content.Context
import android.util.Base64
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import au.datacube.app.ui.theme.DataCubeTheme
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import au.datacube.app.ui.documents.ChatMessage
import au.datacube.app.ui.documents.DocumentChatSession
import au.datacube.app.ui.voice.RecordedVoiceNote
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class SyntheticRewardOfferTest {
    @get:Rule val rule = createComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val fixture = UUID.randomUUID().toString()
    private val account = UUID.randomUUID().toString()
    private val device = UUID.randomUUID().toString()
    private val ledger = SyntheticOfflineRewardLedger(context, fixture, account, device)
    private val keys = KeyPairGenerator.getInstance("EC").apply {
        initialize(ECGenParameterSpec("secp256r1"))
    }.generateKeyPair()
    private val image = RewardFeature.IMAGE
    private val now = 1_000L
    private val eligible = NativeAdEligibility(true, true, true, true, true, false, false)

    private fun signed(id: String, feature: RewardFeature = image, units: Int = 5): SignedFixtureLease {
        val payload = listOf("AU-REWARD-V2", id, account, device, feature.wire, units, 1, now, now + 7_200_000)
            .joinToString("\n")
        val signature = Signature.getInstance("SHA256withECDSA").run {
            initSign(keys.private)
            update(payload.toByteArray(Charsets.UTF_8))
            Base64.encodeToString(sign(), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        }
        return SignedFixtureLease(payload, signature)
    }

    @After fun clean() {
        ledger.close()
        context.deleteDatabase(SyntheticOfflineRewardLedger.databaseName(fixture))
    }

    private fun awaitOffer() {
        rule.waitUntil(10_000) { rule.onAllNodesWithText("Watch ad").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun requestWaitsForAcceptanceAndSignedGrantBeforeResumingOriginalOperationOnce() {
        val request = OptionalRewardRequest(image, UUID.randomUUID().toString())
        val pending = mutableStateOf<OptionalRewardRequest?>(null)
        val rows = mutableStateOf(ledger.snapshotAll(now))
        val calls = AtomicInteger()
        val featureRuns = AtomicInteger()
        val boundId = AtomicReference<String>()
        val result = AtomicReference<FixtureRequestResult>()
        val serverReply = CompletableDeferred<SignedFixtureLease?>()
        rule.setContent {
            DataCubeTheme {
                SyntheticRewardPanel(rows.value, now)
                SyntheticRewardOffer(pending.value, DistributionAdChannel.WEBSITE, eligible, ledger, keys.public,
                    { now }, { offerId, feature ->
                        assertEquals(image, feature)
                        calls.incrementAndGet()
                        boundId.set(offerId)
                        serverReply.await()
                    }, { feature ->
                        assertEquals(5, ledger.snapshot(feature, now).remaining)
                    }, { resumed ->
                        assertEquals(request, resumed)
                        featureRuns.incrementAndGet()
                        CompletableDeferred(true)
                    }, { outcome ->
                        rows.value = ledger.snapshotAll(now)
                        result.set(outcome)
                        pending.value = null
                    })
            }
        }
        rule.onNodeWithText("Watch ad").assertDoesNotExist()
        rule.runOnIdle { pending.value = request }
        awaitOffer()
        assertEquals(0, calls.get())
        rule.onNodeWithText("Not now").performClick()
        rule.waitUntil(10_000) { result.get() == FixtureRequestResult.DECLINED }
        assertEquals(0, calls.get())
        assertEquals(0, featureRuns.get())

        rule.runOnIdle { result.set(null); pending.value = request }
        awaitOffer()
        rule.onNodeWithText("Watch ad").performClick()
        rule.waitUntil(10_000) { boundId.get() != null }
        assertEquals(0, featureRuns.get())
        assertEquals(0, ledger.snapshot(image, now).remaining)
        serverReply.complete(signed(boundId.get()))
        rule.waitUntil(10_000) { result.get() == FixtureRequestResult.COMPLETED }
        rule.onNodeWithText("Image operations: 4 / 5").assertExists()
        rule.runOnIdle { result.set(null); pending.value = request }
        rule.waitUntil(10_000) { result.get() == FixtureRequestResult.ALREADY_HANDLED }
        assertEquals(1, calls.get())
        assertEquals(1, featureRuns.get())
        assertEquals(4, ledger.snapshot(image, now).remaining)
    }

    @Test fun optionalVoiceAllowanceFollowsTheActualChatHandoff() = runBlocking {
        val voice = RewardFeature.VOICE
        val id = UUID.randomUUID().toString()
        val lease = signed(id, voice)
        assertTrue(ledger.installOffer(lease.payload, lease.signature, keys.public, now, id, voice))
        val session = DocumentChatSession("voice-test-" + id) { _, _ -> "fixture words" }
        val note = File.createTempFile("fixture-note", ".wav", context.cacheDir)
        suspend fun submit(op: OptionalRewardRequest, accepted: Boolean) = withContext(Dispatchers.Main) {
            resumeRequestedOperation(ledger, op, { now }) {
                session.submitVoiceNote(context, RecordedVoiceNote(note, 1)) { words, _, _ ->
                    session.messages.add(ChatMessage(words, emptyList(), false,
                        answer = if (accepted) "fixture answer" else "",
                        generationError = if (accepted) null else "No model"))
                }
            }
        }
        try {
            rule.runOnIdle { session.initialize(context) }
            rule.waitUntil(10_000) { session.historyReady }
            assertEquals(FixtureRequestResult.OPERATION_FAILED,
                submit(OptionalRewardRequest(voice, UUID.randomUUID().toString()), false))
            assertEquals(5, ledger.snapshot(voice, now).remaining)
            val request = OptionalRewardRequest(voice, UUID.randomUUID().toString())
            assertEquals(FixtureRequestResult.COMPLETED, submit(request, true))
            assertEquals(FixtureRequestResult.ALREADY_HANDLED, submit(request, true))
            assertEquals(4, ledger.snapshot(voice, now).remaining)
        } finally {
            session.scope.cancel()
            note.delete()
        }
        Unit
    }

    @Test fun oppoCannotStartARewardedOfferAndInvalidResponsesCannotMintBalances() {
        val request = OptionalRewardRequest(image, UUID.randomUUID().toString())
        val result = AtomicReference<FixtureRequestResult>()
        rule.setContent {
            DataCubeTheme {
                SyntheticRewardOffer(request, DistributionAdChannel.OPPO, eligible, ledger, keys.public,
                    { now }, { _, _ -> error("Unexpected presentation") },
                    { error("Unexpected grant") }, { error("Unexpected operation") }, result::set)
            }
        }
        rule.waitUntil(10_000) { result.get() == FixtureRequestResult.UNAVAILABLE }
        rule.onNodeWithText("Watch ad").assertDoesNotExist()
        val id = UUID.randomUUID().toString()
        val good = signed(id)
        for (invalid in listOf(signed(UUID.randomUUID().toString()), signed(id, RewardFeature.VOICE),
            signed(id, units = 1), good.copy(signature = "invalid"))) {
            assertFalse(ledger.installOffer(invalid.payload, invalid.signature, keys.public, now, id, image))
        }
        assertEquals(0, ledger.snapshot(image, now).remaining)
        assertEquals(0, ledger.snapshot(RewardFeature.VOICE, now).remaining)
    }
}
