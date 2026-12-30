package com.mvrk.vrka

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.paging.compose.LazyPagingItems
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

@Composable
internal fun JobsScreen(
    jobs: List<DownloadJob>,
    emptyMessage: String,
    modifier: Modifier = Modifier,
    pagedJobs: LazyPagingItems<DownloadJob>? = null,
    totalJobCount: Int = jobs.size,
    onLoadAllIds: (suspend () -> List<String>)? = null,
    onCancel: (String) -> Unit,
    onPause: ((String) -> Unit)? = null,
    onResume: ((String) -> Unit)? = null,
    onPauseAll: (() -> Unit)? = null,
    onResumeAll: (() -> Unit)? = null,
    onRetry: (String) -> Unit,
    onOpen: (String) -> Unit,
    onShare: (String) -> Unit,
    onDelete: (String) -> Unit,
    onDeleteRecord: ((String) -> Unit)? = null,
    onDeleteWithFile: ((String) -> Unit)? = null,
    onDeleteRecords: ((Collection<String>) -> Unit)? = null,
    onDeleteJobsWithFiles: ((Collection<String>) -> Unit)? = null,
    onClearAll: ((Boolean) -> Unit)? = null,
    onClearDeleted: (() -> Unit)? = null,
    onClear: (() -> Unit)? = null,
    onPlayMedia: ((DownloadJob, String) -> Unit)? = null,
    playingJobId: String? = null,
    onShowFallback: ((String) -> Unit)? = null,
    onSetDestination: ((String, String) -> Unit)? = null,
    searchQuery: String = "",
    onSearchQueryChange: ((String) -> Unit)? = null,
    searchPlaceholder: String = "",
    mediaFilter: HistoryMediaFilter = HistoryMediaFilter.ALL,
    onMediaFilterChange: ((HistoryMediaFilter) -> Unit)? = null,
    hasUnfilteredJobs: Boolean = (if (pagedJobs != null) totalJobCount else jobs.size) > 0 || searchQuery.isNotBlank(),
    historyStorageSummary: HistoryStorageSummary? = null,
) {
    val context = LocalContext.current
    val isHistory = onClear != null || onClearAll != null
    val scope = rememberCoroutineScope()
    val filteredJobs = remember(jobs, searchQuery, mediaFilter, pagedJobs) {
        if (pagedJobs != null) {
            jobs
        } else if (searchQuery.isBlank() && mediaFilter == HistoryMediaFilter.ALL) {
            jobs
        } else {
            jobs.filter { DownloadJobSearch.matches(it, searchQuery, mediaFilter) }
        }
    }
    val displayCount = if (pagedJobs != null) totalJobCount else filteredJobs.size
    var pendingFolderJobId by remember { mutableStateOf<String?>(null) }
    var isSelectionMode by remember { mutableStateOf(false) }
    var selectedJobIds by remember { mutableStateOf<Set<String>>(emptySet()) }

    var singleDeleteTarget by remember { mutableStateOf<DownloadJob?>(null) }
    var showMultiDeleteRecordsDialog by remember { mutableStateOf(false) }
    var showMultiDeleteFilesDialog by remember { mutableStateOf(false) }
    var showClearMenu by remember { mutableStateOf(false) }
    var showClearAllDialog by remember { mutableStateOf(false) }
    var clearAllDeleteFilesChecked by remember { mutableStateOf(false) }

    val folderPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        val id = pendingFolderJobId
        if (uri != null && id != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }
            onSetDestination?.invoke(id, uri.toString())
        }
        pendingFolderJobId = null
    }

    val jobRow: @androidx.compose.runtime.Composable (DownloadJob) -> Unit = { job ->
        JobCard(
            job = job,
            isSelectionMode = isSelectionMode,
            isSelected = job.id in selectedJobIds,
            onToggleSelect = {
                selectedJobIds = if (job.id in selectedJobIds) {
                    selectedJobIds - job.id
                } else {
                    selectedJobIds + job.id
                }
            },
            onCancel = { onCancel(job.id) },
            onPause = onPause?.let { fn -> { fn(job.id) } },
            onResume = onResume?.let { fn -> { fn(job.id) } },
            onRetry = { onRetry(job.id) },
            onOpen = onOpen,
            onShare = onShare,
            onDelete = { singleDeleteTarget = job },
            onShowFallback = onShowFallback?.let { fn -> { fn(job.id) } },
            onChooseFolder = {
                pendingFolderJobId = job.id
                folderPicker.launch(null)
            },
        )
    }


    Column(modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (isSelectionMode) {
                Text(
                    text = stringResource(R.string.toolbar_selected_count, selectedJobIds.size),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = VrkaTokens.TextPrimary,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val allSelected = displayCount > 0 && selectedJobIds.size >= displayCount
                    VrkaTextButton(
                        text = if (allSelected) stringResource(R.string.btn_deselect_all) else stringResource(R.string.btn_select_all),
                        onClick = {
                            if (allSelected) {
                                selectedJobIds = emptySet()
                            } else {
                                scope.launch {
                                    selectedJobIds = (onLoadAllIds?.invoke() ?: filteredJobs.map { it.id }).toSet()
                                }
                            }
                        },
                        color = VrkaTokens.AccentLight,
                    )
                    VrkaTextButton(
                        text = stringResource(R.string.btn_done),
                        onClick = {
                            isSelectionMode = false
                            selectedJobIds = emptySet()
                        },
                        color = VrkaTokens.TextSecondary,
                    )
                }
            } else {
                Text(
                    text = if (isHistory) stringResource(R.string.nav_history) else stringResource(R.string.nav_queue),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = VrkaTokens.TextPrimary,
                )
                if (isHistory && (displayCount > 0 || hasUnfilteredJobs || mediaFilter != HistoryMediaFilter.ALL)) {
                    val missingCount = historyStorageSummary?.missingMediaCount ?: 0
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (onMediaFilterChange != null) {
                            HistoryMediaFilterPill(
                                selected = mediaFilter,
                                onSelect = onMediaFilterChange,
                            )
                        }
                        if (displayCount > 0) {
                            VrkaTextButton(
                                text = stringResource(R.string.btn_select),
                                onClick = {
                                    isSelectionMode = true
                                    selectedJobIds = emptySet()
                                },
                                color = VrkaTokens.AccentLight,
                            )
                        }
                        Box {
                            val triggerShape = RoundedCornerShape(10.dp)
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(triggerShape)
                                    .background(VrkaTokens.SurfaceElevated)
                                    .border(
                                        BorderStroke(
                                            0.75.dp,
                                            if (missingCount > 0) VrkaTokens.Accent.copy(alpha = 0.45f)
                                            else VrkaTokens.BorderSubtle,
                                        ),
                                        triggerShape,
                                    )
                                    .vrkaClickable(shape = triggerShape) { showClearMenu = true },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_delete),
                                    contentDescription = stringResource(R.string.cd_clear_history_menu),
                                    tint = if (missingCount > 0) VrkaTokens.AccentLight else VrkaTokens.TextSecondary,
                                    modifier = Modifier.size(17.dp),
                                )
                                if (missingCount > 0) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(5.dp)
                                            .size(6.dp)
                                            .clip(CircleShape)
                                            .background(VrkaTokens.Accent),
                                    )
                                }
                            }
                            DropdownMenu(
                                expanded = showClearMenu,
                                onDismissRequest = { showClearMenu = false },
                                containerColor = VrkaTokens.SurfaceElevated,
                                shape = RoundedCornerShape(14.dp),
                                border = BorderStroke(0.75.dp, VrkaTokens.BorderSubtle),
                            ) {
                                if (onClearDeleted != null) {
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = if (missingCount > 0) {
                                                    stringResource(R.string.menu_clear_deleted_count, missingCount)
                                                } else {
                                                    stringResource(R.string.menu_clear_deleted)
                                                },
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.Medium,
                                                color = if (missingCount > 0) VrkaTokens.AccentLight else VrkaTokens.TextPrimary,
                                            )
                                        },
                                        leadingIcon = {
                                            Icon(
                                                painter = painterResource(R.drawable.ic_delete_sweep),
                                                contentDescription = null,
                                                tint = if (missingCount > 0) VrkaTokens.AccentLight else VrkaTokens.TextSecondary,
                                                modifier = Modifier.size(18.dp),
                                            )
                                        },
                                        onClick = {
                                            showClearMenu = false
                                            onClearDeleted()
                                        },
                                    )
                                    HorizontalDivider(color = VrkaTokens.BorderSubtle)
                                }
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = stringResource(R.string.menu_clear_history),
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium,
                                            color = VrkaTokens.Destructive,
                                        )
                                    },
                                    leadingIcon = {
                                        Icon(
                                            painter = painterResource(R.drawable.ic_delete),
                                            contentDescription = null,
                                            tint = VrkaTokens.Destructive,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    },
                                    onClick = {
                                        showClearMenu = false
                                        showClearAllDialog = true
                                    },
                                )
                            }
                        }
                    }
                } else if (!isHistory && filteredJobs.isNotEmpty()) {
                    val hasPausable = filteredJobs.any {
                        !it.state.isTerminal &&
                            it.state != JobState.PAUSED &&
                            it.state != JobState.POSTPROCESSING &&
                            it.state != JobState.WAITING_FOR_USER &&
                            !it.publishStarted
                    }
                    val hasPaused = filteredJobs.any { it.state == JobState.PAUSED }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (hasPausable && onPauseAll != null) {
                            VrkaTextButton(
                                text = stringResource(R.string.btn_pause_all),
                                onClick = onPauseAll,
                                color = VrkaTokens.AccentLight,
                            )
                        }
                        if (hasPaused && onResumeAll != null) {
                            VrkaTextButton(
                                text = stringResource(R.string.btn_resume_all),
                                onClick = onResumeAll,
                                color = VrkaTokens.AccentLight,
                            )
                        }
                    }
                }
            }
        }

        if (onSearchQueryChange != null && (hasUnfilteredJobs || displayCount > 0 || searchQuery.isNotBlank())) {
            JobsSearchBar(
                query = searchQuery,
                placeholder = searchPlaceholder.ifBlank {
                    if (isHistory) stringResource(R.string.search_history_hint)
                    else stringResource(R.string.search_queue_hint)
                },
                onQueryChange = onSearchQueryChange,
                onClear = { onSearchQueryChange("") },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 10.dp),
            )
        }

        if (isHistory && historyStorageSummary != null &&
            (historyStorageSummary.availableMediaCount > 0 || historyStorageSummary.missingMediaCount > 0)
        ) {
            HistoryStorageSummaryBar(
                summary = historyStorageSummary,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 10.dp),
            )
        }

        if (isSelectionMode && selectedJobIds.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                VrkaOutlinedButton(
                    text = "${stringResource(R.string.btn_bulk_remove_records)} (${selectedJobIds.size})",
                    onClick = { showMultiDeleteRecordsDialog = true },
                    modifier = Modifier.weight(1f),
                )
                VrkaOutlinedButton(
                    text = "${stringResource(R.string.btn_bulk_delete_files)} (${selectedJobIds.size})",
                    onClick = { showMultiDeleteFilesDialog = true },
                    modifier = Modifier.weight(1f),
                )
            }
        }

        if (displayCount == 0 && (searchQuery.isNotBlank() || mediaFilter != HistoryMediaFilter.ALL)) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 24.dp)
                    .padding(bottom = 72.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(
                        painter = painterResource(
                            when (mediaFilter) {
                                HistoryMediaFilter.VIDEO -> R.drawable.ic_videocam
                                HistoryMediaFilter.AUDIO -> R.drawable.ic_headphones
                                HistoryMediaFilter.ALL -> R.drawable.ic_search
                            },
                        ),
                        contentDescription = null,
                        tint = VrkaTokens.TextTertiary,
                        modifier = Modifier.size(36.dp),
                    )
                    Text(
                        text = if (searchQuery.isNotBlank()) {
                            stringResource(R.string.search_downloads_empty_title)
                        } else {
                            stringResource(R.string.history_filter_empty_title)
                        },
                        style = MaterialTheme.typography.titleMedium.copy(fontFamily = VrkaMonoFamily),
                        fontWeight = FontWeight.Bold,
                        color = VrkaTokens.TextPrimary,
                    )
                    Text(
                        text = when {
                            searchQuery.isNotBlank() ->
                                stringResource(R.string.search_downloads_empty_desc, searchQuery.trim())
                            mediaFilter == HistoryMediaFilter.VIDEO ->
                                stringResource(R.string.history_filter_empty_video_desc)
                            else ->
                                stringResource(R.string.history_filter_empty_audio_desc)
                        },
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = VrkaMonoFamily),
                        color = VrkaTokens.TextSecondary,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (searchQuery.isNotBlank() && onSearchQueryChange != null) {
                            VrkaOutlinedButton(
                                text = stringResource(R.string.btn_clear_search),
                                onClick = { onSearchQueryChange("") },
                                height = 34.dp,
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                            )
                        }
                        if (mediaFilter != HistoryMediaFilter.ALL && onMediaFilterChange != null) {
                            VrkaOutlinedButton(
                                text = stringResource(R.string.btn_clear_filter),
                                onClick = { onMediaFilterChange(HistoryMediaFilter.ALL) },
                                height = 34.dp,
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                            )
                        }
                    }
                }
            }
        } else if (displayCount == 0) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 24.dp)
                    .padding(bottom = 72.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    androidx.compose.foundation.Image(
                        painter = androidx.compose.ui.res.painterResource(R.drawable.vrka_logo_512),
                        contentDescription = "VRKA",
                        contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                        modifier = Modifier.size(68.dp),
                    )
                    Text(
                        text = if (!isHistory) stringResource(R.string.queue_empty_title) else stringResource(R.string.history_empty_title),
                        style = MaterialTheme.typography.titleLarge.copy(fontFamily = VrkaMonoFamily),
                        fontWeight = FontWeight.Bold,
                        color = VrkaTokens.TextPrimary,
                    )
                    Text(
                        text = if (!isHistory)
                            stringResource(R.string.queue_empty_desc)
                        else
                            stringResource(R.string.history_empty_desc),
                        style = MaterialTheme.typography.bodyMedium.copy(fontFamily = VrkaMonoFamily),
                        color = VrkaTokens.TextSecondary,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        lineHeight = 20.sp,
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 8.dp,
                    bottom = if (playingJobId != null) 168.dp else 110.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val renderCard: @Composable (DownloadJob) -> Unit = { job ->
                    JobCard(
                        job = job,
                        isSelectionMode = isSelectionMode,
                        isSelected = job.id in selectedJobIds,
                        isCurrentlyPlaying = playingJobId != null && job.id == playingJobId,
                        onToggleSelect = {
                            selectedJobIds = if (job.id in selectedJobIds) {
                                val remaining = selectedJobIds - job.id
                                if (remaining.isEmpty()) isSelectionMode = false
                                remaining
                            } else {
                                selectedJobIds + job.id
                            }
                        },
                        onEnterSelectionMode = {
                            isSelectionMode = true
                            selectedJobIds = setOf(job.id)
                        },
                        onCancel = { onCancel(job.id) },
                        onPause = onPause?.let { fn -> { fn(job.id) } },
                        onResume = onResume?.let { fn -> { fn(job.id) } },
                        onRetry = { onRetry(job.id) },
                        onOpen = onOpen,
                        onPlayMedia = onPlayMedia?.let { fn -> { uri -> fn(job, uri) } },
                        onShare = onShare,
                        onDelete = { singleDeleteTarget = job },
                        onShowFallback = onShowFallback?.let { fn -> { fn(job.id) } },
                        onChooseFolder = {
                            pendingFolderJobId = job.id
                            folderPicker.launch(null)
                        },
                    )
                }

                if (pagedJobs != null) {
                    items(count = pagedJobs.itemCount, key = { index -> pagedJobs.peek(index)?.id ?: "loading-$index" }) { index ->
                        pagedJobs[index]?.let { renderCard(it) }
                    }
                } else {
                    items(filteredJobs, key = DownloadJob::id) { job ->
                        renderCard(job)
                    }
                }
            }
        }
    }

    if (singleDeleteTarget != null) {
        val target = singleDeleteTarget!!
        val hasFiles = target.outputUris.isNotEmpty() &&
            (target.state == JobState.DONE || target.state == JobState.FAILED)
        AlertDialog(
            onDismissRequest = { singleDeleteTarget = null },
            shape = RoundedCornerShape(24.dp),
            containerColor = VrkaTokens.SurfaceCard,
            title = {
                Text(
                    text = if (hasFiles) stringResource(R.string.btn_delete_download) else stringResource(R.string.btn_remove_from_history),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = VrkaTokens.TextPrimary,
                )
            },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Text(
                        text = if (hasFiles) {
                            stringResource(R.string.dialog_delete_single_with_file_desc)
                        } else {
                            stringResource(
                                R.string.dialog_delete_single_no_file_desc,
                                target.title.ifBlank { stringResource(R.string.default_download_title) },
                            )
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = VrkaTokens.TextSecondary,
                    )

                    if (hasFiles) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Button(
                                onClick = {
                                    val id = target.id
                                    singleDeleteTarget = null
                                    (onDeleteWithFile ?: onDelete)(id)
                                },
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = VrkaTokens.Destructive),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 44.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.btn_delete_file_and_record),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                    maxLines = 2,
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        val id = target.id
                                        singleDeleteTarget = null
                                        (onDeleteRecord ?: onDelete)(id)
                                    },
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(1.dp, VrkaTokens.BorderSubtle),
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = VrkaTokens.TextPrimary),
                                    modifier = Modifier
                                        .weight(1.35f)
                                        .heightIn(min = 42.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                ) {
                                    Text(
                                        text = stringResource(R.string.btn_remove_record_only),
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                        maxLines = 2,
                                    )
                                }

                                TextButton(
                                    onClick = { singleDeleteTarget = null },
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.textButtonColors(contentColor = VrkaTokens.TextSecondary),
                                    modifier = Modifier
                                        .weight(0.65f)
                                        .heightIn(min = 42.dp),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                                ) {
                                    Text(
                                        text = stringResource(R.string.btn_cancel),
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                        maxLines = 2,
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                if (!hasFiles) {
                    Button(
                        onClick = {
                            val id = target.id
                            singleDeleteTarget = null
                            (onDeleteRecord ?: onDelete)(id)
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = VrkaTokens.Destructive),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text(stringResource(R.string.action_remove))
                    }
                }
            },
            dismissButton = {
                if (!hasFiles) {
                    TextButton(
                        onClick = { singleDeleteTarget = null },
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text(stringResource(R.string.btn_cancel))
                    }
                }
            },
        )
    }

    if (showMultiDeleteRecordsDialog) {
        AlertDialog(
            onDismissRequest = { showMultiDeleteRecordsDialog = false },
            title = {
                Text(
                    text = stringResource(R.string.dialog_bulk_remove_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
            },
            text = {
                Text(
                    text = stringResource(R.string.dialog_bulk_remove_desc, selectedJobIds.size),
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val ids = selectedJobIds.toList()
                        showMultiDeleteRecordsDialog = false
                        selectedJobIds = emptySet()
                        isSelectionMode = false
                        (onDeleteRecords ?: { for (id in ids) onDelete(id) })(ids)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = VrkaTokens.Destructive),
                ) {
                    Text(stringResource(R.string.btn_bulk_remove_records))
                }
            },
            dismissButton = {
                TextButton(onClick = { showMultiDeleteRecordsDialog = false }) {
                    Text(stringResource(R.string.btn_cancel))
                }
            },
        )
    }

    if (showMultiDeleteFilesDialog) {
        AlertDialog(
            onDismissRequest = { showMultiDeleteFilesDialog = false },
            title = {
                Text(
                    text = stringResource(R.string.dialog_bulk_delete_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
            },
            text = {
                Text(
                    text = stringResource(R.string.dialog_bulk_delete_desc, selectedJobIds.size),
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val ids = selectedJobIds.toList()
                        showMultiDeleteFilesDialog = false
                        selectedJobIds = emptySet()
                        isSelectionMode = false
                        (onDeleteJobsWithFiles ?: onDeleteRecords ?: { for (id in ids) onDelete(id) })(ids)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = VrkaTokens.Destructive),
                ) {
                    Text(stringResource(R.string.btn_bulk_delete_files))
                }
            },
            dismissButton = {
                TextButton(onClick = { showMultiDeleteFilesDialog = false }) {
                    Text(stringResource(R.string.btn_cancel))
                }
            },
        )
    }

    if (showClearAllDialog) {
        AlertDialog(
            onDismissRequest = { showClearAllDialog = false },
            title = {
                Text(
                    text = stringResource(R.string.dialog_clear_all_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = stringResource(R.string.dialog_clear_all_desc, displayCount),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .vrkaClickable(shape = RoundedCornerShape(8.dp)) {
                                clearAllDeleteFilesChecked = !clearAllDeleteFilesChecked
                            },
                    ) {
                        Checkbox(
                            checked = clearAllDeleteFilesChecked,
                            onCheckedChange = { clearAllDeleteFilesChecked = it },
                            colors = CheckboxDefaults.colors(checkedColor = VrkaTokens.Destructive),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.opt_clear_all_delete_files),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (clearAllDeleteFilesChecked) VrkaTokens.Destructive else VrkaTokens.TextPrimary,
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val deleteFiles = clearAllDeleteFilesChecked
                        showClearAllDialog = false
                        clearAllDeleteFilesChecked = false
                        if (onClearAll != null) {
                            onClearAll(deleteFiles)
                        } else {
                            onClear?.invoke()
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (clearAllDeleteFilesChecked) VrkaTokens.Destructive else VrkaTokens.Accent,
                    ),
                ) {
                    Text(if (clearAllDeleteFilesChecked) stringResource(R.string.btn_delete_files_and_history) else stringResource(R.string.btn_clear_history))
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearAllDialog = false }) {
                    Text(stringResource(R.string.btn_cancel))
                }
            },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun JobCard(
    job: DownloadJob,
    isSelectionMode: Boolean = false,
    isSelected: Boolean = false,
    isCurrentlyPlaying: Boolean = false,
    onToggleSelect: (() -> Unit)? = null,
    onEnterSelectionMode: (() -> Unit)? = null,
    onCancel: () -> Unit,
    onPause: (() -> Unit)? = null,
    onResume: (() -> Unit)? = null,
    onRetry: () -> Unit,
    onOpen: (String) -> Unit,
    onPlayMedia: ((String) -> Unit)? = null,
    onShare: (String) -> Unit,
    onDelete: () -> Unit,
    onShowFallback: (() -> Unit)? = null,
    onChooseFolder: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val sizeLabel = downloadSizeLabel(context, job)
    val cardShape = RoundedCornerShape(16.dp)
    val primaryMediaUri = remember(job.outputUris) {
        val uris = job.outputUris.map { it.trim() }.filter { it.isNotBlank() }
        uris.firstOrNull { uri ->
            val ext = uri.substringBefore('?').substringAfterLast('.', "")
            ext.isBlank() || !DownloadAccounting.isSubtitleExtension(ext)
        } ?: uris.firstOrNull()
    }
    Surface(
        shape = cardShape,
        color = if (isSelected || isCurrentlyPlaying) VrkaTokens.SurfaceInset else VrkaTokens.SurfaceCard,
        border = when {
            isSelected -> BorderStroke(1.5.dp, VrkaTokens.BorderActive)
            isCurrentlyPlaying -> BorderStroke(1.25.dp, VrkaTokens.AccentLight)
            else -> BorderStroke(0.75.dp, VrkaTokens.BorderSubtle)
        },
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (isSelectionMode && onToggleSelect != null) {
                    Modifier.vrkaClickable(shape = cardShape, onClick = onToggleSelect)
                } else {
                    Modifier.combinedClickable(
                        onClick = {
                            when {
                                job.state == JobState.DONE && primaryMediaUri != null -> {
                                    if (onPlayMedia != null) {
                                        onPlayMedia(primaryMediaUri)
                                    } else {
                                        onOpen(primaryMediaUri)
                                    }
                                }
                                job.state == JobState.FAILED -> onRetry()
                                job.state == JobState.BROWSER_FALLBACK && onShowFallback != null -> onShowFallback()
                                job.state == JobState.WAITING_FOR_USER && onChooseFolder != null -> onChooseFolder()
                            }
                        },
                        onLongClick = {
                            if (isSelectionMode) {
                                onToggleSelect?.invoke()
                            } else {
                                onEnterSelectionMode?.invoke()
                            }
                        },
                    )
                }
            ),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (isSelectionMode && onToggleSelect != null) {
                Checkbox(
                    checked = isSelected,
                    onCheckedChange = { onToggleSelect() },
                    colors = CheckboxDefaults.colors(checkedColor = VrkaTokens.Accent),
                    modifier = Modifier.padding(end = 8.dp),
                )
            }
            Box(
                modifier = Modifier
                    .padding(end = 12.dp)
                    .padding(vertical = 4.dp)
                    .size(width = 96.dp, height = 54.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(VrkaTokens.SurfaceInset)
                    .border(BorderStroke(0.75.dp, VrkaTokens.BorderSubtle), RoundedCornerShape(8.dp)),
            ) {
                AsyncThumbnail(
                    url = job.thumbnailUrl,
                    jobId = job.id,
                    outputUris = job.outputUris,
                    modifier = Modifier.fillMaxSize(),
                )
                if (!job.durationText.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(4.dp),
                        color = Color(0xCC000000),
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(3.dp),
                    ) {
                        Text(
                            text = job.durationText,
                            color = Color.White,
                            fontFamily = VrkaMonoFamily,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                        )
                    }
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top,
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 8.dp),
                    ) {
                        Text(
                            text = job.title.ifBlank { sourceLabel(job.request.url) },
                            style = MaterialTheme.typography.titleSmall.copy(
                                fontFamily = VrkaSansFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                            ),
                            color = VrkaTokens.TextPrimary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (job.uploader.isNotBlank()) {
                            Text(
                                text = job.uploader,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = VrkaSansFamily,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                ),
                                color = VrkaTokens.TextSecondary,
                                modifier = Modifier.padding(top = 2.dp),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    JobStatusCornerBadge(
                        job = job,
                        onRetry = onRetry,
                        onCancel = onCancel,
                        onResume = onResume,
                        onShowFallback = onShowFallback,
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f, fill = false),
                    ) {
                        val tags = remember(job) { jobMediaTags(job) }
                        tags.forEach { tag ->
                            MediaTagBadge(tag = tag)
                        }
                    }

                    if (job.state == JobState.DONE && primaryMediaUri != null) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (onPlayMedia != null) {
                                Box(
                                    modifier = Modifier
                                        .size(28.dp)
                                        .clip(RoundedCornerShape(7.dp))
                                        .background(VrkaTokens.SurfaceInset)
                                        .border(BorderStroke(0.75.dp, VrkaTokens.BorderSubtle), RoundedCornerShape(7.dp))
                                        .vrkaClickable(shape = RoundedCornerShape(7.dp)) {
                                            onOpen(primaryMediaUri)
                                        },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_external_link),
                                        contentDescription = stringResource(R.string.menu_open_externally),
                                        tint = VrkaTokens.TextSecondary,
                                        modifier = Modifier.size(14.dp),
                                    )
                                }
                            }
                            FolderActionButton(job = job)
                        }
                    }
                }

                if (job.state == JobState.DONE && sizeLabel != null) {
                    Text(
                        text = sizeLabel,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = VrkaMonoFamily),
                        color = VrkaTokens.TextSecondary,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }

                if (job.state.isTerminal && job.state != JobState.DONE && sizeLabel != null) {
                    Text(
                        text = sizeLabel,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = VrkaMonoFamily),
                        color = VrkaTokens.TextSecondary,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }

                if (job.state == JobState.DOWNLOADING ||
                    job.state == JobState.POSTPROCESSING ||
                    job.state == JobState.PAUSED
                ) {
                    val context = LocalContext.current
                    val postDeterminate = isDeterminatePostProcessing(job)
                    val isIndeterminatePost = job.state == JobState.POSTPROCESSING && !postDeterminate
                    val savingBytesText = savingProgressBytesLabel(context, job)
                    VrkaGlowProgressBar(
                        progress = if (isIndeterminatePost) 0f else job.progress / 100f,
                        contentDescription = stringResource(R.string.progress_accessibility_label),
                        trackHeight = 4.dp,
                        indeterminate = isIndeterminatePost,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp)
                            .height(4.dp)
                            .clip(RoundedCornerShape(2.dp)),
                    )
                    if (!isIndeterminatePost) {
                        val sizeStatus = formatSizeDoneAndLeft(job.downloadedBytes ?: 0L, job.totalBytes)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.weight(1f, fill = false),
                            ) {
                                Text(
                                    text = "${job.progress.toInt().coerceIn(0, 100)}%",
                                    fontFamily = VrkaMonoFamily,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = VrkaTokens.AccentLight,
                                    // The progress bar exposes the same value to TalkBack; hide the
                                    // duplicate visible percentage node from the semantics tree.
                                    modifier = Modifier.clearAndSetSemantics { },
                                )
                                if (sizeStatus != null && savingBytesText == null) {
                                    Text(
                                        text = sizeStatus,
                                        fontFamily = VrkaMonoFamily,
                                        fontSize = 10.5.sp,
                                        color = VrkaTokens.TextSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            Text(
                                text = when {
                                    savingBytesText != null -> savingBytesText
                                    job.state == JobState.PAUSED -> stringResource(R.string.status_paused)
                                    job.state == JobState.DOWNLOADING &&
                                        normalizeDownloadSpeedText(job.speed).isBlank() &&
                                        (job.etaSeconds == null || job.etaSeconds < 0L) &&
                                        job.detail.contains("refreshing link", true) ->
                                        stringResource(R.string.status_refreshing_link)
                                    job.state == JobState.DOWNLOADING &&
                                        normalizeDownloadSpeedText(job.speed).isBlank() &&
                                        (job.etaSeconds == null || job.etaSeconds < 0L) &&
                                        (job.detail.contains("resuming", true) || (job.downloadedBytes ?: 0L) > 0L || job.progress > 0f) ->
                                        stringResource(R.string.status_resuming)
                                    else -> listOfNotNull(
                                        normalizeDownloadSpeedText(job.speed).takeIf(String::isNotBlank),
                                        job.etaSeconds?.let(::formatEtaCompact),
                                    ).joinToString(" • ")
                                },
                                fontFamily = VrkaMonoFamily,
                                fontSize = 11.sp,
                                color = VrkaTokens.TextSecondary,
                            )
                        }
                    }
                    if (sizeLabel != null && savingBytesText == null) {
                        Text(
                            text = sizeLabel,
                            fontFamily = VrkaMonoFamily,
                            fontSize = 11.sp,
                            color = VrkaTokens.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                }

                if (job.state == JobState.FAILED) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = friendlyFailureTitle(job),
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = VrkaMonoFamily, fontSize = 11.sp),
                            color = VrkaTokens.Error,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = stringResource(R.string.action_retry),
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = VrkaSansFamily, fontSize = 10.sp),
                            color = VrkaTokens.AccentLight,
                            modifier = Modifier.padding(start = 6.dp),
                        )
                    }
                }

                if (!job.state.isTerminal) {
                    val showPause = job.state != JobState.PAUSED &&
                        job.state != JobState.POSTPROCESSING &&
                        job.state != JobState.WAITING_FOR_USER &&
                        !job.publishStarted &&
                        onPause != null
                    val showResume = job.state == JobState.PAUSED && onResume != null
                    val showLocation = job.state == JobState.WAITING_FOR_USER && onChooseFolder != null
                    val showInteract = job.state == JobState.BROWSER_FALLBACK && onShowFallback != null
                    if (showPause || showResume || showLocation || showInteract) {
                        Row(
                            modifier = Modifier.padding(top = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (showLocation) {
                                VrkaOutlinedButton(
                                    text = stringResource(R.string.action_set_location),
                                    onClick = onChooseFolder,
                                    height = 28.dp,
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                )
                            }
                            if (showInteract) {
                                VrkaOutlinedButton(
                                    text = stringResource(R.string.action_interact),
                                    onClick = onShowFallback,
                                    height = 28.dp,
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                )
                            }
                            if (showResume) {
                                VrkaOutlinedButton(
                                    text = stringResource(R.string.btn_resume),
                                    onClick = onResume,
                                    height = 28.dp,
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                )
                            } else if (showPause) {
                                VrkaOutlinedButton(
                                    text = stringResource(R.string.btn_pause),
                                    onClick = onPause,
                                    height = 28.dp,
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                )
                            }
                            VrkaOutlinedButton(
                                text = stringResource(R.string.btn_cancel),
                                onClick = onCancel,
                                height = 28.dp,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun JobStatusCornerBadge(
    job: DownloadJob,
    onRetry: () -> Unit,
    onCancel: () -> Unit,
    onResume: (() -> Unit)? = null,
    onShowFallback: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    when (job.state) {
        JobState.DONE -> {
            Box(
                modifier = modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(VrkaTokens.Success),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_check),
                    contentDescription = "Completed",
                    tint = Color.White,
                    modifier = Modifier.size(13.dp),
                )
            }
        }
        JobState.DOWNLOADING, JobState.POSTPROCESSING -> {
            val animatedProgress by androidx.compose.animation.core.animateFloatAsState(
                targetValue = (job.progress.coerceIn(0f, 100f) / 100f),
                label = "corner_progress",
            )
            Box(
                modifier = modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(VrkaTokens.SurfaceInset)
                    .clickable(onClick = onCancel),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(
                    progress = { animatedProgress },
                    color = VrkaTokens.Accent,
                    trackColor = VrkaTokens.BorderSubtle,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(22.dp),
                )
                Icon(
                    painter = painterResource(R.drawable.ic_close),
                    contentDescription = "Cancel download",
                    tint = VrkaTokens.TextSecondary,
                    modifier = Modifier.size(9.dp),
                )
            }
        }
        JobState.FAILED -> {
            Box(
                modifier = modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(VrkaTokens.Error)
                    .clickable(onClick = onRetry),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_refresh),
                    contentDescription = "Retry",
                    tint = Color.White,
                    modifier = Modifier.size(12.dp),
                )
            }
        }
        JobState.CANCELLED -> {
            Box(
                modifier = modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF333742)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_close),
                    contentDescription = "Cancelled",
                    tint = VrkaTokens.TextSecondary,
                    modifier = Modifier.size(11.dp),
                )
            }
        }
        JobState.WAITING_FOR_USER, JobState.BROWSER_FALLBACK -> {
            Box(
                modifier = modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(VrkaTokens.Warning)
                    .clickable { onShowFallback?.invoke() },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "!",
                    color = Color.Black,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                    fontFamily = VrkaSansFamily,
                )
            }
        }
        JobState.PAUSED -> {
            Box(
                modifier = modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(VrkaTokens.Warning.copy(alpha = 0.2f))
                    .let { base -> if (onResume != null) base.clickable(onClick = onResume) else base },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(if (onResume != null) R.drawable.ic_play_arrow else R.drawable.ic_pause),
                    contentDescription = stringResource(R.string.btn_resume),
                    tint = VrkaTokens.Warning,
                    modifier = Modifier.size(12.dp),
                )
            }
        }
        JobState.QUEUED, JobState.PREPARING -> {
            Box(
                modifier = modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF262930)),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(
                    color = VrkaTokens.AccentLight,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(13.dp),
                )
            }
        }
    }
}

