package au.datacube.app.monetization

import android.content.Context
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import au.datacube.app.monetization.SyntheticOfflineRewardLedger.Outcome

@RunWith(AndroidJUnit4::class)
class SyntheticOfflineRewardLedgerTest {
    @Test fun durableWindowsPreserveReceiptsAndRejectRollbackAndStacking() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val fixture = UUID.randomUUID().toString()
        val account = UUID.randomUUID().toString()
        val device = UUID.randomUUID().toString()
        val keys = KeyPairGenerator.getInstance("EC").apply {
            initialize(ECGenParameterSpec("secp256r1"))
        }.generateKeyPair()
        val start = 1000L
        val expiry = start + 7_200_000L
        val image = RewardFeature.IMAGE
        val op = "operation_fixture_01"
        val late = "operation_fixture_02"
        fun newLedger(a: String = account, d: String = device) = SyntheticOfflineRewardLedger(context,fixture,a,d)
        fun grant(feature: RewardFeature, sequence: Long, issued: Long): Pair<String,String> {
            val payload = listOf("AU-REWARD-V2",UUID.randomUUID().toString(),account,device,
                feature.wire,"5",sequence.toString(),issued.toString(),(issued+7_200_000L).toString()).joinToString("\n")
            val sig = Signature.getInstance("SHA256withECDSA").run {
                initSign(keys.private); update(payload.toByteArray(Charsets.UTF_8))
                Base64.encodeToString(sign(),Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
            }
            return payload to sig
        }
        val first = grant(image,1,start)
        val second = grant(image,2,expiry)
        try {
            newLedger().use { ledger ->
                for (feature in RewardFeature.entries) {
                    val (payload,sig) = if (feature == image) first else grant(feature,1,start)
                    assertTrue(ledger.install(payload,sig,keys.public,start))
                    assertEquals(5,ledger.snapshot(feature,start).remaining)
                }
                assertEquals(Outcome.RESERVED,ledger.reserve(image,op,start))
                assertEquals(Outcome.ALREADY_RESERVED,ledger.reserve(image,op,start))
                val all = ledger.snapshotAll(start)
                assertEquals(4,all.getValue(image).remaining)
                assertEquals(5,all.getValue(RewardFeature.VOICE).remaining)
                assertEquals(5,all.getValue(RewardFeature.PODCAST).remaining)
                assertTrue(all.values.all { it.status == SyntheticOfflineRewardLedger.WindowStatus.ACTIVE })
                assertTrue(all.values.all { it.expiresAt == expiry })
                val (payload,sig) = grant(image,2,start+1)
                assertFalse(ledger.install(payload,sig,keys.public,start+1))
                assertFalse(ledger.install(first.first,first.second,keys.public,start+1))
            }
            newLedger().use { reopened ->
                assertEquals(Outcome.ALREADY_RESERVED,reopened.reserve(image,op,start+1))
                assertEquals(Outcome.REJECTED,reopened.reserve(image,"rollback_fixture_01",start))
                assertTrue(reopened.snapshotAll(start).values.all {
                    it.status == SyntheticOfflineRewardLedger.WindowStatus.UNAVAILABLE && it.remaining == 0
                })
                assertEquals(Outcome.RELEASED,reopened.finish(image,op,false,start+1))
                assertEquals(Outcome.RELEASED,reopened.finish(image,op,false,start+1))
                assertEquals(5,reopened.snapshot(image,start+1).remaining)
                assertEquals(Outcome.RESERVED,reopened.reserve(image,late,expiry-1))
                assertEquals(0,reopened.snapshot(image,expiry).remaining)
                assertTrue(reopened.snapshotAll(expiry).values.all {
                    it.status == SyntheticOfflineRewardLedger.WindowStatus.EXPIRED && it.remaining == 0
                })
                assertTrue(reopened.install(second.first,second.second,keys.public,expiry))
                assertEquals(Outcome.RELEASED,reopened.finish(image,late,false,expiry))
                assertEquals(5,reopened.snapshot(image,expiry).remaining)
                assertEquals(Outcome.RELEASED,reopened.reserve(image,op,expiry))
            }
            newLedger(UUID.randomUUID().toString()).use { other ->
                assertEquals(0,other.snapshot(image,expiry).remaining)
                assertTrue(other.snapshotAll(expiry).values.all {
                    it.status == SyntheticOfflineRewardLedger.WindowStatus.ABSENT
                })
                assertFalse(other.install(second.first,second.second,keys.public,expiry))
            }
            newLedger(d=UUID.randomUUID().toString()).use { other ->
                assertEquals(0,other.snapshot(image,expiry).remaining)
                assertTrue(other.snapshotAll(expiry).values.all {
                    it.status == SyntheticOfflineRewardLedger.WindowStatus.ABSENT
                })
                assertFalse(other.install(second.first,second.second,keys.public,expiry))
            }
            val executor = Executors.newFixedThreadPool(3)
            try {
                val futures = (1..6).map { n -> executor.submit<Outcome> {
                    newLedger().use { it.reserve(image,"concurrent_fixture_$n",expiry) }
                } }
                val results = futures.map { it.get(20,TimeUnit.SECONDS) }
                assertEquals(5,results.count { it == Outcome.RESERVED })
                assertEquals(1,results.count { it == Outcome.REJECTED })
            } finally { executor.shutdownNow() }
            // A committed receipt must survive close/reopen and reject a later
            // attempted refund, including after a subsequent grant.
            val committed = "concurrent_fixture_" + (1..6).first { n ->
                newLedger().use { it.reserve(image,"concurrent_fixture_$n",expiry) } == Outcome.ALREADY_RESERVED
            }
            newLedger().use {
                assertEquals(0,it.snapshot(image,expiry).remaining)
                assertEquals(Outcome.COMMITTED,it.finish(image,committed,true,expiry))
            }
            newLedger().use {
                assertEquals(Outcome.COMMITTED,it.reserve(image,committed,expiry))
                assertEquals(Outcome.COMMITTED,it.finish(image,committed,false,expiry))
                assertEquals(0,it.snapshot(image,expiry).remaining)
                val nextStart = expiry + 7_200_000L
                val third = grant(image,3,nextStart)
                assertTrue(it.install(third.first,third.second,keys.public,nextStart))
                assertEquals(Outcome.COMMITTED,it.reserve(image,committed,nextStart))
                assertEquals(Outcome.COMMITTED,it.finish(image,committed,false,nextStart))
                assertEquals(5,it.snapshot(image,nextStart).remaining)
            }
        } finally { context.deleteDatabase(SyntheticOfflineRewardLedger.databaseName(fixture)) }
    }
}
