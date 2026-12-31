package au.datacube.app.monetization

import au.datacube.app.BuildConfig
import au.datacube.app.auth.SupabaseClient
import kotlinx.coroutines.Dispatchers
import au.datacube.app.auth.accountSessionLock
import au.datacube.app.auth.EncryptedSupabaseSessionManager
import au.datacube.app.DataCubeApp
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.Clock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.URI
import javax.net.ssl.HttpsURLConnection

internal object LocalMembershipClient {
    internal fun parse(raw: String, account: String, channel: DistributionAdChannel = DistributionAdChannel.current(), native: Boolean = false): LocalMembershipStatus {
        require(raw.length <= 16_384)
        val json = JSONObject(raw)
        require(json.getString("userId") == account)
        val plan = json.getString("plan")
        require(plan in setOf("free", "pro", "promo_pro", "premium", "admin"))
        val allowed = native && plan == "free" && channel.provider != null && json.get("adsEnabled") == true
        require(json.get("adsEnabled") == allowed)
        if (allowed) require(json.has("distribution"))
        for (flag in listOf("checkoutEnabled", "rewardsEnabled", "cloudEnabled")) require(json.get(flag) == false)
        // Older servers omit distribution; the local disabled policy remains authoritative.
        if (json.has("distribution")) {
            val distribution = json.getJSONObject("distribution")
            require(distribution.getString("channel") == channel.name.lowercase(java.util.Locale.ROOT))
            require(distribution.has("provider"))
            val provider = if (distribution.isNull("provider")) null else distribution.getString("provider")
            require(provider == channel.provider)
            val updateMode = when (channel) {
                DistributionAdChannel.WEBSITE -> "direct"
                DistributionAdChannel.OPPO -> "store"
                DistributionAdChannel.DEVELOPMENT -> "none"
            }
            require(distribution.getString("updateMode") == updateMode)
            require(distribution.get("adsEnabled") == allowed)
        }
        require(json.has("entitlementEndsAt"))
        val ends = if (json.isNull("entitlementEndsAt")) null else json.getString("entitlementEndsAt")
        return checkedMembership(plan, ends, json.getString("checkedAt"), allowed)
    }

    private fun directMembership(account: String, token: String, channel: DistributionAdChannel, native: Boolean): LocalMembershipStatus {
        // No user ID in the request. The function defaults to auth.uid() from the bearer.
        val row = JSONObject(exchange("/rest/v1/rpc/get_effective_entitlements", token, "{}", direct = true))
        require(row.get("user_id") == account && row.has("entitlement_ends_at"))
        val plan = row.getString("plan")
        require(row.get("has_pro") == (plan != "free"))
        val ends = if (row.isNull("entitlement_ends_at")) null else row.getString("entitlement_ends_at")
        return checkedMembership(plan, ends, row.getString("as_of"), native && channel.provider != null)
    }

    internal class MissingSession : Exception()
    internal class ServiceFailure(status: Int) : MembershipHttpFailure(status)

    private fun current(account: String) = SupabaseClient.auth.currentSessionOrNull()
        ?.takeIf { it.user?.id == account && it.accessToken.isNotBlank() }
        ?: throw MissingSession()

    private suspend fun refresh(account: String, rejected: String): String = accountSessionLock.withLock {
        // The SDK or another membership request may already have rotated the token.
        if (current(account).accessToken == rejected) SupabaseClient.auth.refreshCurrentSession()
        current(account).accessToken
    }

    // Offline workspace restoration can succeed while the SDK has no online session.
    // A missing session cannot be repaired by retrying currentSessionOrNull alone.
    private suspend fun onlineToken(account: String): String {
        val auth = SupabaseClient.auth
        auth.awaitInitialization()
        if (auth.currentSessionOrNull() == null) accountSessionLock.withLock {
            if (auth.currentSessionOrNull() == null) {
                val stored = EncryptedSupabaseSessionManager(DataCubeApp.instance).loadSession()
                    ?.takeIf { it.user?.id == account && it.refreshToken.isNotBlank() &&
                        it.tokenType.equals("bearer", ignoreCase=true) } ?: throw MissingSession()
                if (auth.currentSessionOrNull() == null) {
                    AdStage.SESSION_RECOVERY.record()
                    // Finish persisting a rotated token if navigation cancels this caller.
                    withContext(NonCancellable) {
                        val renewed = auth.refreshSession(refreshToken = stored.refreshToken)
                        if (renewed.user?.id != account || renewed.accessToken.isBlank() ||
                            renewed.refreshToken.isBlank() || renewed.expiresAt <= Clock.System.now())
                            throw MissingSession()
                        if (auth.currentSessionOrNull() == null)
                            auth.importSession(renewed, autoRefresh = true)
                        current(account)
                        AdStage.SESSION_RESTORED.record()
                    }
                }
            }
        }
        val session = current(account)
        return if (session.expiresAt <= Clock.System.now()) refresh(account, session.accessToken)
            else session.accessToken
    }

