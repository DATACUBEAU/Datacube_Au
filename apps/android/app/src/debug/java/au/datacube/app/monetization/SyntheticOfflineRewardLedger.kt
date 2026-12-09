package au.datacube.app.monetization

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.security.PublicKey

/**
 * Debug-only fixture storage. The supplied time must come from a simulated
 * authoritative server, never a production device clock. No provider SDK,
 * production entitlement, endpoint, or core-learning gate uses this ledger.
 * SQLite transactions serialize the balance, replay receipt and clock watermark.
 */
internal class SyntheticOfflineRewardLedger(
    context: Context, fixtureId: String, account: String, device: String
) : java.io.Closeable {
    private val idPattern = Regex("[A-Za-z0-9_-]{16,128}")
    private val scope: String
    private val helper: SQLiteOpenHelper
    private val accountId = account
    private val deviceId = device

    init {
        require(listOf(fixtureId, account, device).all { idPattern.matches(it) })
        scope = "$account:$device"
        helper = object : SQLiteOpenHelper(context.applicationContext, databaseName(fixtureId), null, 1) {
            override fun onCreate(db: SQLiteDatabase) {
                db.execSQL("CREATE TABLE clock (scope TEXT PRIMARY KEY, last_now INTEGER NOT NULL)")
                db.execSQL("CREATE TABLE windows (scope TEXT NOT NULL, feature TEXT NOT NULL, lease_id TEXT NOT NULL, sequence INTEGER NOT NULL, issued INTEGER NOT NULL, expires INTEGER NOT NULL, units INTEGER NOT NULL, remaining INTEGER NOT NULL CHECK(remaining >= 0 AND remaining <= units), PRIMARY KEY(scope,feature))")
                db.execSQL("CREATE TABLE operations (scope TEXT NOT NULL, feature TEXT NOT NULL, op_id TEXT NOT NULL, sequence INTEGER NOT NULL, status TEXT NOT NULL CHECK(status IN ('reserved','committed','released')), PRIMARY KEY(scope,feature,op_id))")
            }
            override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
                error("Unsupported synthetic ledger schema")
            }
        }
    }

    enum class Outcome { RESERVED, ALREADY_RESERVED, COMMITTED, RELEASED, REJECTED }
    enum class WindowStatus { ACTIVE, ABSENT, EXPIRED, UNAVAILABLE }
    data class Snapshot(val remaining: Int, val issuedAt: Long?, val expiresAt: Long?, val status: WindowStatus)
    private data class Window(val sequence: Long, val issued: Long, val expires: Long, val units: Int, val remaining: Int)
    private data class Operation(val sequence: Long, val status: Outcome)

    private fun <T> transaction(now: Long, fallback: T, block: (SQLiteDatabase) -> T): T = runCatching {
        if (now !in 1L..9_007_199_254_740_991L) return fallback
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            val previous = db.rawQuery("SELECT last_now FROM clock WHERE scope=?", arrayOf(scope)).use {
                if (it.moveToFirst()) it.getLong(0) else 0L
            }
            if (now < previous) return fallback
            db.insertWithOnConflict("clock", null, ContentValues().apply {
                put("scope", scope); put("last_now", now)
            }, SQLiteDatabase.CONFLICT_REPLACE).also { check(it != -1L) }
            val result = block(db)
            db.setTransactionSuccessful()
            result
        } finally { db.endTransaction() }
    }.getOrDefault(fallback)

    private fun window(db: SQLiteDatabase, feature: RewardFeature): Window? =
        db.rawQuery("SELECT sequence,issued,expires,units,remaining FROM windows WHERE scope=? AND feature=?",
            arrayOf(scope, feature.wire)).use {
            if (!it.moveToFirst()) null else Window(it.getLong(0),it.getLong(1),it.getLong(2),it.getInt(3),it.getInt(4))
        }

    private fun operation(db: SQLiteDatabase, feature: RewardFeature, op: String): Operation? =
        db.rawQuery("SELECT sequence,status FROM operations WHERE scope=? AND feature=? AND op_id=?",
            arrayOf(scope,feature.wire,op)).use {
            if (!it.moveToFirst()) null else Operation(it.getLong(0), Outcome.valueOf(it.getString(1).uppercase(java.util.Locale.ROOT)))
        }

    fun install(payload: String, signature: String, fixtureKey: PublicKey, serverNow: Long): Boolean {
        val lease = OfflineLeaseVerifier.verifySynthetic(payload,signature,fixtureKey,accountId,deviceId,serverNow) ?: return false
        return installVerified(lease, serverNow)
    }

    /** A completed test offer delivers a full grant for its own one-time challenge. */
    fun installOffer(payload: String, signature: String, fixtureKey: PublicKey, serverNow: Long,
        offerId: String, feature: RewardFeature): Boolean {
        val lease = OfflineLeaseVerifier.verifySynthetic(payload, signature, fixtureKey, accountId, deviceId, serverNow)
            ?: return false
        if (lease.id != offerId || lease.feature != feature || lease.units != 5) return false
        return installVerified(lease, serverNow)
    }

    private fun installVerified(lease: VerifiedOfflineLease, serverNow: Long): Boolean {
        return transaction(serverNow,false) { db ->
            val prior = window(db,lease.feature)
            if (prior != null && (lease.sequence <= prior.sequence || serverNow < prior.expires || lease.issuedAt < prior.expires))
                return@transaction false
            db.insertWithOnConflict("windows",null,ContentValues().apply {
                put("scope",scope); put("feature",lease.feature.wire); put("lease_id",lease.id)
                put("sequence",lease.sequence); put("issued",lease.issuedAt); put("expires",lease.expiresAt)
                put("units",lease.units); put("remaining",lease.units)
            },SQLiteDatabase.CONFLICT_REPLACE).also { check(it != -1L) }
            true
        }
    }

    private fun snapshot(db: SQLiteDatabase, feature: RewardFeature, now: Long): Snapshot {
        val current = window(db,feature) ?: return Snapshot(0,null,null,WindowStatus.ABSENT)
        return when {
            now < current.issued -> Snapshot(0,null,null,WindowStatus.UNAVAILABLE)
            now >= current.expires -> Snapshot(0,current.issued,current.expires,WindowStatus.EXPIRED)
            else -> Snapshot(current.remaining,current.issued,current.expires,WindowStatus.ACTIVE)
        }
    }

    fun snapshot(feature: RewardFeature, serverNow: Long): Snapshot =
        transaction(serverNow,Snapshot(0,null,null,WindowStatus.UNAVAILABLE)) { db ->
            snapshot(db,feature,serverNow)
        }

    /** One authoritative clock watermark and one transaction for the entire UI.
     * Storage failure or rollback cannot present a partially trusted balance. */
    fun snapshotAll(serverNow: Long): Map<RewardFeature, Snapshot> =
        transaction(serverNow,RewardFeature.entries.associateWith {
            Snapshot(0,null,null,WindowStatus.UNAVAILABLE)
        }) { db ->
            RewardFeature.entries.associateWith { snapshot(db,it,serverNow) }
        }

    /** Only a fresh RESERVED authorizes the simulated operation. */
    fun reserve(feature: RewardFeature, operationId: String, serverNow: Long): Outcome =
        transaction(serverNow,Outcome.REJECTED) { db ->
            if (!idPattern.matches(operationId)) return@transaction Outcome.REJECTED
            operation(db,feature,operationId)?.let {
                return@transaction if (it.status == Outcome.RESERVED) Outcome.ALREADY_RESERVED else it.status
            }
            val current = window(db,feature) ?: return@transaction Outcome.REJECTED
            if (serverNow !in current.issued until current.expires || current.remaining < 1) return@transaction Outcome.REJECTED
            // Fixture storage is bounded; never erase receipts to make room.
            val count = db.rawQuery("SELECT COUNT(*) FROM operations WHERE scope=? AND feature=?",arrayOf(scope,feature.wire)).use {
                check(it.moveToFirst()); it.getLong(0)
            }
            if (count >= 4096) return@transaction Outcome.REJECTED
            check(db.update("windows",ContentValues().apply { put("remaining",current.remaining-1) },
                "scope=? AND feature=?",arrayOf(scope,feature.wire)) == 1)
            db.insertOrThrow("operations",null,ContentValues().apply {
                put("scope",scope); put("feature",feature.wire); put("op_id",operationId)
                put("sequence",current.sequence); put("status","reserved")
            })
            Outcome.RESERVED
        }

    fun finish(feature: RewardFeature, operationId: String, success: Boolean, serverNow: Long): Outcome =
        transaction(serverNow,Outcome.REJECTED) { db ->
            if (!idPattern.matches(operationId)) return@transaction Outcome.REJECTED
            val prior = operation(db,feature,operationId) ?: return@transaction Outcome.REJECTED
            if (prior.status != Outcome.RESERVED) return@transaction prior.status
            val current = window(db,feature)
            if (!success && current != null && prior.sequence == current.sequence &&
                serverNow in current.issued until current.expires) {
                check(current.remaining < current.units)
                check(db.update("windows",ContentValues().apply { put("remaining",current.remaining+1) },
                    "scope=? AND feature=?",arrayOf(scope,feature.wire)) == 1)
            }
            val result = if (success) Outcome.COMMITTED else Outcome.RELEASED
            check(db.update("operations",ContentValues().apply { put("status",result.name.lowercase(java.util.Locale.ROOT)) },
                "scope=? AND feature=? AND op_id=?",arrayOf(scope,feature.wire,operationId)) == 1)
            result
        }

    override fun close() = helper.close()

    companion object {
        internal fun databaseName(fixtureId: String) = "au-synthetic-v2-$fixtureId.db"
    }
}
