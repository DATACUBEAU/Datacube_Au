package au.datacube.app.ui.profile

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Update
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.work.WorkInfo
import au.datacube.app.BuildConfig
import au.datacube.app.monetization.DistributionAdChannel
import au.datacube.app.monetization.DistributionInstallInfo
import au.datacube.app.updates.AndroidUpdateManager
import au.datacube.app.updates.AndroidUpdateRelease
import au.datacube.app.updates.AndroidUpdateDownloads
import au.datacube.app.updates.InstallStatus
import au.datacube.app.updates.chooseUpdateForRefresh
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** WorkManager owns transfer lifetime; reopening this screen restores the saved request. */
@Composable
fun UpdateSettingsCard() {
    val context = LocalContext.current
    val installInfo = remember(context) { DistributionInstallInfo.read(context) }
    val channel = installInfo.channel
    if (!channel.usesDirectUpdater) {
        Surface(color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            shape = RoundedCornerShape(20.dp)) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("App updates", style = MaterialTheme.typography.titleMedium)
                Text("Installed: " + BuildConfig.VERSION_NAME, style = MaterialTheme.typography.bodySmall)
                Text(channel.updateLabel, style = MaterialTheme.typography.bodyMedium)
                Text(installInfo.installerLabel, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(if (channel == DistributionAdChannel.OPPO) "Check for updates in OPPO App Market. Your documents and model downloads remain managed by AU." else "Public APK downloads are disabled for this build.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        return
    }
    val scope = rememberCoroutineScope()
    val downloads = remember(context) { AndroidUpdateDownloads(context) }
    val workFlow = remember(downloads) { downloads.observe() }
    val works by workFlow.collectAsState(initial = emptyList())
    var release by remember { mutableStateOf(downloads.selected()) }
    var checking by remember { mutableStateOf(false) }
    var submitting by remember { mutableStateOf(false) }
    var installing by remember { mutableStateOf(false) }
    var cancelling by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var needsPermission by remember { mutableStateOf(false) }
    val active = works.firstOrNull { !it.state.isFinished }
    val downloading = active != null
    val selected = downloads.selected()
    val current = if (downloading) selected ?: release else release ?: selected
    val last = works.firstOrNull { it.state == WorkInfo.State.FAILED && current != null &&
        (AndroidUpdateDownloads.releaseTag(current.versionCode) in it.tags ||
            (selected?.versionCode == current.versionCode && it.tags.none { tag -> tag.startsWith("apk-release-") })) }
    // A worker only succeeds after full checksum, version, package and signer verification.
    val complete = current != null && !downloading &&
        AndroidUpdateManager.existingDownload(context, current)
    val percent = active?.progress?.getInt(AndroidUpdateDownloads.KEY_PERCENT, -1) ?: -1
    val busy = checking || submitting || installing || cancelling || downloading

    fun check(explicit: Boolean = false) {
        if (busy) return
        checking = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) { AndroidUpdateManager.cleanupInstalled(context) }
                val saved = downloads.selected()
                // Initial restoration is immediate. Explicit refresh must actually
                // check the catalog even when a previous request was saved.
                if (saved != null && !explicit) {
                    release = saved
                    status = ""
                } else {
                    val ready = saved != null && withContext(Dispatchers.IO) {
                        AndroidUpdateManager.existingDownload(context, saved)
                    }
                    val found = AndroidUpdateManager.check(context)
                    release = chooseUpdateForRefresh(saved, ready, found)
                    status = when {
                        ready && saved != null && found != null && found.versionCode > saved.versionCode ->
                            "A newer version is available. Your verified download is retained for installation."
                        release == null -> "Your version is up to date."
                        else -> ""
                    }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { status = error.message ?: "Update check failed. Try again." }
            finally { checking = false }
        }
    }
    LaunchedEffect(Unit) { check() }

    Surface(color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("App updates", style = MaterialTheme.typography.titleMedium)
            Text("Installed: " + BuildConfig.VERSION_NAME + " · Updates preserve your documents and app settings.",
                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            Text(channel.updateLabel, style = MaterialTheme.typography.bodyMedium)
            Text(installInfo.installerLabel, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (downloading) {
                if (active?.state == WorkInfo.State.RUNNING && percent in 0..99) {
                    LinearProgressIndicator(progress = { percent / 100f }, modifier = Modifier.fillMaxWidth())
                } else LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(when {
                    active?.state != WorkInfo.State.RUNNING -> if ((active?.runAttemptCount ?: 0) > 0) "Connection interrupted · waiting to retry" else "Queued · waiting for Android, network or storage"
                    percent < 0 -> "Connecting to the release server…"
                    percent >= 100 -> "Verifying downloaded APK"
                    else -> "$percent% downloaded · safe to leave this screen"
                }, style = MaterialTheme.typography.labelSmall)
                OutlinedButton(modifier = Modifier.fillMaxWidth(), enabled = !cancelling, onClick = {
                    cancelling = true
                    scope.launch {
                        try { downloads.cancel(); status = "Download stopped. Saved bytes are retained for retry." }
                        catch (cancelled: CancellationException) { throw cancelled }
                        catch (failure: Exception) { status = failure.message ?: "Could not stop download." }
                        finally { cancelling = false }
                    }
                }) { Text(if (cancelling) "Stopping…" else "Stop download") }
            } else if (checking || submitting || installing || cancelling) LinearProgressIndicator(Modifier.fillMaxWidth())
            val detail = when {
                status.isNotBlank() -> status
                complete -> "Update downloaded. Install whenever you are ready."
                downloading -> "Download continues independently of this screen."
                last != null -> last.outputData.getString(AndroidUpdateDownloads.KEY_ERROR)
                    ?: "Download interrupted. Tap Download to retry."
                current != null -> "Version ${current.versionName} is ready to download."
                else -> ""
            }
            if (detail.isNotBlank()) Text(detail, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (current != null) {
                Text("Version ${current.versionName} · Full APK · " + (current.sizeBytes / (1024 * 1024)) + " MiB",
                    style = MaterialTheme.typography.labelSmall)
                Button(modifier = Modifier.fillMaxWidth(), enabled = !busy, onClick = {
                    scope.launch {
                        try {
                            status = ""
                            if (complete) {
                                installing = true
                                when (AndroidUpdateManager.launchInstaller(context, current)) {
                                    InstallStatus.OPENED_INSTALLER -> status = "Approve installation in Android. The APK is retained until installation."
                                    InstallStatus.PERMISSION_REQUIRED -> {
                                        needsPermission = true
                                        status = "Android requires permission to install updates from AU."
                                    }
                                }
                            } else {
                                submitting = true
                                downloads.start(current)
                                release = current
                            }
                        } catch (cancelled: CancellationException) { throw cancelled }
                        catch (error: Exception) { status = error.message ?: "Update could not be started." }
                        finally { submitting = false; installing = false }
                    }
                }) {
                    Icon(if (complete) Icons.Outlined.Update else Icons.Outlined.Download, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(if (complete) "Install verified update" else if (downloading) "Downloading…" else "Download update")
                }
            }
            if (needsPermission) OutlinedButton(modifier = Modifier.fillMaxWidth(),
                onClick = { AndroidUpdateManager.openInstallPermissionSettings(context) }) {
                Text("Allow Android installation, then return")
            }
            Text("Downloads continue in the background. Installation requires your approval.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(onClick = { check(explicit = true) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("Check for updates") }
        }
    }
}
