package au.datacube.app.ui.documents

import au.datacube.app.ui.common.DataCubeDialog
import au.datacube.app.ui.common.AuSpotlightState
import au.datacube.app.ui.common.AuSpotlightOverlay
import au.datacube.app.ui.common.LocalAuSpotlight
import au.datacube.app.ui.common.TourTarget
import au.datacube.app.ui.common.auTourTarget
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.clearAndSetSemantics
import au.datacube.app.schedule.AuScheduleDialog
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.lerp
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import au.datacube.app.data.LocalDocument
import au.datacube.app.ui.theme.DataCubeColors
import au.datacube.app.ui.theme.dataCubeBackdrop

private val workspaceTabs = listOf(
    "AU Chat",
    "Smart Note",
    "Prediction",
    "Practice",
    "Podcast"
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DocumentWorkspaceScreen(
    document: LocalDocument,
    extractionStatus: String?,
    extractionProgress: Double?,
    extractionError: String?,
    textPreview: String?,
    previewTruncated: Boolean,
    previewLoading: Boolean,
    previewError: String?,
    onBack: () -> Unit,
    onOpenModels: () -> Unit = {},
    initialPrompt: String? = null,
    initialTab: Int = 0,
    accountId: String? = null,
    collectionId: String? = null,
    collectionDocuments: List<LocalDocument> = emptyList(),
    initialThreadId: String? = null
) {
    var selectedTab by rememberSaveable(document.id, initialTab, initialThreadId) { mutableIntStateOf(initialTab.coerceIn(0, workspaceTabs.lastIndex)) }
    var previousTools by rememberSaveable(document.id, initialTab) { mutableStateOf(intArrayOf()) }
    fun openTool(index: Int) {
        if (index == selectedTab) return
        previousTools = (previousTools + selectedTab).takeLast(40).toIntArray()
        selectedTab = index
    }
    var menuExpanded by remember(document.id) { mutableStateOf(false) }
    var immersive by remember(document.id) { mutableStateOf(false) }
    var newChatToken by remember(document.id) { mutableIntStateOf(0) }
    var chatHistoryOpen by remember(document.id) { mutableStateOf(false) }
    var showDetails by remember(document.id) { mutableStateOf(false) }
    var schedulesOpen by remember(document.id) { mutableStateOf(false) }
    var scheduleTitle by remember(document.id) { mutableStateOf("Review " + document.name) }
    val context=LocalContext.current
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val guidePrefs=remember(context) { context.getSharedPreferences("au_document_guide",android.content.Context.MODE_PRIVATE) }
    var offerTools by rememberSaveable(accountId,document.id) { mutableStateOf(false) }
    var guideTools by rememberSaveable(accountId,document.id) { mutableStateOf(false) }
    val toolsSpotlight=remember(document.id) { AuSpotlightState() }
    LaunchedEffect(accountId,previewLoading,textPreview.isNullOrBlank(),initialPrompt) {
        if(accountId!=null && !previewLoading && !textPreview.isNullOrBlank() &&
            initialPrompt.isNullOrBlank() && initialThreadId.isNullOrBlank() && !guidePrefs.getBoolean(accountId,false)) {
            offerTools=true
        }
    }
    fun closeToolsOffer(start:Boolean) {
        accountId?.let { guidePrefs.edit().putBoolean(it,true).apply() }
        offerTools=false
        guideTools=start
        menuExpanded=false
    }
    if(offerTools) DataCubeDialog(
        onDismissRequest={closeToolsOffer(false)},
        title={Text("Explore document tools?")},
        text={Text("See where AU Chat, Smart Note, Prediction, Practice and Podcast are located.")},
        confirmButton={Button(onClick={closeToolsOffer(true)}){Text("Show me")}},
        dismissButton={TextButton(onClick={closeToolsOffer(false)}){Text("Not now")}}
    )
    fun navigateBack() {
        when {
            guideTools -> guideTools = false
            menuExpanded -> menuExpanded = false
            immersive -> immersive = false
            previousTools.isNotEmpty() -> {
                selectedTab = previousTools.last()
                previousTools = previousTools.copyOf(previousTools.size - 1)
            }
            else -> Unit // System Back at the workspace root does not eject the reader.
        }
    }
    BackHandler { navigateBack() }
    if (schedulesOpen && accountId != null) {
        AuScheduleDialog(accountId, "document:${document.id}", scheduleTitle,
            onDismiss = { schedulesOpen = false })
    }


    if (showDetails) {
        DataCubeDialog(
            onDismissRequest = { showDetails = false },
            title = { Text("Document details") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(document.name)
                    Text("${document.extension.uppercase()} · ${formatDocumentSize(document.sizeBytes)}")
                    Text("Stored locally on this device")
                }
            },
            confirmButton = { TextButton(onClick = { showDetails = false }) { Text("Done") } }
        )
    }

    val parentSpotlight=LocalAuSpotlight.current
    CompositionLocalProvider(LocalAuSpotlight provides if(guideTools) toolsSpotlight else parentSpotlight) {
    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize().dataCubeBackdrop().then(if(guideTools) Modifier.clearAndSetSemantics {} else Modifier)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.Outlined.ArrowBack, contentDescription = "Exit workspace")
            }
            if (!immersive) {
                Spacer(Modifier.width(5.dp))
                Column(Modifier.weight(1f)) {
                    Text(document.name, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface)
                    Text(
                        "${document.extension.uppercase()} · ${formatDocumentSize(document.sizeBytes)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                Spacer(Modifier.weight(1f))
            }
            IconButton(onClick = { immersive = !immersive }) {
                Icon(
                    if (immersive) Icons.Outlined.FullscreenExit else Icons.Outlined.Fullscreen,
                    contentDescription = if (immersive) "Exit focus mode" else "Enter focus mode"
                )
            }
            Box {
                TextButton(
                    onClick = { focusManager.clearFocus(); keyboard?.hide(); menuExpanded = true },
                    modifier = Modifier.auTourTarget(TourTarget.DOCUMENT_TOOLS),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    if (!immersive) Text("Study tools", maxLines = 1, style = MaterialTheme.typography.labelMedium)
                    Icon(Icons.Outlined.MoreVert, contentDescription = "Document options and tools")
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                    shape = RoundedCornerShape(22.dp),
                    containerColor = lerp(MaterialTheme.colorScheme.surface, MaterialTheme.colorScheme.primaryContainer, .48f).copy(alpha = .94f),
                    tonalElevation = 0.dp,
                    shadowElevation = 12.dp,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = .28f)),
                    modifier = Modifier.widthIn(min = 220.dp, max = 280.dp)
                ) {
                    Text(
                        "Document tools",
                        Modifier.padding(start = 16.dp, top = 8.dp, bottom = 5.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelMedium
                    )
                    workspaceTabs.forEachIndexed { index, tab ->
                        val icon = when (index) {
                            0 -> Icons.Outlined.ChatBubbleOutline
                            1 -> Icons.Outlined.Notes
                            2 -> Icons.Outlined.BarChart
                            3 -> Icons.Outlined.Layers
                            4 -> Icons.Outlined.Headphones
                            else -> Icons.Outlined.Layers
                        }
                        val highlight by animateColorAsState(
                            if (selectedTab == index) MaterialTheme.colorScheme.primary.copy(alpha = .16f) else Color.Transparent,
                            animationSpec = tween(180), label = "tool selection")
                        DropdownMenuItem(
                            modifier = Modifier.testTag("document-tool-$index").padding(horizontal = 6.dp).clip(RoundedCornerShape(14.dp)).background(highlight),
                            text = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(tab)
                                    if (selectedTab == index) {
                                        Spacer(Modifier.width(6.dp))
                                        Icon(Icons.Outlined.Check, null, Modifier.size(17.dp))
                                    }
                                }
                            },
                            leadingIcon = { Icon(icon, null) },
                            onClick = {
                                menuExpanded = false
                                openTool(index)
                            }
                        )
                    }
                    HorizontalDivider()
                    DropdownMenuItem(
                        text={Text("Guide to document tools")},
                        leadingIcon={Icon(Icons.Outlined.Info,null)},
                        onClick={menuExpanded=false;guideTools=true}
                    )
                    if (accountId != null) {
                        DropdownMenuItem(
                            text = { Text("Schedules") },
                            leadingIcon = { Icon(Icons.Outlined.Schedule, null) },
                            onClick = { scheduleTitle = "Review " + document.name; schedulesOpen = true; menuExpanded = false }
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("New chat") },
                        leadingIcon = { Icon(Icons.Outlined.Add, null) },
                        onClick = {
                            openTool(0)
                            newChatToken += 1
                            menuExpanded = false
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("History") },
                        leadingIcon = { Icon(Icons.Outlined.History, null) },
                        onClick = {
                            openTool(0)
                            chatHistoryOpen = true
                            menuExpanded = false
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Document info") },
                        leadingIcon = { Icon(Icons.Outlined.Info, null) },
                        onClick = { showDetails = true; menuExpanded = false }
                    )
                }
            }
        }


        if (!immersive) {
            val icons = listOf(Icons.Outlined.ChatBubbleOutline, Icons.Outlined.Description,
                Icons.Outlined.School, Icons.Outlined.Layers, Icons.Outlined.Headphones)
            ScrollableTabRow(selectedTabIndex=selectedTab, edgePadding=6.dp,
                modifier=Modifier.padding(horizontal=10.dp, vertical=6.dp).clip(RoundedCornerShape(28.dp)),
                indicator={}, divider={}, containerColor=MaterialTheme.colorScheme.surfaceContainer) {
                workspaceTabs.forEachIndexed { i, label ->
                    val active = i == selectedTab
                    val tint by animateColorAsState(if(active) StudyBlue else Color.Transparent,label="Tool selection")
                    Tab(selected=active, onClick={
                        focusManager.clearFocus()
                        keyboard?.hide()
                        openTool(i)
                    },selectedContentColor=Color.White,unselectedContentColor=MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier=Modifier.padding(3.dp).clip(RoundedCornerShape(24.dp)).background(tint)) {
                        Row(Modifier.heightIn(min=48.dp).padding(horizontal=12.dp),
                            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                            Icon(icons[i],null,Modifier.size(18.dp))
                            Text(label,maxLines=1,style=MaterialTheme.typography.labelLarge,fontWeight=FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
        when (selectedTab) {
            0 -> DocumentChatWorkspace(
                documentId = document.id,
                accountId = accountId,
                collectionId = collectionId,
                collectionDocuments = collectionDocuments,
                documentName = document.name,
                initialPrompt = initialPrompt,
                initialThreadId = initialThreadId,
                textPreview = textPreview,
                previewLoading = previewLoading,
                previewError = previewError,
                extractionStatus = extractionStatus,
                extractionProgress = extractionProgress,
                extractionError = extractionError,
                showHistoryPicker = chatHistoryOpen,
                onOpenHistory = { chatHistoryOpen = true },
                onDismissHistory = { chatHistoryOpen = false },
                newChatToken = newChatToken,
                onOpenModels = onOpenModels,
                onScheduleRequest = if (accountId != null) { request ->
                    scheduleTitle = request
                    schedulesOpen = true
                } else null
            )
            1 -> SmartNoteWorkspace(document.name, textPreview, previewLoading, document.id, onOpenModels)
            2 -> PredictionWorkspace(document.name, textPreview, previewLoading, document.id, onOpenModels) { openTool(3) }
            3 -> PracticeWorkspace(document.name, textPreview, previewLoading, document.id, onOpenModels)
            4 -> PodcastWorkspace(document.id, document.name, textPreview, previewLoading)
        }
    }
    if(guideTools) {
        AuSpotlightOverlay(toolsSpotlight,TourTarget.DOCUMENT_TOOLS,"Study your way",
            "AU Chat answers questions. Smart Note creates notes. Prediction suggests revision priorities. Practice tests your understanding. Podcast narrates a story from the document.",
            "Open tools",0,1,onNext={guideTools=false;menuExpanded=true},onSkip={guideTools=false})
    }
    }
    }
}

private fun formatDocumentSize(bytes: Long): String =
    if (bytes >= 1024L * 1024L) {
        String.format("%.1f MB", bytes / (1024.0 * 1024.0))
    } else {
        "${(bytes / 1024L).coerceAtLeast(1L)} KB"
    }
