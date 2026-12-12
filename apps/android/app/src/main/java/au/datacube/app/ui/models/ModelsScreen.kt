package au.datacube.app.ui.models

import au.datacube.app.ui.common.DataCubeDialog
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import au.datacube.app.ui.common.LocalAuSpotlight
import au.datacube.app.ui.common.TourTarget
import au.datacube.app.ui.common.auTourTarget
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.work.WorkInfo
import au.datacube.app.models.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.CancellationException

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelsScreen(
    installed: (String) -> Boolean,
    onGet: (ModelSpec) -> Unit,
    onImport: (ModelSpec) -> Unit,
    onOpenVault: () -> Unit = {},
    onChooseFolder: () -> Unit = {},
    folderRevision: Int = 0,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    scanDevice: (android.content.Context) -> DeviceCapability = DeviceCapabilityScanner::scan,
    runtimeSdk: Int = android.os.Build.VERSION.SDK_INT,
    onModelsChanged: () -> Unit = {}
) {
    val context = LocalContext.current
    val listState=rememberLazyListState()
    val tourTarget=LocalAuSpotlight.current?.activeTarget
    LaunchedEffect(tourTarget) {
        when(tourTarget) {
            TourTarget.RECOMMEND -> listState.scrollToItem(0)
            TourTarget.FOLDER -> listState.scrollToItem(1)
            else -> Unit
        }
    }
    var device by remember(context) { mutableStateOf(scanDevice(context)) }
    val hasFolder = remember(context, folderRevision) { ModelVaultStore(context).folder() != null }
    var advanced by remember { mutableStateOf(false) }
    var activeRevision by remember { mutableIntStateOf(0) }
    val activeChat = remember(context, activeRevision) { ActiveLocalChatModel(context).selected() }
    val installedIds = remember(activeRevision, folderRevision) { ModelCatalog.models.filter { installed(it.id) }.map { it.id }.toSet() }
    val arm64 = device.architecture == "arm64-v8a"
    val plan = ModelRecommendations.setupPlan(device.ramGb,device.freeStorageGb,
        runtimeSdk,arm64,installedIds)
    val recommendedIds = setOfNotNull(plan.search,plan.chat,plan.voice)
    val readiness = ModelSetupGuide.readiness(context)
    val recommendedCount = recommendedIds.size
    val availableCount = recommendedIds.count { it in installedIds }
    val refreshRecommendations: () -> Unit = {
        device = scanDevice(context)
        activeRevision++
        onModelsChanged()
    }
    var showRecommendedDownloads by remember { mutableStateOf(false) }
    var recommendedWifiOnly by remember { mutableStateOf(true) }
    var batchMessage by remember { mutableStateOf<String?>(null) }
    val downloadManager = remember(context) { VerifiedModelDownloadManager(context) }
    val pendingRecommended = ModelRecommendations.pendingDownloads(plan, installedIds)
    val pendingBytes = pendingRecommended.sumOf { id ->
        VerifiedModelDownloads.find(id)?.maximumBytes ?: 0L
    }
    val requiredBytes = pendingBytes + 1_073_741_824L
    if (showRecommendedDownloads) {
        val canQueue = pendingRecommended.isNotEmpty() &&
            requiredBytes <= device.freeStorageGb.toLong().coerceAtLeast(0L) * 1_073_741_824L
        AlertDialog(
            onDismissRequest = { showRecommendedDownloads = false },
            title = { Text("Recommended models for this phone") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${device.ramGb} GB RAM · ${device.freeStorageGb} GB free · Android $runtimeSdk · ${device.architecture}")
                    if (pendingRecommended.isEmpty()) {
                        Text("There are no additional verified direct-download recommendations. Suitable models may already be installed or require authorized publisher import.")
                    } else {
                        pendingRecommended.forEach { id ->
                            val artifact = VerifiedModelDownloads.find(id)
                            val spec = ModelCatalog.find(id)
                            Text("• ${spec.name} — ${artifact?.displaySize ?: "size unavailable"}")
                        }
                        Text("Combined model download: ${pendingBytes / 1_000_000_000.0} GB. Keep at least 1 GB free for app and document data.",
                            style = MaterialTheme.typography.bodySmall)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = recommendedWifiOnly, onCheckedChange = { recommendedWifiOnly = it })
                            Text("Wi-Fi only")
                        }
                        Text(if (recommendedWifiOnly) "Downloads wait for Wi-Fi or another unmetered connection."
                            else "Mobile data is allowed. Your network provider may charge for data.",
                            style = MaterialTheme.typography.bodySmall)
                        if (!canQueue) Text("Not enough free storage for this recommended batch. Free up space and scan again.",
                            color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                    batchMessage?.let { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall) }
                }
            },
            confirmButton = {
                Button(enabled = canQueue && batchMessage == null, onClick = {
                    val queued = mutableListOf<String>()
                    val failures = mutableListOf<String>()
                    pendingRecommended.forEach { id ->
                        runCatching { downloadManager.start(id, recommendedWifiOnly) }
                            .onSuccess { queued += ModelCatalog.find(id).name }
                            .onFailure { failures += "${ModelCatalog.find(id).name}: ${it.message ?: "could not queue"}" }
                    }
                    batchMessage = buildString {
                        if (queued.isNotEmpty()) append("Queued: ").append(queued.joinToString(", ")).append(". ")
                        if (failures.isNotEmpty()) append("Could not queue: ").append(failures.joinToString("; "))
                    }.ifBlank { "No downloads were queued." }
                    onModelsChanged()
                }) { Text("Confirm and download") }
            },
            dismissButton = {
                TextButton(onClick = { showRecommendedDownloads = false }) {
                    Text(if (batchMessage == null) "Cancel" else "Close")
                }
            }
        )
    }
    Scaffold(modifier = modifier, topBar = {
        TopAppBar(title = { Text("On-device models", fontWeight = FontWeight.Bold) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Outlined.ArrowBack, "Back") } })
    }) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding).testTag("model-list"),
            state=listState,
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.primaryContainer
                ) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Smart Finder · model setup",fontWeight=FontWeight.SemiBold)
                        Text("${device.ramGb} GB RAM · ${device.freeStorageGb} GB free", style = MaterialTheme.typography.bodySmall)
                        if (device.availableRamMiB >= 0) Text("${device.availableRamMiB} MiB available · ${device.cpuCores} CPU cores", style = MaterialTheme.typography.bodySmall)
                        Text(if (device.vulkanAdvertised) "GPU: Vulkan advertised · AU currently uses CPU" else "GPU acceleration: not verified · AU currently uses CPU", style = MaterialTheme.typography.bodySmall)
                        Text("Fit scores estimate hardware suitability, not measured speed. Actual generation speed is measured with a local test.", style = MaterialTheme.typography.bodySmall)
                        Text(ModelSetupGuide.missingText(readiness),style=MaterialTheme.typography.bodySmall)
                        if (recommendedCount > 0) {
                            LinearProgressIndicator(progress={availableCount.toFloat()/recommendedCount},
                                modifier=Modifier.fillMaxWidth())
                            Text("$availableCount of $recommendedCount suggested models installed",
                                style=MaterialTheme.typography.labelSmall)
                        }
                        Button(onClick={ refreshRecommendations(); showRecommendedDownloads=true; batchMessage=null },modifier=Modifier.fillMaxWidth().auTourTarget(TourTarget.RECOMMEND)){
                            Text(ModelSetupGuide.FIND_MODELS)
                        }
                        Text("Suggestions reserve space for model files and documents. Backups are optional and need extra storage.",
                            style=MaterialTheme.typography.bodySmall)

                    }
                }
            }
            item {
                Text("Model folder", style = MaterialTheme.typography.titleMedium)
                OutlinedButton(onClick = onChooseFolder, modifier = Modifier.fillMaxWidth().auTourTarget(TourTarget.FOLDER)) {
                    Icon(Icons.Outlined.FolderOpen, null)
                    Spacer(Modifier.width(8.dp))
                    Text(if (hasFolder) "Change backup folder" else "Choose optional backup folder")
                }
                Text(if (hasFolder) "Your optional model backups are saved here."
                    else "Optional: choose Documents or SD card to save backups. You can download without a backup folder.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            item(key = "recommended-search") {
                Text("1 · EmbeddingGemma · required for semantic document search", style=MaterialTheme.typography.titleMedium)
                val id=plan.search
                if(id!=null) {
                    val spec=ModelCatalog.find(id)
                    ModelCard(spec,{installed(id)},onGet,onImport,
                        canDownload=hasFolder,onChooseFolder=onChooseFolder,
                        onAvailabilityChanged=refreshRecommendations, showImportAction=false, onOpenVault=onOpenVault)
                } else Text(if(runtimeSdk<28)
                    "This Android version uses keyword search." else "No search model fits the current device budget. Keyword search still works.",
                    style=MaterialTheme.typography.bodySmall)
                if(id==null) TextButton(onClick={advanced=true}) { Text("Browse other models") }
            }
            item {
                Text("2 · Chat LLM · required for AU Chat",style=MaterialTheme.typography.titleMedium)
                val id=plan.chat
                if(id!=null) {
                    val spec=ModelCatalog.find(id)
                    ModelCard(spec,{installed(id)},onGet,onImport,
                        canDownload=hasFolder,onChooseFolder=onChooseFolder,
                        isActive=activeChat==id, device=device,
                        onUse={ ActiveLocalChatModel(context).setSelected(id);activeRevision++ },
                        onAvailabilityChanged=refreshRecommendations, showImportAction=false, onOpenVault=onOpenVault)
                } else Text("No compatible chat model fits the current device budget. Free up storage or review other models.",
                    style=MaterialTheme.typography.bodySmall)
            }
            item {
                Text("3 · Voice (optional)",style=MaterialTheme.typography.titleMedium)
                val id=plan.voice
                if(id!=null) {
                    val spec=ModelCatalog.find(id)
                    ModelCard(spec,{installed(id)},onGet,onImport,
                        canDownload=hasFolder,onChooseFolder=onChooseFolder,
                        onAvailabilityChanged=refreshRecommendations, showImportAction=false, onOpenVault=onOpenVault)
                } else Text("Natural offline voices are not recommended for the current device budget.",
                    style=MaterialTheme.typography.bodySmall)
            }
            item {
                OutlinedButton(onClick = onOpenVault, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Outlined.Inventory2, null)
                    Spacer(Modifier.width(8.dp))
                    Text("Open Smart Refresh Store")
                }
                TextButton(onClick = { advanced = !advanced }, modifier = Modifier.fillMaxWidth()) {
                    Text(if (advanced) "Hide other models" else "Other models")
                    Icon(if (advanced) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null)
                }
            }
            if (advanced) {
                val others = ModelCatalog.models.filter { it.id !in recommendedIds }
                listOf("Light models", "Mid-range models", "High-memory models").forEach { group ->
                    val groupModels = others.filter { it.role == ModelRole.GENERATION && ModelPerformance.group(it) == group }
                    if (groupModels.isNotEmpty()) item(key = "group-$group") {
                        Text(group, style = MaterialTheme.typography.titleMedium)
                    }
                    groupModels.forEach { spec ->
                        item(key = spec.id) {
                            ModelCard(spec, { installed(spec.id) }, onGet, onImport,
                                canDownload = hasFolder, onChooseFolder = onChooseFolder,
                                isActive = activeChat == spec.id, device = device,
                                onUse = { ActiveLocalChatModel(context).setSelected(spec.id); activeRevision++ },
                                onAvailabilityChanged = refreshRecommendations)
                        }
                    }
                }
                others.filter { it.role != ModelRole.GENERATION }.forEach { spec ->
                    item(key = spec.id) {
                        ModelCard(spec, { installed(spec.id) }, onGet, onImport,
                            canDownload = hasFolder, onChooseFolder = onChooseFolder,
                            isActive = activeChat == spec.id,
                            onUse = {
                                ActiveLocalChatModel(context).setSelected(spec.id)
                                activeRevision++
                            }, onAvailabilityChanged=refreshRecommendations)
                    }
                }
            }
        }
    }
}

