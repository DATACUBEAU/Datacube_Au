package au.datacube.app.ui.models

import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.work.WorkInfo
import au.datacube.app.models.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

/** User-owned portable archives, readable again after the user selects the folder. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelVaultScreen(
    folderRevision: Int,
    installedRevision: Int,
    installed: (String) -> Boolean,
    onChooseFolder: () -> Unit,
    onRestoreArchive: (Uri) -> Unit,
    onOpenArchive: () -> Unit,
    onBack: () -> Unit,
    highlightRestore: Boolean = false,
    onRestoreHighlightConsumed: () -> Unit = {}
) {
    val context = LocalContext.current
    val vault = remember(context) { ModelVaultStore(context) }
    val jobs = remember(context) { ModelVaultBackupJobs(context) }
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val listState = rememberLazyListState()
    var refresh by remember { mutableIntStateOf(0) }
    var archives by remember { mutableStateOf<List<ModelVaultStore.Archive>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    val installedModels = ModelCatalog.models.filter { installed(it.id) }
    val folder = remember(folderRevision) { vault.folder() }
    LaunchedEffect(folderRevision, refresh, installedRevision) {
        loading = folder != null
        archives = if (folder == null) emptyList() else {
            runCatching { vault.archives() }.onFailure {
                snackbar.showSnackbar(it.message ?: "Could not read this model folder.")
            }.getOrDefault(emptyList())
        }
        loading = false
    }
    LaunchedEffect(highlightRestore, archives.size, loading, installedModels.size) {
        if (highlightRestore && !loading) {
            val emptyInstalledPlaceholder = if (installedModels.isEmpty()) 1 else 0
            val target = if (archives.isNotEmpty()) 3 + installedModels.size + emptyInstalledPlaceholder
                else 4 + installedModels.size + emptyInstalledPlaceholder
            snapshotFlow { listState.layoutInfo.totalItemsCount }.first { it > target }
            listState.animateScrollToItem(target)
            delay(8_000)
            onRestoreHighlightConsumed()
        }
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Smart Refresh Store", fontWeight = FontWeight.Bold) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Outlined.ArrowBack, "Back") } }
            )
        },
        snackbarHost = { SnackbarHost(snackbar) }
    ) { insets ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(insets),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            state = listState
        ) {
            item {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    shape = RoundedCornerShape(18.dp)
                ) {
                    Column(Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Backup location", fontWeight = FontWeight.SemiBold)
                        Text(
                            if (folder == null) "Choose Documents, an SD card or a supported cloud folder."
                            else "Folder connected. Archives here can survive uninstall.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall
                        )
                        Button(onClick = onChooseFolder, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Outlined.FolderOpen, null)
                            Spacer(Modifier.width(8.dp))
                            Text(if (folder == null) "Choose folder" else "Change folder")
                        }
                    }
                }
            }
            item {
                Text("Back up installed models", style = MaterialTheme.typography.titleMedium)
                Text("Check your saved ZIP or back up again if it is missing.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
            if (installedModels.isEmpty()) {
                item { Text("No model files installed yet.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            } else {
                installedModels.forEach { spec ->
                    item(key = spec.id) {
                        VaultModelRow(
                            spec = spec,
                            canBackup = folder != null,
                            jobs = jobs,
                            onFinished = { refresh += 1 },
                            onError = { message -> scope.launch { snackbar.showSnackbar(message) } }
                        )
                    }
                }
            }
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Restore or update models", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    TextButton(onClick = { refresh += 1 }, enabled = folder != null) { Text("Refresh") }
                }
                if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            if (archives.isEmpty() && !loading) {
                item {
                    Text(if (folder == null) "Choose a folder to see saved models."
                        else "No DataCube AU model archives in this folder.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            archives.forEach { archive ->
                item(key = archive.uri.toString()) {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        color = MaterialTheme.colorScheme.surface
                    ) {
                        Column(Modifier.fillMaxWidth().padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Outlined.Inventory2, null, tint = MaterialTheme.colorScheme.primary)
                                Spacer(Modifier.width(8.dp))
                                Text(archive.preview.labels.joinToString(", "), fontWeight = FontWeight.Medium,
                                    modifier = Modifier.weight(1f))
                            }
                            Text(archive.filename, style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("${archive.preview.totalBytes / (1024L * 1024L)} MB of model files",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            ModelBackupCheck(archive.preview.modelIds.first(), archive = archive,
                                refreshKey = refresh)
                            if (highlightRestore && archive == archives.firstOrNull()) {
                                Button(onClick = {
                                    onRestoreHighlightConsumed()
                                    onRestoreArchive(archive.uri)
                                }, modifier = Modifier.fillMaxWidth().testTag("highlighted-restore-model")) {
                                    Text("Restore model")
                                }
                            } else {
                                OutlinedButton(onClick = { onRestoreArchive(archive.uri) },
                                    modifier = Modifier.fillMaxWidth()) {
                                    Text("Restore model")
                                }
                            }
                        }
                    }
                }
            }
            item {
                if (highlightRestore && archives.isEmpty()) {
                    Button(onClick = {
                        onRestoreHighlightConsumed()
                        onOpenArchive()
                    }, modifier = Modifier.fillMaxWidth().testTag("highlighted-select-model-archive")) {
                        Text("Select another model archive")
                    }
                } else {
                    OutlinedButton(onClick = onOpenArchive, modifier = Modifier.fillMaxWidth()) {
                        Text("Select another model archive")
                    }
                }
                Text("After reinstalling, choose your folder again. Models are restored into private storage before inference.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun VaultModelRow(
    spec: ModelSpec,
    canBackup: Boolean,
    jobs: ModelVaultBackupJobs,
    onFinished: () -> Unit,
    onError: (String) -> Unit
) {
    val flow = remember(spec.id) { jobs.observe(spec.id) }
    val infos by flow.collectAsState(initial = emptyList())
    val work = infos.firstOrNull { it.state == WorkInfo.State.RUNNING || it.state == WorkInfo.State.ENQUEUED }
        ?: infos.lastOrNull()
    val active = work?.state == WorkInfo.State.RUNNING || work?.state == WorkInfo.State.ENQUEUED
    val written = work?.progress?.getLong(ModelVaultBackupWorker.KEY_WRITTEN, -1L) ?: -1L
    val total = work?.progress?.getLong(ModelVaultBackupWorker.KEY_TOTAL, -1L) ?: -1L
    val percentage = if (total > 0 && written >= 0)
        (written * 100.0 / total).toInt().coerceIn(0, 100) else null
    LaunchedEffect(work?.id, work?.state) {
        if (work?.state == WorkInfo.State.SUCCEEDED) onFinished()
    }
    Surface(
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        color = MaterialTheme.colorScheme.surface
    ) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(spec.name, fontWeight = FontWeight.SemiBold)
            if (!active) ModelBackupCheck(spec.id, refreshKey = work?.id to work?.state)
            if (active) {
                if (percentage != null) {
                    LinearProgressIndicator(progress = { percentage / 100f }, modifier = Modifier.fillMaxWidth())
                } else {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                Text(
                    (work?.progress?.getString(ModelVaultBackupWorker.KEY_STAGE) ?: "Preparing model archive") +
                        (percentage?.let { " · $it%" } ?: ""),
                    style = MaterialTheme.typography.bodySmall
                )
                OutlinedButton(onClick = { jobs.cancel(spec.id) }) { Text("Cancel") }
            } else {
                if (work?.state == WorkInfo.State.FAILED) {
                    Text(work.outputData.getString(ModelVaultBackupWorker.KEY_ERROR) ?: "Backup failed",
                        color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                Button(
                    onClick = { runCatching { jobs.start(spec.id) }.onFailure {
                        onError(it.message ?: "Could not back up this model.")
                    } },
                    enabled = canBackup,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Outlined.SaveAlt, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(if (work?.state == WorkInfo.State.SUCCEEDED) "Back up again" else "Back up")
                }
            }
        }
    }
}
