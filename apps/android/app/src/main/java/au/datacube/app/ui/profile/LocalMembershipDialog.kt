package au.datacube.app.ui.profile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.unit.dp
import au.datacube.app.monetization.LocalMembershipClient
import au.datacube.app.monetization.LocalMembershipStatus
import au.datacube.app.ui.common.DataCubeDialog
import kotlinx.coroutines.CancellationException

@Composable
internal fun LocalMembershipDialog(account: String, onClose: () -> Unit) {
    var status by remember(account) { mutableStateOf<LocalMembershipStatus?>(null) }
    var request by remember(account) { mutableIntStateOf(0) }
    var busy by remember(account) { mutableStateOf(false) }
    var error by remember(account) { mutableStateOf(false) }
    LaunchedEffect(account, request) {
        if (request == 0) return@LaunchedEffect
        busy = true
        status = null
        error = false
        try { status = LocalMembershipClient.fetch(account) }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { error = true }
        finally { busy = false }
    }
    DataCubeDialog(
        onDismissRequest = onClose,
        title = { Text("Membership status") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Local study remains available. New AU Pro purchases are coming soon.")
                if (busy) CircularProgressIndicator()
                if (error) Text("Could not verify your plan. Connect to the internet and sign in again if needed.")
                status?.let { verified ->
                    val label = when (verified.plan) {
                        "free" -> "AU Free"
                        "pro" -> "Existing Pro"
                        "promo_pro" -> "Promotional Pro"
                        "premium" -> "Existing Premium"
                        else -> "Administrator"
                    }
                    Text(label, style = MaterialTheme.typography.titleMedium)
                    verified.endsAt?.let { Text("Entitlement ends: " + it, style = MaterialTheme.typography.bodySmall) }
                    Text("Status checked: " + verified.checkedAt, style = MaterialTheme.typography.bodySmall)
                    Text("Online snapshot only. Check again for current status; no offline entitlement is issued.", style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = { TextButton(onClick = { request += 1 }, enabled = !busy) { Text("Check status") } },
        dismissButton = { TextButton(onClick = onClose) { Text("Close") } }
    )
}