@Composable
private fun MediaTagBadge(
    tag: MediaTagInfo,
    modifier: Modifier = Modifier,
) {
    val isLight = LocalVrkaColors.current.isLight

    val (bg, textColor, borderColor) = when (tag.type) {
        MediaTagType.VIDEO -> if (isLight) {
            Triple(
                Color(0xFFEEF4FF),
                Color(0xFF1D58BD),
                Color(0x281D58BD),
            )
        } else {
            Triple(
                Color(0xFF151D2D),
                Color(0xFF8BB5FE),
                Color(0x358BB5FE),
            )
        }
        MediaTagType.AUDIO -> if (isLight) {
            Triple(
                Color(0xFFFFF4E5),
                Color(0xFFB45309),
                Color(0x28B45309),
            )
        } else {
            Triple(
                Color(0xFF281E14),
                Color(0xFFFFB865),
                Color(0x35FFB865),
            )
        }
        MediaTagType.QUALITY, MediaTagType.AUDIO_SPEC -> if (isLight) {
            Triple(
                Color(0xFFE6F8EF),
                Color(0xFF0F683B),
                Color(0x3016804A),
            )
        } else {
            Triple(
                COLOR_MINT.copy(alpha = 0.12f),
                COLOR_MINT,
                COLOR_MINT.copy(alpha = 0.28f),
            )
        }
        MediaTagType.GENERIC -> if (isLight) {
            Triple(
                Color(0xFFF1F3F5),
                Color(0xFF4B5563),
                Color(0x18000000),
            )
        } else {
            Triple(
                Color(0xFF202229),
                Color(0xFFD1D5DB),
                Color(0x14FFFFFF),
            )
        }
    }

    Surface(
        shape = RoundedCornerShape(6.dp),
        color = bg,
        border = BorderStroke(0.75.dp, borderColor),
        modifier = modifier,
    ) {
        Text(
            text = tag.label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = VrkaSansFamily,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.3.sp,
            ),
            color = textColor,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FolderActionButton(
    job: DownloadJob,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val (locationDisplay, treeUri) = remember(job) {
        val tree = job.request.destinationTreeUri?.takeIf { it.isNotBlank() }
        if (tree != null) {
            val uri = Uri.parse(tree)
            val path = uri.lastPathSegment?.substringAfterLast(":") ?: "Downloads"
            Pair(path, tree)
        } else {
            Pair("Downloads/VRKA", null)
        }
    }

    Box(
        modifier = modifier
            .size(28.dp)
            .clip(RoundedCornerShape(7.dp))
            .background(VrkaTokens.SurfaceInset)
            .border(BorderStroke(0.75.dp, VrkaTokens.BorderSubtle), RoundedCornerShape(7.dp))
            .combinedClickable(
                onClick = {
                    openDownloadFolder(context, treeUri)
                },
                onLongClick = {
                    Toast.makeText(context, "Saved in: $locationDisplay", Toast.LENGTH_SHORT).show()
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_folder),
            contentDescription = "Open Folder",
            tint = VrkaTokens.TextSecondary,
            modifier = Modifier.size(15.dp),
        )
    }
}

private fun openDownloadFolder(context: Context, destinationTreeUri: String?) {
    val tree = destinationTreeUri?.takeIf { it.isNotBlank() }
    if (tree != null) {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(Uri.parse(tree), DocumentsContract.Document.MIME_TYPE_DIR)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val launched = runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
        if (launched) return
    }

    val downloadsTreeUri = Uri.parse("content://com.android.externalstorage.documents/document/primary%3ADownload%2FVRKA")
    val intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(downloadsTreeUri, DocumentsContract.Document.MIME_TYPE_DIR)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    runCatching {
        context.startActivity(intent)
    }.recoverCatching {
        val dlIntent = Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(dlIntent)
    }.recoverCatching {
        val genericIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(Uri.parse("content://media/external/file"), DocumentsContract.Document.MIME_TYPE_DIR)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(genericIntent)
    }.onFailure {
        Toast.makeText(context, "Location: Downloads/VRKA", Toast.LENGTH_SHORT).show()
    }
}

@Composable
private fun stateColor(state: JobState): Color = when (state) {
    JobState.DONE -> VrkaTokens.Success
    JobState.FAILED -> VrkaTokens.Error
    JobState.CANCELLED -> VrkaTokens.TextTertiary
    JobState.WAITING_FOR_USER, JobState.BROWSER_FALLBACK, JobState.PAUSED -> VrkaTokens.Warning
    else -> VrkaTokens.AccentLight
}

@Composable
private fun sourceLabel(url: String): String =
    runCatching { Uri.parse(url).host }.getOrNull().orEmpty().ifBlank { stringResource(R.string.default_download_title) }

internal fun formatSizeDoneAndLeft(downloadedBytes: Long, totalBytes: Long): String? {
    if (totalBytes > 0L) {
        val done = com.mvrk.vrka.engine.UnifiedProgressSnapshot.formatBytes(downloadedBytes)
        val total = com.mvrk.vrka.engine.UnifiedProgressSnapshot.formatBytes(totalBytes)
        val left = com.mvrk.vrka.engine.UnifiedProgressSnapshot.formatBytes(maxOf(0L, totalBytes - downloadedBytes))
        return "$done / $total ($left left)"
    } else if (downloadedBytes > 0L) {
        return "${com.mvrk.vrka.engine.UnifiedProgressSnapshot.formatBytes(downloadedBytes)} done"
    }
    return null
}

@Composable
private fun JobsSearchBar(
    query: String,
    placeholder: String,
    onQueryChange: (String) -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = VrkaTokens.SurfaceCard,
        border = BorderStroke(
            0.75.dp,
            if (query.isNotEmpty()) VrkaTokens.BorderActive.copy(alpha = 0.5f) else VrkaTokens.BorderSubtle,
        ),
        modifier = modifier.heightIn(min = 46.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_search),
                contentDescription = placeholder,
                tint = VrkaTokens.AccentLight,
                modifier = Modifier.size(17.dp),
            )
            Spacer(Modifier.width(10.dp))
            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (query.isEmpty()) {
                    Text(
                        text = placeholder,
                        style = MaterialTheme.typography.bodyMedium,
                        color = VrkaTokens.TextTertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = VrkaTokens.TextPrimary),
                    cursorBrush = SolidColor(VrkaTokens.Accent),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (query.isNotEmpty()) {
                Spacer(Modifier.width(6.dp))
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(VrkaTokens.SurfaceElevated)
                        .border(BorderStroke(0.75.dp, VrkaTokens.BorderSubtle), CircleShape)
                        .vrkaClickable(shape = CircleShape, onClick = onClear),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_close),
                        contentDescription = stringResource(R.string.btn_clear_search),
                        tint = VrkaTokens.TextSecondary,
                        modifier = Modifier.size(13.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun HistoryMediaFilterPill(
    selected: HistoryMediaFilter,
    onSelect: (HistoryMediaFilter) -> Unit,
) {
    val containerShape = RoundedCornerShape(10.dp)
    val slotShape = RoundedCornerShape(8.dp)
    Row(
        modifier = Modifier
            .height(34.dp)
            .clip(containerShape)
            .background(VrkaTokens.SurfaceElevated)
            .border(
                BorderStroke(
                    0.75.dp,
                    if (selected != HistoryMediaFilter.ALL) VrkaTokens.Accent.copy(alpha = 0.45f)
                    else VrkaTokens.BorderSubtle,
                ),
                containerShape,
            )
            .padding(2.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val videoActive = selected == HistoryMediaFilter.VIDEO
        Box(
            modifier = Modifier
                .size(width = 30.dp, height = 28.dp)
                .clip(slotShape)
                .then(if (videoActive) Modifier.background(VrkaTokens.AccentContainer) else Modifier)
                .vrkaClickable(shape = slotShape) {
                    onSelect(if (videoActive) HistoryMediaFilter.ALL else HistoryMediaFilter.VIDEO)
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_videocam),
                contentDescription = stringResource(R.string.cd_filter_video),
                tint = if (videoActive) VrkaTokens.AccentLight else VrkaTokens.TextSecondary,
                modifier = Modifier.size(16.dp),
            )
        }
        val audioActive = selected == HistoryMediaFilter.AUDIO
        Box(
            modifier = Modifier
                .size(width = 30.dp, height = 28.dp)
                .clip(slotShape)
                .then(if (audioActive) Modifier.background(VrkaTokens.AccentContainer) else Modifier)
                .vrkaClickable(shape = slotShape) {
                    onSelect(if (audioActive) HistoryMediaFilter.ALL else HistoryMediaFilter.AUDIO)
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_headphones),
                contentDescription = stringResource(R.string.cd_filter_audio),
                tint = if (audioActive) VrkaTokens.AccentLight else VrkaTokens.TextSecondary,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

@Composable
private fun HistoryStorageSummaryBar(
    summary: HistoryStorageSummary,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val locale = remember(context) { LocaleHelper.activeLocale(context) }
    val sizeText = remember(summary.totalBytes, locale) {
        formatDownloadBytes(summary.totalBytes, locale)
    }
    val mediaCountText = if (summary.availableMediaCount == 1) {
        stringResource(R.string.history_storage_media_single)
    } else {
        stringResource(R.string.history_storage_media_plural, summary.availableMediaCount)
    }
    val deletedText = when {
        summary.missingMediaCount == 1 -> stringResource(R.string.history_storage_deleted_single)
        summary.missingMediaCount > 1 -> stringResource(R.string.history_storage_deleted_plural, summary.missingMediaCount)
        else -> null
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = VrkaTokens.SurfaceCard,
        border = BorderStroke(0.75.dp, VrkaTokens.BorderSubtle),
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 10.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = stringResource(R.string.history_storage_label),
                    style = MaterialTheme.typography.labelSmall,
                    color = VrkaTokens.TextTertiary,
                )
                Text(
                    text = sizeText,
                    style = MaterialTheme.typography.titleSmall.copy(fontFamily = VrkaMonoFamily),
                    fontWeight = FontWeight.Bold,
                    color = VrkaTokens.AccentLight,
                )
            }
            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = mediaCountText,
                    style = MaterialTheme.typography.labelMedium.copy(fontFamily = VrkaMonoFamily),
                    fontWeight = FontWeight.SemiBold,
                    color = VrkaTokens.TextPrimary,
                )
                if (deletedText != null) {
                    Text(
                        text = deletedText,
                        style = MaterialTheme.typography.labelSmall,
                        color = VrkaTokens.TextTertiary,
                    )
                }
            }
        }
    }
}
