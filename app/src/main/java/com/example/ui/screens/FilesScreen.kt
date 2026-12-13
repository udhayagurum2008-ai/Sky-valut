package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DriveFileMove
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.automirrored.rounded.ViewList
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.FileFilter
import com.example.model.ShareExpiryOption
import com.example.model.SortOption
import com.example.model.VaultFormatters
import com.example.model.VaultItem
import com.example.ui.components.EmptyVaultState
import com.example.ui.components.FileThumbnailBox
import com.example.ui.components.GlassCard
import com.example.ui.components.StaggeredEntrance
import com.example.ui.components.fileTypeColor
import com.example.ui.theme.SkyVaultTheme
import com.example.viewmodel.SkyVaultUiState

import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Download
import androidx.compose.foundation.verticalScroll
import com.example.viewmodel.FolderSummaryStats

@Composable
fun FilesScreen(
    state: SkyVaultUiState,
    onSearchChange: (String) -> Unit,
    onToggleSearchScope: () -> Unit,
    onFilterChange: (FileFilter) -> Unit,
    onSortChange: (SortOption) -> Unit,
    onToggleViewMode: () -> Unit,
    onEnterFolder: (String?) -> Unit,
    onNavigateUpFolder: () -> Boolean,
    onOpenItem: (VaultItem, List<VaultItem>) -> Unit,
    onToggleSelect: (String) -> Unit,
    onSelectAll: () -> Unit,
    onClearSelection: () -> Unit,
    onCreateFolder: (String) -> Unit,
    onRenameItem: (String, String) -> Unit,
    onMoveItems: (Set<String>, String?) -> Unit,
    onToggleFavourite: (String) -> Unit,
    onStarSelected: () -> Unit,
    onCreateShareLink: (String, ShareExpiryOption) -> Unit,
    onDownloadFile: (VaultItem) -> Unit,
    onMoveToTrash: (Set<String>) -> Unit,
    onOpenUpload: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = SkyVaultTheme.colors
    val visibleItems = remember(
        state.items,
        state.currentFolderId,
        state.searchQuery,
        state.searchInCurrentFolderOnly,
        state.activeFilter,
        state.sortOption
    ) { state.visibleFilesInExplorer() }
    val breadcrumbs = remember(state.items, state.currentFolderId) { state.breadcrumbs() }
    val filterCounts = remember(state.items) { state.filterCounts() }
    val isSearchOrFilterActive = state.searchQuery.isNotBlank() || state.activeFilter != FileFilter.ALL
    val isSelectionMode = state.selectedIds.isNotEmpty()

    var showSortMenu by remember { mutableStateOf(false) }
    var showNewFolderDialog by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<VaultItem?>(null) }
    var moveTargets by remember { mutableStateOf<Set<String>?>(null) }
    var shareTarget by remember { mutableStateOf<VaultItem?>(null) }

    // Back handler: exit selection mode first, then walk up folder hierarchy
    BackHandler(enabled = isSelectionMode || state.currentFolderId != null) {
        if (isSelectionMode) {
            onClearSelection()
        } else {
            onNavigateUpFolder()
        }
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 840.dp)
                .fillMaxSize()
                .padding(horizontal = 16.dp)
                .testTag("files_screen")
        ) {
            Spacer(modifier = Modifier.height(10.dp))

            // Top Header or Contextual Multi-Select Bar
            if (isSelectionMode) {
                GlassCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("selection_action_bar"),
                    cornerRadius = 16.dp,
                    accentBorder = MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = onClearSelection) {
                                Icon(Icons.Rounded.Close, contentDescription = "Cancel selection")
                            }
                            Text(
                                text = "${state.selectedIds.size} selected",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = onSelectAll) {
                                Icon(Icons.Rounded.SelectAll, contentDescription = "Select all")
                            }
                            IconButton(onClick = onStarSelected) {
                                Icon(Icons.Rounded.Star, contentDescription = "Star selected", tint = Color(0xFFFBBF24))
                            }
                            IconButton(onClick = { moveTargets = state.selectedIds }) {
                                Icon(Icons.AutoMirrored.Rounded.DriveFileMove, contentDescription = "Move selected")
                            }
                            IconButton(onClick = { onMoveToTrash(state.selectedIds) }) {
                                Icon(Icons.Outlined.Delete, contentDescription = "Delete selected", tint = colors.danger)
                            }
                        }
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text(
                            text = stringResource(id = R.string.nav_files),
                            style = MaterialTheme.typography.headlineMedium,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            text = "${visibleItems.size} item${if (visibleItems.size == 1) "" else "s"} • Long-press to select",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.mutedText
                        )
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = { showNewFolderDialog = true },
                            modifier = Modifier.testTag("files_new_folder_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.CreateNewFolder,
                                contentDescription = stringResource(id = R.string.files_new_folder),
                                tint = MaterialTheme.colorScheme.onBackground
                            )
                        }

                        Box {
                            IconButton(
                                onClick = { showSortMenu = true },
                                modifier = Modifier.testTag("files_sort_button")
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.Sort,
                                    contentDescription = "Sort files",
                                    tint = MaterialTheme.colorScheme.onBackground
                                )
                            }
                            DropdownMenu(
                                expanded = showSortMenu,
                                onDismissRequest = { showSortMenu = false }
                            ) {
                                SortOption.entries.forEach { option ->
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = option.label,
                                                fontWeight = if (option == state.sortOption) FontWeight.Bold else FontWeight.Normal,
                                                color = if (option == state.sortOption) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                                            )
                                        },
                                        onClick = {
                                            onSortChange(option)
                                            showSortMenu = false
                                        }
                                    )
                                }
                            }
                        }

                        IconButton(
                            onClick = onToggleViewMode,
                            modifier = Modifier.testTag("files_view_toggle")
                        ) {
                            Icon(
                                imageVector = if (state.isGridView) Icons.AutoMirrored.Rounded.ViewList else Icons.Rounded.GridView,
                                contentDescription = if (state.isGridView) "Switch to list view" else "Switch to grid view",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Glass Search Input
            OutlinedTextField(
                value = state.searchQuery,
                onValueChange = onSearchChange,
                placeholder = {
                    Text(
                        text = stringResource(id = R.string.files_search_placeholder),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.mutedText
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null,
                        tint = colors.mutedText
                    )
                },
                trailingIcon = {
                    if (state.searchQuery.isNotEmpty()) {
                        IconButton(onClick = { onSearchChange("") }) {
                            Icon(Icons.Rounded.Close, contentDescription = "Clear search")
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = colors.glassSurfaceStrong,
                    unfocusedContainerColor = colors.glassSurface,
                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                    unfocusedBorderColor = colors.glassBorder
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("files_search_input")
            )

            Spacer(modifier = Modifier.height(10.dp))

            // Filter Chips with live counts
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FileFilter.entries.forEach { filter ->
                    val selected = state.activeFilter == filter
                    val count = filterCounts[filter] ?: 0
                    val chipText = if (count > 0 && filter != FileFilter.ALL) {
                        "${filter.label} ($count)"
                    } else {
                        filter.label
                    }
                    FilterChip(
                        selected = selected,
                        onClick = { onFilterChange(filter) },
                        label = {
                            Text(
                                text = chipText,
                                style = MaterialTheme.typography.labelMedium
                            )
                        },
                        shape = RoundedCornerShape(12.dp),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.2f),
                            selectedLabelColor = MaterialTheme.colorScheme.primary
                        ),
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = selected,
                            borderColor = colors.glassBorder,
                            selectedBorderColor = MaterialTheme.colorScheme.primary
                        )
                    )
                }
            }

            // Search/Filter Scope Bar OR Folder Path Breadcrumbs
            if (isSearchOrFilterActive) {
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = buildString {
                            append("${visibleItems.size} result${if (visibleItems.size == 1) "" else "s"}")
                            if (state.searchQuery.isNotBlank()) append(" for \"${state.searchQuery.trim()}\"")
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.mutedText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (state.currentFolderId != null) {
                        FilterChip(
                            selected = state.searchInCurrentFolderOnly,
                            onClick = onToggleSearchScope,
                            label = {
                                Text(
                                    text = if (state.searchInCurrentFolderOnly) "In this folder" else "All Vault",
                                    style = MaterialTheme.typography.labelSmall
                                )
                            },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.testTag("files_search_scope_chip")
                        )
                    }
                }
            } else {
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (state.currentFolderId != null) {
                        IconButton(
                            onClick = { onNavigateUpFolder() },
                            modifier = Modifier
                                .size(34.dp)
                                .testTag("files_up_folder_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = "Go to parent folder",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(2.dp))
                    }
                    BreadcrumbChip(
                        label = "Vault",
                        isCurrent = breadcrumbs.isEmpty(),
                        onClick = { onEnterFolder(null) }
                    )
                    breadcrumbs.forEachIndexed { idx, folder ->
                        Icon(
                            imageVector = Icons.Rounded.ChevronRight,
                            contentDescription = null,
                            tint = colors.mutedText,
                            modifier = Modifier.size(18.dp)
                        )
                        BreadcrumbChip(
                            label = folder.name,
                            isCurrent = idx == breadcrumbs.lastIndex,
                            onClick = { onEnterFolder(folder.id) }
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Main Explorer Grid / List
            if (visibleItems.isEmpty()) {
                EmptyVaultState(
                    title = if (state.searchQuery.isNotEmpty()) "No matching files" else stringResource(id = R.string.files_empty_title),
                    subtitle = if (state.searchQuery.isNotEmpty()) {
                        "Try another keyword or clear your active file type filter."
                    } else {
                        stringResource(id = R.string.files_empty_subtitle)
                    },
                    actionLabel = if (state.searchQuery.isEmpty()) "Upload files" else "Clear search",
                    onAction = {
                        if (state.searchQuery.isEmpty()) onOpenUpload()
                        else {
                            onSearchChange("")
                            onFilterChange(FileFilter.ALL)
                        }
                    },
                    modifier = Modifier.weight(1f)
                )
            } else if (state.isGridView) {
                BoxWithConstraints(modifier = Modifier.weight(1f)) {
                    val columns = when {
                        maxWidth >= 680.dp -> 4
                        maxWidth >= 500.dp -> 3
                        else -> 2
                    }
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(columns),
                        contentPadding = PaddingValues(bottom = 104.dp, top = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        itemsIndexed(visibleItems, key = { _, item -> item.id }) { index, item ->
                            val isSelected = item.id in state.selectedIds
                            val folderStats = if (item.isFolder) state.folderStats(item.id) else null
                            val locationLabel = if (isSearchOrFilterActive) state.folderPathLabel(item.parentFolderId) else null
                            StaggeredEntrance(index = index) {
                                FileGridCard(
                                    item = item,
                                    folderStats = folderStats,
                                    locationLabel = locationLabel,
                                    selected = isSelected,
                                    showThumbnail = state.dataSaverThumbnails,
                                    onClick = {
                                        if (isSelectionMode) onToggleSelect(item.id)
                                        else onOpenItem(item, visibleItems)
                                    },
                                    onLongClick = { onToggleSelect(item.id) },
                                    onRename = { renameTarget = item },
                                    onMove = { moveTargets = setOf(item.id) },
                                    onShare = { shareTarget = item },
                                    onDownload = { onDownloadFile(item) },
                                    onToggleFavourite = { onToggleFavourite(item.id) },
                                    onDelete = { onMoveToTrash(setOf(item.id)) }
                                )
                            }
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(bottom = 104.dp, top = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    itemsIndexed(visibleItems, key = { _, item -> item.id }) { index, item ->
                        val isSelected = item.id in state.selectedIds
                        val folderStats = if (item.isFolder) state.folderStats(item.id) else null
                        val locationLabel = if (isSearchOrFilterActive) state.folderPathLabel(item.parentFolderId) else null
                        StaggeredEntrance(index = index) {
                            FileListRowCard(
                                item = item,
                                folderStats = folderStats,
                                locationLabel = locationLabel,
                                selected = isSelected,
                                showThumbnail = state.dataSaverThumbnails,
                                onClick = {
                                    if (isSelectionMode) onToggleSelect(item.id)
                                    else onOpenItem(item, visibleItems)
                                },
                                onLongClick = { onToggleSelect(item.id) },
                                onRename = { renameTarget = item },
                                onMove = { moveTargets = setOf(item.id) },
                                onShare = { shareTarget = item },
                                onDownload = { onDownloadFile(item) },
                                onToggleFavourite = { onToggleFavourite(item.id) },
                                onDelete = { onMoveToTrash(setOf(item.id)) }
                            )
                        }
                    }
                }
            }
        }
    }

    // New Folder Dialog
    if (showNewFolderDialog) {
        var folderName by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showNewFolderDialog = false },
            title = { Text("Create new folder") },
            text = {
                OutlinedTextField(
                    value = folderName,
                    onValueChange = { folderName = it },
                    placeholder = { Text("e.g. Client Deliverables") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onCreateFolder(folderName)
                        showNewFolderDialog = false
                    },
                    enabled = folderName.trim().isNotEmpty()
                ) {
                    Text("Create")
                }
            },
            dismissButton = {
                TextButton(onClick = { showNewFolderDialog = false }) { Text("Cancel") }
            }
        )
    }

    // Rename Dialog
    renameTarget?.let { target ->
        var editedName by remember(target.id) { mutableStateOf(target.name) }
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("Rename ${if (target.isFolder) "folder" else "file"}") },
            text = {
                OutlinedTextField(
                    value = editedName,
                    onValueChange = { editedName = it },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onRenameItem(target.id, editedName)
                        renameTarget = null
                    },
                    enabled = editedName.trim().isNotEmpty()
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) { Text("Cancel") }
            }
        )
    }

    // Move To Folder Dialog (prevents moving a folder into itself or its own descendants)
    moveTargets?.let { idsToMove ->
        val blockedIds = remember(state.items, idsToMove) {
            state.collectDescendantIds(idsToMove, includeTrashed = false)
        }
        val validFolders = remember(state.items, blockedIds) {
            state.activeItems
                .filter { it.isFolder && it.id !in blockedIds }
                .sortedBy { state.folderPathLabel(it.id).lowercase() }
        }
        AlertDialog(
            onDismissRequest = { moveTargets = null },
            title = { Text("Move ${idsToMove.size} item${if (idsToMove.size > 1) "s" else ""} to…") },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    MoveDestinationRow(
                        name = "Vault Root",
                        subtitle = "Top-level vault",
                        onClick = {
                            onMoveItems(idsToMove, null)
                            moveTargets = null
                        }
                    )
                    validFolders.forEach { folder ->
                        MoveDestinationRow(
                            name = folder.name,
                            subtitle = state.folderPathLabel(folder.parentFolderId),
                            onClick = {
                                onMoveItems(idsToMove, folder.id)
                                moveTargets = null
                            }
                        )
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { moveTargets = null }) { Text("Cancel") }
            }
        )
    }

    // Create Share Link Dialog
    shareTarget?.let { target ->
        var selectedExpiry by remember { mutableStateOf(target.shareLink?.expiryOption ?: ShareExpiryOption.DAYS_7) }
        AlertDialog(
            onDismissRequest = { shareTarget = null },
            title = { Text("Share \"${target.name}\"") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Choose when this link should automatically expire:",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.mutedText
                    )
                    ShareExpiryOption.entries.forEach { option ->
                        val chosen = option == selectedExpiry
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (chosen) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f) else Color.Transparent,
                            border = BorderStroke(
                                1.dp,
                                if (chosen) MaterialTheme.colorScheme.primary else colors.glassBorder
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { selectedExpiry = option }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(text = option.label, style = MaterialTheme.typography.titleSmall)
                                if (chosen) {
                                    Icon(
                                        imageVector = Icons.Rounded.CheckCircle,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onCreateShareLink(target.id, selectedExpiry)
                        shareTarget = null
                    }
                ) {
                    Text("Create Link")
                }
            },
            dismissButton = {
                TextButton(onClick = { shareTarget = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun BreadcrumbChip(
    label: String,
    isCurrent: Boolean,
    onClick: () -> Unit
) {
    val colors = SkyVaultTheme.colors
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (isCurrent) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f) else Color.Transparent,
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(
                fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Medium
            ),
            color = if (isCurrent) MaterialTheme.colorScheme.primary else colors.mutedText,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
        )
    }
}

@Composable
private fun MoveDestinationRow(name: String, subtitle: String, onClick: () -> Unit) {
    val colors = SkyVaultTheme.colors
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = colors.glassSurface,
        border = BorderStroke(1.dp, colors.glassBorder),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Rounded.Folder,
                contentDescription = null,
                tint = colors.folderAccent,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column {
                Text(
                    text = name,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.mutedText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun FileGridCard(
    item: VaultItem,
    folderStats: FolderSummaryStats?,
    locationLabel: String?,
    selected: Boolean,
    showThumbnail: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onRename: () -> Unit,
    onMove: () -> Unit,
    onShare: () -> Unit,
    onDownload: () -> Unit,
    onToggleFavourite: () -> Unit,
    onDelete: () -> Unit
) {
    val colors = SkyVaultTheme.colors
    var menuExpanded by remember { mutableStateOf(false) }

    GlassCard(
        modifier = Modifier.fillMaxWidth(),
        selected = selected,
        onClick = onClick,
        onLongClick = onLongClick
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Box {
                FileThumbnailBox(
                    fileType = item.type,
                    thumbnailRes = item.thumbnailRes,
                    localUri = item.localUri,
                    remoteThumbnailUrl = item.remoteThumbnailUrl,
                    contentDescription = item.name,
                    showDataSaverThumbnail = showThumbnail,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(104.dp),
                    cornerRadius = 12.dp
                )

                if (selected) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(6.dp)
                            .size(24.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = "Selected",
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                if (item.isFavourite) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp)
                            .size(24.dp)
                            .clip(CircleShape)
                            .background(Color(0x990B1020)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Star,
                            contentDescription = "Favourite",
                            tint = Color(0xFFFBBF24),
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }

                item.durationLabel?.let { dur ->
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = Color(0xB30B1020),
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(6.dp)
                    ) {
                        Text(
                            text = dur,
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.name,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val metaLine = when {
                        item.isFolder && folderStats != null -> {
                            if (folderStats.childCount == 0) "Empty folder"
                            else "${folderStats.childCount} item${if (folderStats.childCount == 1) "" else "s"} • ${VaultFormatters.formatSize(folderStats.totalBytes)}"
                        }
                        item.isFolder -> "Folder"
                        else -> VaultFormatters.formatSize(item.sizeBytes)
                    }
                    Text(
                        text = metaLine,
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.mutedText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (locationLabel != null) {
                        Text(
                            text = locationLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Box {
                    IconButton(
                        onClick = { menuExpanded = true },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.MoreVert,
                            contentDescription = "File options",
                            tint = colors.mutedText,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    FileItemActionMenu(
                        item = item,
                        expanded = menuExpanded,
                        onDismiss = { menuExpanded = false },
                        onRename = onRename,
                        onMove = onMove,
                        onShare = onShare,
                        onDownload = onDownload,
                        onToggleFavourite = onToggleFavourite,
                        onDelete = onDelete
                    )
                }
            }
        }
    }
}

@Composable
private fun FileListRowCard(
    item: VaultItem,
    folderStats: FolderSummaryStats?,
    locationLabel: String?,
    selected: Boolean,
    showThumbnail: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onRename: () -> Unit,
    onMove: () -> Unit,
    onShare: () -> Unit,
    onDownload: () -> Unit,
    onToggleFavourite: () -> Unit,
    onDelete: () -> Unit
) {
    val colors = SkyVaultTheme.colors
    val accent = fileTypeColor(item.type)
    var menuExpanded by remember { mutableStateOf(false) }

    GlassCard(
        modifier = Modifier.fillMaxWidth(),
        selected = selected,
        onClick = onClick,
        onLongClick = onLongClick
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box {
                FileThumbnailBox(
                    fileType = item.type,
                    thumbnailRes = item.thumbnailRes,
                    localUri = item.localUri,
                    remoteThumbnailUrl = item.remoteThumbnailUrl,
                    contentDescription = item.name,
                    showDataSaverThumbnail = showThumbnail,
                    modifier = Modifier.size(48.dp),
                    cornerRadius = 12.dp
                )
                if (selected) {
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.72f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = "Selected",
                            tint = Color.White,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(accent)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    val detail = when {
                        item.isFolder && folderStats != null -> {
                            val countText = if (folderStats.childCount == 0) "Empty folder"
                            else "${folderStats.childCount} item${if (folderStats.childCount == 1) "" else "s"}"
                            "$countText • ${item.modifiedLabel}"
                        }
                        item.isFolder -> "Folder • ${item.modifiedLabel}"
                        else -> "${VaultFormatters.formatSize(item.sizeBytes)} • ${item.modifiedLabel}"
                    }
                    Text(
                        text = detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.mutedText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (locationLabel != null) {
                    Text(
                        text = locationLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (item.isFavourite) {
                Icon(
                    imageVector = Icons.Rounded.Star,
                    contentDescription = "Favourite",
                    tint = Color(0xFFFBBF24),
                    modifier = Modifier.size(18.dp)
                )
            }
            Box {
                IconButton(onClick = { menuExpanded = true }) {
                    Icon(
                        imageVector = Icons.Rounded.MoreVert,
                        contentDescription = "File options",
                        tint = colors.mutedText
                    )
                }
                FileItemActionMenu(
                    item = item,
                    expanded = menuExpanded,
                    onDismiss = { menuExpanded = false },
                    onRename = onRename,
                    onMove = onMove,
                    onShare = onShare,
                    onDownload = onDownload,
                    onToggleFavourite = onToggleFavourite,
                    onDelete = onDelete
                )
            }
        }
    }
}

@Composable
private fun FileItemActionMenu(
    item: VaultItem,
    expanded: Boolean,
    onDismiss: () -> Unit,
    onRename: () -> Unit,
    onMove: () -> Unit,
    onShare: () -> Unit,
    onDownload: () -> Unit,
    onToggleFavourite: () -> Unit,
    onDelete: () -> Unit
) {
    val colors = SkyVaultTheme.colors
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        DropdownMenuItem(
            text = { Text(if (item.isFavourite) "Remove Favourite" else "Add to Favourites") },
            leadingIcon = {
                Icon(
                    if (item.isFavourite) Icons.Rounded.Star else Icons.Outlined.StarBorder,
                    contentDescription = null,
                    tint = Color(0xFFFBBF24)
                )
            },
            onClick = {
                onDismiss()
                onToggleFavourite()
            }
        )
        if (!item.isFolder) {
            DropdownMenuItem(
                text = { Text("Download to device") },
                leadingIcon = { Icon(Icons.Outlined.Download, contentDescription = null) },
                onClick = {
                    onDismiss()
                    onDownload()
                }
            )
            DropdownMenuItem(
                text = { Text("Share link…") },
                leadingIcon = { Icon(Icons.Outlined.Link, contentDescription = null) },
                onClick = {
                    onDismiss()
                    onShare()
                }
            )
        }
        DropdownMenuItem(
            text = { Text("Rename") },
            leadingIcon = { Icon(Icons.Outlined.Edit, contentDescription = null) },
            onClick = {
                onDismiss()
                onRename()
            }
        )
        DropdownMenuItem(
            text = { Text("Move to folder…") },
            leadingIcon = { Icon(Icons.AutoMirrored.Rounded.DriveFileMove, contentDescription = null) },
            onClick = {
                onDismiss()
                onMove()
            }
        )
        DropdownMenuItem(
            text = { Text("Move to Trash", color = colors.danger) },
            leadingIcon = { Icon(Icons.Outlined.Delete, contentDescription = null, tint = colors.danger) },
            onClick = {
                onDismiss()
                onDelete()
            }
        )
    }
}
