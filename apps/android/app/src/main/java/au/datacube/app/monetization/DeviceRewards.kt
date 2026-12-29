package au.datacube.app.monetization

import android.content.Context
import java.time.Instant

/** Website only. A local balance is never a server receipt or a paid entitlement.
 * The foreground reward host serializes offers. Refill an exhausted window without
 * moving its deadline, even if the process restarted between uses. */
internal class DeviceRewards(
    private val read: (String) -> String?,
    private val write: (String, String) -> Unit,
    private val now: () -> Long = System::currentTimeMillis
) {
    data class Balance(val left: Int = 0, val end: Instant? = null)

    fun balance(feature: RewardFeature): Balance {
        val raw = read(feature.wire)?.split(':') ?: return Balance()
        if (raw.size != 2) return Balance()
        val end = raw[0].toLongOrNull() ?: return Balance()
        val left = raw[1].toIntOrNull() ?: return Balance()
        val time = now()
        if (left !in 0..5 || end <= time || end > time + WINDOW) return Balance()
        return Balance(left, Instant.ofEpochMilli(end))
    }

    fun request(feature: RewardFeature, verb: String): RewardReply {
        val state = balance(feature)
        if (state.left == 0) return if (verb == "intent")
            RewardReply("ready", state.end, "device")
        else RewardReply("watch", state.end)
        if (verb != "use") return RewardReply("active", state.end)
        write(feature.wire, "${requireNotNull(state.end).toEpochMilli()}:${state.left - 1}")
        return RewardReply("allowed", state.end)
    }

    fun credit(feature: RewardFeature) {
        val state = balance(feature)
        if (state.left != 0) return
        val end = state.end?.toEpochMilli() ?: (now() + WINDOW)
        write(feature.wire, "$end:5")
    }

    /** Use once for a failed local generation. Never carry credit into a later window. */
    fun refundOnFailure(feature: RewardFeature): () -> Unit {
        val original = balance(feature).end
        var used = false
        return {
            if (!used) {
                used = true
                val current = balance(feature)
                if (original != null && current.end == original && current.left < 5)
                    write(feature.wire, "${original.toEpochMilli()}:${current.left + 1}")
            }
        }
    }

    companion object {
        private const val WINDOW = 2L * 60 * 60 * 1000
        fun open(context: Context, account: String): DeviceRewards {
            val prefs = context.getSharedPreferences("au_device_rewards_v1", Context.MODE_PRIVATE)
            return DeviceRewards({ prefs.getString("$account:$it", null) },
                { feature, value -> prefs.edit().putString("$account:$feature", value).apply() })
        }
    }
}