@Composable
private fun ModelCard(
    model: ModelSpec,
    installed: () -> Boolean,
    onGet: (ModelSpec) -> Unit,
    onImport: (ModelSpec) -> Unit,
    canDownload: Boolean,
    onChooseFolder: () -> Unit,
    isActive: Boolean = false,
    onUse: () -> Unit = {},
    onAvailabilityChanged: () -> Unit = {},
    device: DeviceCapability? = null,
    showImportAction: Boolean = true,
    onOpenVault: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val downloader = remember(context) { VerifiedModelDownloadManager(context) }
    val verified = remember(model.id) { VerifiedModelDownloads.find(model.id) }
    val changes = remember(model.id) {
        if (verified != null) downloader.observe(model.id) else null
    }
    val works by (changes?.collectAsState(initial = emptyList()) ?: remember {
        mutableStateOf(emptyList<WorkInfo>())
    })
    val work = works.firstOrNull {
        it.state == WorkInfo.State.RUNNING || it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.BLOCKED
    } ?: works.lastOrNull()
    val working = work?.state == WorkInfo.State.RUNNING ||
        work?.state == WorkInfo.State.ENQUEUED || work?.state == WorkInfo.State.BLOCKED
    val backupJobs = remember(context) { ModelVaultBackupJobs(context) }
    val backupFlow = remember(model.id) { backupJobs.observe(model.id) }
    val backupInfos by backupFlow.collectAsState(initial = emptyList())
    val backupWork = backupInfos.firstOrNull { !it.state.isFinished } ?: backupInfos.lastOrNull()
    val backupActive = backupWork?.state?.isFinished == false
    val complete = installed()
    var healthMessage by remember(model.id, complete) { mutableStateOf<String?>(null) }
    var checkingHealth by remember(model.id, complete) { mutableStateOf(false) }
    var speedRevision by remember(model.id) { mutableIntStateOf(0) }
    var speedJob by remember(model.id) { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var speedRunning by remember(model.id) { mutableStateOf(false) }
    var speedMessage by remember(model.id) { mutableStateOf<String?>(null) }
    var deleteOpen by remember(model.id) { mutableStateOf(false) }
    var deletionStatus by remember(model.id) { mutableStateOf<String?>(null) }
    var deleting by remember(model.id) { mutableStateOf(false) }
    LaunchedEffect(model.id, complete) { if(complete) onAvailabilityChanged() }
    var chooseNetwork by remember(model.id) { mutableStateOf(false) }
    var backupRequested by remember(model.id) { mutableStateOf(false) }
    var revision by remember(model.id) { mutableIntStateOf(0) }
    var queueMessage by remember(model.id) { mutableStateOf("Queued · starting download") }
    var queueError by remember(model.id) { mutableStateOf<String?>(null) }
    var changingNetwork by remember(model.id) { mutableStateOf(false) }
    val paused = remember(revision, work?.state) { verified != null && downloader.paused(model.id) }
    val percent = work?.progress?.getInt(VerifiedModelDownloadWorker.KEY_PROGRESS, -1) ?: -1
    val error = work?.outputData?.getString(VerifiedModelDownloadWorker.KEY_ERROR)

    LaunchedEffect(work?.id, work?.state, work?.constraints, revision) {
        val current = work ?: return@LaunchedEffect
        if (current.state == WorkInfo.State.ENQUEUED && current.constraints.requiresBatteryNotLow()) {
            try {
                downloader.updateQueued(model.id, current.id)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { queueError = "Could not update the existing queue. Pause and resume to retry." }
        }
        if (current.state == WorkInfo.State.ENQUEUED || current.state == WorkInfo.State.BLOCKED) {
            while (true) {
                queueMessage = downloader.queuedMessage(current)
                delay(2_000)
            }
        }
    }
    fun selectNetwork(wifiOnly: Boolean) {
        val queued = work?.takeIf { it.state == WorkInfo.State.ENQUEUED }
        if (queued != null) {
            changingNetwork = true
            chooseNetwork = false
            scope.launch {
                try {
                    downloader.updateQueued(model.id, queued.id, wifiOnly)
                    queueError = null
                    revision += 1
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { queueError = "Could not change the download network. Pause and resume to retry." }
                finally { changingNetwork = false }
            }
        } else {
            downloader.start(model.id, wifiOnly, backup = backupRequested && canDownload)
            revision += 1
            chooseNetwork = false
        }
    }

    if (deleteOpen && complete) {
        var checking by remember { mutableStateOf(true) }
        var backupFound by remember { mutableStateOf(false) }
        var backupStatus by remember { mutableStateOf("Checking the selected backup folder…") }
        var confirmWithoutBackup by remember { mutableStateOf(false) }
        val vault = remember(context) { ModelVaultStore(context) }
        LaunchedEffect(model.id, canDownload) {
            checking = true
            try {
                val archive = if (canDownload) vault.latestArchive(model.id) else null
                backupFound = archive != null
                backupStatus = if (archive != null) "Backup ZIP found: " + archive.filename + ". Presence does not prove integrity."
                    else "No backup found in the selected folder. You can still delete without backing up."
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { backupStatus = "Could not check the backup folder. You can back up first or delete anyway." }
            finally { checking = false }
        }
        DataCubeDialog(
            onDismissRequest = { if (!deleting) deleteOpen = false },
            title = { Text("Delete " + model.name + "?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("This removes the installed model from this phone and frees its storage. Your saved backups, documents and chats will not be deleted.")
                    Text("AU may need another compatible model until you restore or download this one again.")
                    if (checking) LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text(backupStatus, style = MaterialTheme.typography.bodySmall)
                    if (backupFound) ModelBackupCheck(model.id)
                    OutlinedButton(enabled = !checking && !deleting, modifier = Modifier.fillMaxWidth(), onClick = {
                        deleteOpen = false
                        if (canDownload) {
                            runCatching { ModelVaultBackupJobs(context).start(model.id) }
                                .onSuccess { deletionStatus = "Backup started. Return here after it finishes to delete the installed model." }
                                .onFailure { deletionStatus = it.message ?: "Could not start backup." }
                        } else onChooseFolder()
                    }) { Text(if (canDownload) "Back up first" else "Choose folder to back up") }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = confirmWithoutBackup, onCheckedChange = { confirmWithoutBackup = it }, enabled = !deleting)
                        Text("I understand I may need to download the model again.")
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = confirmWithoutBackup && !checking && !deleting, onClick = {
                    deleting = true
                    scope.launch {
                        try {
                            val cleaned = ModelRemoval.remove(context, model.id)
                            deletionStatus = if (cleaned) "Installed model deleted. Backups are unchanged."
                                else "Model removed from AU, but Android could not reclaim all its files."
                            deleteOpen = false
                            onAvailabilityChanged()
                        } catch (failure: Exception) {
                            deletionStatus = failure.message ?: "Could not delete the model."
                            deleteOpen = false
                        } finally { deleting = false }
                    }
                }, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
                    Text(if (deleting) "Deleting…" else "Delete installed model")
                }
            },
            dismissButton = { TextButton(onClick = { deleteOpen = false }, enabled = !deleting) { Text("Cancel") } }
        )
    }

    if (chooseNetwork && verified != null) {
        DataCubeDialog(
            onDismissRequest = { chooseNetwork = false },
            title = { Text("Download " + model.name + "?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(verified.displaySize + " · " + verified.license + ". Installed locally. A backup is optional.")
                    if (work?.state != WorkInfo.State.ENQUEUED) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = backupRequested && canDownload, onCheckedChange = { backupRequested = it }, enabled = canDownload)
                            Text("Also save a backup (requires extra space)")
                        }
                        if (!canDownload) TextButton(onClick = { chooseNetwork = false; onChooseFolder() }) { Text("Choose optional backup folder") }
                    }
                }
            },
            confirmButton = {
                Column {
                    Button(onClick = {
                        selectNetwork(true)
                    }, modifier = Modifier.fillMaxWidth()) { Text("Wi-Fi only") }
                    TextButton(onClick = {
                        selectNetwork(false)
                    }, modifier = Modifier.fillMaxWidth()) { Text("Allow mobile data") }
                }
            },
            dismissButton = { TextButton(onClick = { chooseNetwork = false }) { Text("Not now") } }
        )
    }

    Surface(modifier=Modifier.testTag("model-card-" + model.id), shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), tonalElevation = 1.dp) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(model.name, fontWeight = FontWeight.SemiBold)
                    Text(model.description, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall)
                }
                if (complete && !working) Icon(Icons.Outlined.CheckCircle, "Installed",
                    tint = MaterialTheme.colorScheme.primary)
            }
            Text(
                when {
                    working && complete -> "Installed · saving external backup"
                    complete -> when (model.role) {
                        ModelRole.EMBEDDING -> if (model.id == au.datacube.app.data.rag.LocalEmbeddingRuntime.MODEL_ID) "Installed · runtime verified during indexing" else "Installed · adapter not enabled"
                        ModelRole.VOICE -> "Ready for Podcast"
                        ModelRole.GENERATION -> if (isActive) "Active chat model" else "Installed"
                    }
                    verified != null -> verified.displaySize + " · " + verified.license
                    else -> "Suggested RAM: " + model.minRamGb + " GB+"
                }, style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (model.role == ModelRole.GENERATION && device != null) {
                val fit = ModelPerformance.fit(model, device, complete)
                val measured = remember(model.id, complete, device, speedRevision) { ModelSpeedHistory(context).read(model.id) }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Device fit · ${fit.label}", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                    Text("${fit.percent}%", style = MaterialTheme.typography.labelMedium)
                }
                LinearProgressIndicator(progress = { fit.percent / 100f }, modifier = Modifier.fillMaxWidth(),
                    color = if (fit.percent >= 80) Color(0xFF228B45) else if (fit.percent >= 60) Color(0xFFD18B00) else MaterialTheme.colorScheme.error)
                Text(fit.reason, style = MaterialTheme.typography.bodySmall)
                Text(if (measured == null) "Response time: not measured · run a speed test after installation"
                    else "Last warm short reply: ${measured.firstVisibleMs} ms first output · ${measured.totalMs} ms total",
                    style = MaterialTheme.typography.bodySmall)
                if (verified == null) Text("Candidate only · download and activation disabled until verified.", style = MaterialTheme.typography.bodySmall)
                else if (VerifiedModelDownloads.isExperimental(model.id)) Text("Experimental · expected checksum pinned. Test on your phone before relying on this model. Not automatically selected.", style = MaterialTheme.typography.bodySmall)
                if (verified?.directDownload == false) Text("Authorized import only. Follow the applicable model license and publisher requirements.", style = MaterialTheme.typography.bodySmall)
            }
            if (complete && !working && model.id == au.datacube.app.data.rag.LocalEmbeddingRuntime.MODEL_ID) {
                OutlinedButton(enabled = !checkingHealth, onClick = {
                    checkingHealth = true
                    healthMessage = null
                    scope.launch {
                        try {
                            val dimensions = au.datacube.app.data.rag.LocalEmbeddingRuntime.healthCheck(context)
                            healthMessage = "Runtime verified · $dimensions dimensions"
                        } catch (cancelled: kotlinx.coroutines.CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            healthMessage = "Runtime test failed: " + (error.message ?: "Search unavailable").take(180)
                        } finally { checkingHealth = false }
                    }
                }, modifier = Modifier.fillMaxWidth()) {
                    Text(if (checkingHealth) "Testing real embeddings…" else "Test search model")
                }
                healthMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
            if (complete && verified != null && model.role == ModelRole.GENERATION && isActive) {
                OutlinedButton(modifier = Modifier.fillMaxWidth(), enabled = !working, onClick = {
                    if (speedRunning) speedJob?.cancel()
                    else {
                        speedRunning = true
                        speedMessage = null
                        speedJob = scope.launch {
                            try {
                                au.datacube.app.data.rag.AuInferenceDiagnostics.run(context) { sample ->
                                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main.immediate) {
                                        speedMessage = (if (sample.warm) "Warm" else "Loaded") +
                                            " · first visible output ${sample.firstVisibleMs} ms · total ${sample.totalMs} ms"
                                        speedRevision++
                                    }
                                }
                            } catch (cancelled: CancellationException) { throw cancelled }
                            catch (error: Exception) { speedMessage = "Speed test failed: " + (error.message ?: "Model unavailable").take(180) }
                            finally { speedRunning = false }
                        }
                    }
                }) { Text(if (speedRunning) "Cancel speed test" else "Test response speed") }
                if (speedRunning) LinearProgressIndicator(Modifier.fillMaxWidth())
                speedMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
            if (complete && verified != null && model.role == ModelRole.GENERATION && !isActive) {
                Button(onClick = onUse, modifier = Modifier.fillMaxWidth()) { Text(if (VerifiedModelDownloads.isExperimental(model.id)) "Try experimental chat model" else "Use for AU Chat") }
            }
            deletionStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            if (complete && backupActive) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(backupWork?.progress?.getString(ModelVaultBackupWorker.KEY_STAGE) ?: "Preparing optional backup", style = MaterialTheme.typography.bodySmall)
            }
            if (complete && !working) {
                OutlinedButton(modifier = Modifier.fillMaxWidth(), enabled = !deleting && !speedRunning && !backupActive, onClick = { deleteOpen = true }) {
                    Icon(Icons.Outlined.Delete, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Delete installed model", color = MaterialTheme.colorScheme.error)
                }
            }
            if (working) {
                Text(if (work?.state == WorkInfo.State.RUNNING)
                    work.progress.getString(VerifiedModelDownloadWorker.KEY_STAGE) ?: "Downloading"
                    else queueMessage,
                    style = MaterialTheme.typography.bodySmall)
                if (percent >= 0) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        LinearProgressIndicator(progress = { percent / 100f }, modifier = Modifier.weight(1f))
                        Spacer(Modifier.width(9.dp))
                        Text(percent.toString() + "%", style = MaterialTheme.typography.labelSmall)
                    }
                } else if (work?.state == WorkInfo.State.RUNNING) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                if (work?.state == WorkInfo.State.ENQUEUED && !complete) {
                    OutlinedButton(onClick = { chooseNetwork = true }, enabled = !changingNetwork,
                        modifier = Modifier.fillMaxWidth()) { Text("Change download network") }
                }
                queueError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { scope.launch { downloader.pause(model.id); revision += 1 } },
                        modifier = Modifier.weight(1f)) { Text("Pause") }
                    TextButton(
                        onClick = { scope.launch { downloader.cancel(model.id); revision += 1 } },
                        modifier = Modifier.weight(1f)) { Text("Cancel") }
                }
            } else if (complete && verified != null) {
                ModelBackupCheck(model.id, refreshKey = listOf(work?.id, work?.state, backupWork?.id, backupWork?.state))
                if (!error.isNullOrBlank() && work?.state == WorkInfo.State.FAILED) {
                    Text(error, color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall)
                }
                OutlinedButton(onClick = {
                    if (canDownload) {
                        downloader.start(model.id, wifiOnly = false, backup = true)
                        revision += 1
                    } else onChooseFolder()
                }, enabled = !backupActive, modifier = Modifier.fillMaxWidth()) {
                    Text(if (!canDownload) "Choose backup folder"
                        else "Back up again")
                }
            } else if (!complete && paused && verified != null) {
                Text("Paused. Partial download retained.", style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        downloader.resume(model.id)
                        revision += 1
                    }, modifier = Modifier.weight(1f)) { Text("Resume") }
                    OutlinedButton(
                        onClick = { scope.launch { downloader.cancel(model.id); revision += 1 } },
                        modifier = Modifier.weight(1f)) { Text("Remove partial") }
                }
            } else if (!complete) {
                if (!error.isNullOrBlank() && work?.state == WorkInfo.State.FAILED) {
                    Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                if (verified?.directDownload == true) {
                    Button(onClick = {
                        backupRequested = false; chooseNetwork = true
                    }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Outlined.Download, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(if (work?.state == WorkInfo.State.FAILED) "Retry download" else "Download")
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { onGet(model) }, modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 8.dp)) { Text("Publisher") }
                    if (showImportAction) {
                        OutlinedButton(onClick = { onImport(model) }, enabled = model.role != ModelRole.GENERATION || verified != null, modifier = Modifier.weight(1f).testTag("import-" + model.id),
                            contentPadding = PaddingValues(horizontal = 8.dp)) { Text(if (verified?.directDownload == false) "Import authorized file" else "Import files") }
                    } else {
                        OutlinedButton(onClick = onOpenVault, modifier = Modifier.weight(1f).testTag("restore-" + model.id),
                            contentPadding = PaddingValues(horizontal = 8.dp)) { Text("Restore model") }
                    }
                }
            }
        }
    }
}
