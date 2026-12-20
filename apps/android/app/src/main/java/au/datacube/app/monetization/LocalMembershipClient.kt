package au.datacube.app.monetization

import au.datacube.app.BuildConfig
import au.datacube.app.auth.SupabaseClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.URI
import java.time.Instant
import javax.net.ssl.HttpsURLConnection

/** Online, display-only. Never use this response as an offline feature grant. */
internal data class LocalMembershipStatus(val plan: String, val endsAt: String?, val checkedAt: String, val nativeAllowed: Boolean = false)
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
        val expiry = ends?.let { Instant.parse(it) }
        val checked = json.getString("checkedAt")
        val checkedInstant = Instant.parse(checked)
        // A contradictory paid snapshot is unknown, not a downgrade to Free.
        // Null expiry is legitimate for existing indefinite entitlements.
        if (plan in setOf("pro", "promo_pro", "premium") && expiry != null) {
            require(expiry.isAfter(checkedInstant))
        }
        return LocalMembershipStatus(plan, ends, checked, allowed)
    }

    suspend fun fetch(account: String, native: Boolean = false): LocalMembershipStatus = withContext(Dispatchers.IO) {
        val session = SupabaseClient.auth.currentSessionOrNull() ?: error("Sign in online")
        require(session.user?.id == account && session.accessToken.isNotBlank())
        val base = URI(BuildConfig.AUTH_WEBSITE_URL)
        require(base.scheme == "https" && base.host != null && base.userInfo == null &&
            base.rawPath in listOf("", "/") && base.rawQuery == null && base.rawFragment == null)
        val channel = DistributionAdChannel.current()
        val declared = channel.name.lowercase(java.util.Locale.ROOT)
        val connection = base.resolve("/api/entitlements/local-membership?channel=" + declared + (if (native) "&native=1" else "")).toURL().openConnection() as HttpsURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.requestMethod = "GET"
            connection.connectTimeout = 10_000
            connection.readTimeout = 10_000
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("Authorization", "Bearer " + session.accessToken)
            check(connection.responseCode == 200)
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
            val status = parse(raw, account, channel, native)
            require(SupabaseClient.auth.currentSessionOrNull()?.user?.id == account)
            status
        } finally { connection.disconnect() }
    }
}