    suspend fun fetch(account: String, native: Boolean = false): LocalMembershipStatus = withContext(Dispatchers.IO) {
        val token = onlineToken(account)
        val result = withSessionRetry(token, { refresh(account, it) }) {
            request(account, native, it)
        }
        current(account)
        result
    }

    internal class MembershipUnauthorized : Exception()

    internal suspend fun <T> withSessionRetry(
        token: String,
        renew: suspend (String) -> String,
        send: (String) -> T
    ): T = try {
        send(token)
    } catch (_: MembershipUnauthorized) {
        // One replay only. A second rejection must not become a free plan.
        send(renew(token))
    }

    suspend fun rewardSummary(account: String): JSONObject = rewardRequest(account, "action=summary")

    suspend fun reward(account: String, feature: String, action: String): JSONObject {
        val operation = java.util.UUID.randomUUID()
        val channel = DistributionAdChannel.current()
        check(channel.verifiedRewards)
        val payload = "channel=${channel.name.lowercase(java.util.Locale.ROOT)}&feature=$feature&action=$action&operation=$operation&unit=" +
            java.net.URLEncoder.encode(BuildConfig.REWARDED_UNIT, "UTF-8")
        return rewardRequest(account, payload)
    }

    private suspend fun rewardRequest(account: String, payload: String): JSONObject = withContext(Dispatchers.IO) {
        val token = onlineToken(account)
        val response = withSessionRetry(token, { refresh(account, it) }) {
            JSONObject(exchange("/api/rewards", it, payload))
        }
        current(account)
        response
    }

    private fun request(account: String, native: Boolean, token: String): LocalMembershipStatus {
        val channel = DistributionAdChannel.current()
        val declared = channel.name.lowercase(java.util.Locale.ROOT)
        val path = "/api/entitlements/local-membership?channel=" + declared + (if (native) "&native=1" else "")
        return resolveMembership(
            primary = { parse(exchange(path, token), account, channel, native) },
            recover = { failure ->
                if (failure is ServiceFailure) DeliveryTrace.add(AdStage.CHECK_HTTP, code = failure.status)
                else AdStage.CHECK_NETWORK_ERROR.record()
                AdStage.CHECK_DIRECT.record()
                current(account)
                directMembership(account, token, channel, native)
            }
        )
    }

    private fun exchange(path: String, token: String, payload: String? = null, direct: Boolean = false): String {
        val base = URI(if (direct) BuildConfig.SUPABASE_URL else BuildConfig.AUTH_WEBSITE_URL)
        require(base.scheme == "https" && base.host != null && base.userInfo == null &&
            base.rawPath in listOf("", "/") && base.rawQuery == null && base.rawFragment == null)
        val connection = base.resolve(path).toURL().openConnection() as HttpsURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.requestMethod = if (payload == null) "GET" else "POST"
            connection.connectTimeout = 10_000
            connection.readTimeout = 20_000
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("Authorization", "Bearer " + token)
            if (direct) connection.setRequestProperty("apikey", BuildConfig.SUPABASE_ANON_KEY)
            if (payload != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", if (direct) "application/json" else "application/x-www-form-urlencoded")
                val bytes = payload.toByteArray(Charsets.UTF_8)
                connection.setFixedLengthStreamingMode(bytes.size)
                connection.outputStream.use { it.write(bytes) }
            }
            val code = connection.responseCode
            if (code == 401) throw MembershipUnauthorized()
            if (code != 200) throw ServiceFailure(code)
            val raw = connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                val result = StringBuilder()
                val block = CharArray(1024)
                while (true) {
                    val count = reader.read(block)
                    if (count < 0) break
                    require(result.length + count <= 16_384)
                    result.append(block, 0, count)
                }
                result.toString()
            }
            return raw
        } finally { connection.disconnect() }
    }
}
