package com.example.viewmodel

import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.B2TransferRepository
import com.example.data.MultipartUploadSession
import com.example.data.VaultFirestoreRepository
import com.example.model.AppScreen
import com.example.model.FileFilter
import com.example.model.MainTab
import com.example.model.ShareExpiryOption
import com.example.model.SortOption
import com.example.model.StorageSummary
import com.example.model.UploadStatus
import com.example.model.UploadTransfer
import com.example.model.UserProfile
import com.example.model.VaultFileType
import com.example.model.VaultItem
import com.example.ui.theme.ThemeMode
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.security.SecureRandom
import java.util.Locale

data class FolderSummaryStats(
    val childCount: Int,
    val totalBytes: Long
)

data class SkyVaultUiState(
    val screen: AppScreen = AppScreen.Main(MainTab.HOME),
    val previousTab: MainTab = MainTab.HOME,
    val user: UserProfile,
    val isLoadingSkeleton: Boolean = true,
    val syncError: String? = null,
    val accessDeniedMessage: String? = null,
    val b2ServerUrl: String = "",
    val isB2ServerConnected: Boolean = false,
    val items: List<VaultItem> = emptyList(),
    val transfers: List<UploadTransfer> = emptyList(),
    val isUploadSheetVisible: Boolean = false,
    val currentFolderId: String? = null,
    val searchQuery: String = "",
    val searchInCurrentFolderOnly: Boolean = false,
    val activeFilter: FileFilter = FileFilter.ALL,
    val sortOption: SortOption = SortOption.DATE_DESC,
    val isGridView: Boolean = true,
    val selectedIds: Set<String> = emptySet(),
    val themeMode: ThemeMode = ThemeMode.DARK,
    val reduceMotionOverride: Boolean? = null,
    val dataSaverThumbnails: Boolean = true,
    val snackbarMessage: String? = null
) {
    val activeItems: List<VaultItem>
        get() = items.filter { !it.isTrashed }

    val trashedItems: List<VaultItem>
        get() = items.filter { it.isTrashed }.sortedBy { it.trashedDaysLeft }

    val sharedItems: List<VaultItem>
        get() = activeItems.filter { it.shareLink != null }.sortedByDescending { it.shareLink?.isEnabled == true }

    val favouriteItems: List<VaultItem>
        get() = activeItems.filter { it.isFavourite && !it.isFolder }.sortedByDescending { it.modifiedEpochMs }

    val recentFiles: List<VaultItem>
        get() = activeItems.filter { !it.isFolder }.sortedByDescending { it.modifiedEpochMs }.take(8)

    val storageSummary: StorageSummary
        get() {
            val active = activeItems.filter { !it.isFolder }
            val photos = active.filter { it.type == VaultFileType.PHOTO }
            val videos = active.filter { it.type == VaultFileType.VIDEO }
            val docs = active.filter { it.type == VaultFileType.DOCUMENT }
            val audio = active.filter { it.type == VaultFileType.AUDIO }
            val other = active.filter { it.type == VaultFileType.ARCHIVE }

            val pBytes = photos.sumOf { it.sizeBytes }
            val vBytes = videos.sumOf { it.sizeBytes }
            val dBytes = docs.sumOf { it.sizeBytes }
            val aBytes = audio.sumOf { it.sizeBytes }
            val oBytes = other.sumOf { it.sizeBytes }

            return StorageSummary(
                usedBytes = pBytes + vBytes + dBytes + aBytes + oBytes,
                photosBytes = pBytes,
                videosBytes = vBytes,
                documentsBytes = dBytes,
                audioBytes = aBytes,
                otherBytes = oBytes,
                photosCount = photos.size,
                videosCount = videos.size,
                documentsCount = docs.size,
                audioCount = audio.size
            )
        }

    val activeUploadCount: Int
        get() = transfers.count { it.status == UploadStatus.UPLOADING }

    fun breadcrumbs(): List<VaultItem> {
        val trail = mutableListOf<VaultItem>()
        var cursor = currentFolderId
        var guard = 0
        while (cursor != null && guard < 16) {
            val folder = items.find { it.id == cursor && !it.isTrashed } ?: break
            trail.add(0, folder)
            cursor = folder.parentFolderId
            guard++
        }
        return trail
    }

    fun folderPathLabel(parentFolderId: String?): String {
        if (parentFolderId == null) return "Vault"
        val names = mutableListOf<String>()
        var cursor: String? = parentFolderId
        var guard = 0
        while (cursor != null && guard < 16) {
            val folder = items.find { it.id == cursor } ?: break
            names.add(0, folder.name)
            cursor = folder.parentFolderId
            guard++
        }
        return if (names.isEmpty()) "Vault" else "Vault / ${names.joinToString(" / ")}"
    }

    fun collectDescendantIds(rootIds: Set<String>, includeTrashed: Boolean = false): Set<String> {
        val pool = if (includeTrashed) items else activeItems
        val byParent = pool.groupBy { it.parentFolderId }
        val visited = mutableSetOf<String>()
        val queue = ArrayDeque<String>()
        rootIds.forEach {
            if (visited.add(it)) queue.addLast(it)
        }
        while (queue.isNotEmpty()) {
            val id = queue.removeFirst()
            byParent[id].orEmpty().forEach { child ->
                if (visited.add(child.id)) {
                    queue.addLast(child.id)
                }
            }
        }
        return visited
    }

    fun folderStats(folderId: String): FolderSummaryStats {
        val allDescendants = collectDescendantIds(setOf(folderId), includeTrashed = false) - folderId
        val activeMap = activeItems.associateBy { it.id }
        var totalSize = 0L
        allDescendants.forEach { id ->
            val item = activeMap[id]
            if (item != null && !item.isFolder) totalSize += item.sizeBytes
        }
        return FolderSummaryStats(childCount = allDescendants.size, totalBytes = totalSize)
    }

    fun filterCounts(): Map<FileFilter, Int> {
        val active = activeItems
        val recentCutoff = System.currentTimeMillis() - 7L * 86_400_000L
        return mapOf(
            FileFilter.ALL to active.size,
            FileFilter.RECENT to active.count { !it.isFolder && it.modifiedEpochMs >= recentCutoff },
            FileFilter.PHOTOS to active.count { it.type == VaultFileType.PHOTO },
            FileFilter.VIDEOS to active.count { it.type == VaultFileType.VIDEO },
            FileFilter.DOCUMENTS to active.count { it.type == VaultFileType.DOCUMENT },
            FileFilter.AUDIO to active.count { it.type == VaultFileType.AUDIO },
            FileFilter.FAVOURITES to active.count { it.isFavourite }
        )
    }

    fun visibleFilesInExplorer(): List<VaultItem> {
        val query = searchQuery.trim().lowercase(Locale.US)
        val scopedIds: Set<String>? = if (searchInCurrentFolderOnly && currentFolderId != null) {
            collectDescendantIds(setOf(currentFolderId), includeTrashed = false) - currentFolderId
        } else null

        val base = if (query.isNotEmpty() || activeFilter != FileFilter.ALL) {
            val recentCutoff = System.currentTimeMillis() - 7L * 86_400_000L
            activeItems.filter { item ->
                val matchesScope = scopedIds == null || item.id in scopedIds
                val matchesQuery = if (query.isEmpty()) {
                    true
                } else {
                    item.name.lowercase(Locale.US).contains(query) ||
                        item.mimeType.lowercase(Locale.US).contains(query) ||
                        item.type.label.lowercase(Locale.US).contains(query) ||
                        folderPathLabel(item.parentFolderId).lowercase(Locale.US).contains(query)
                }
                val matchesFilter = when (activeFilter) {
                    FileFilter.ALL -> true
                    FileFilter.RECENT -> !item.isFolder && item.modifiedEpochMs >= recentCutoff
                    FileFilter.PHOTOS -> item.type == VaultFileType.PHOTO
                    FileFilter.VIDEOS -> item.type == VaultFileType.VIDEO
                    FileFilter.DOCUMENTS -> item.type == VaultFileType.DOCUMENT
                    FileFilter.AUDIO -> item.type == VaultFileType.AUDIO
                    FileFilter.FAVOURITES -> item.isFavourite
                }
                matchesScope && matchesQuery && matchesFilter
            }.let { filtered ->
                if (activeFilter == FileFilter.RECENT && filtered.isEmpty() && query.isEmpty()) {
                    activeItems.filter { !it.isFolder }.sortedByDescending { it.modifiedEpochMs }.take(20)
                } else filtered
            }
        } else {
            activeItems.filter { it.parentFolderId == currentFolderId }
        }

        val (folders, files) = base.partition { it.isFolder }
        val sortedFolders = when (sortOption) {
            SortOption.NAME_DESC -> folders.sortedByDescending { it.name.lowercase(Locale.US) }
            SortOption.DATE_DESC -> folders.sortedByDescending { it.modifiedEpochMs }
            SortOption.DATE_ASC -> folders.sortedBy { it.modifiedEpochMs }
            else -> folders.sortedBy { it.name.lowercase(Locale.US) }
        }
        val sortedFiles = when (sortOption) {
            SortOption.DATE_DESC -> files.sortedByDescending { it.modifiedEpochMs }
            SortOption.DATE_ASC -> files.sortedBy { it.modifiedEpochMs }
            SortOption.NAME_ASC -> files.sortedBy { it.name.lowercase(Locale.US) }
            SortOption.NAME_DESC -> files.sortedByDescending { it.name.lowercase(Locale.US) }
            SortOption.SIZE_DESC -> files.sortedByDescending { it.sizeBytes }
            SortOption.TYPE -> files.sortedWith(compareBy({ it.type.ordinal }, { it.name.lowercase(Locale.US) }))
        }
        return sortedFolders + sortedFiles
    }
}

class SkyVaultViewModel(
    private val firestoreRepo: VaultFirestoreRepository,
    private val b2Repo: B2TransferRepository,
    private val currentUserId: String,
    initialUser: UserProfile
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        SkyVaultUiState(
            user = initialUser,
            b2ServerUrl = b2Repo.getServerBaseUrl(),
            isB2ServerConnected = false
        )
    )
    val uiState: StateFlow<SkyVaultUiState> = _uiState.asStateFlow()

    private val transferJobs = mutableMapOf<String, Job>()
    private val multipartSessions = mutableMapOf<String, MultipartUploadSession>()
    private val localUriCache = mutableMapOf<String, String>()
    private val remoteThumbCache = mutableMapOf<String, String>()
    private var localTxCounter = 1
    private var thumbnailRefreshJob: Job? = null

    init {
        bootstrapSession()
        observeCloudVault()
    }

    private fun bootstrapSession() {
        viewModelScope.launch {
            val u = _uiState.value.user
            firestoreRepo.ensureUserProfile(currentUserId, u.email, u.displayName)
            verifyB2ServerConnection(showFeedback = false)
            if (b2Repo.isServerConfigured()) {
                b2Repo.purgeExpiredTrash().onSuccess { purged ->
                    if (purged > 0) {
                        showMessage("Auto-emptied $purged expired Trash item(s) older than 30 days")
                    }
                }
            }
        }
    }

    private fun enrichItems(raw: List<VaultItem>): List<VaultItem> {
        return raw.map { item ->
            item.copy(
                localUri = item.localUri ?: localUriCache[item.id],
                remoteThumbnailUrl = remoteThumbCache[item.id] ?: item.remoteThumbnailUrl
            )
        }
    }

    private fun observeCloudVault() {
        viewModelScope.launch {
            firestoreRepo.observeVaultItems(currentUserId)
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val rootError = firestoreError ?: error
                    Log.w(TAG, "Error observing vault items", rootError)
                    _uiState.update {
                        it.copy(
                            isLoadingSkeleton = false,
                            syncError = rootError.message ?: "Failed to sync cloud vault"
                        )
                    }
                }
                .collect { cloudItems ->
                    val enriched = enrichItems(cloudItems)
                    _uiState.update {
                        it.copy(
                            items = enriched,
                            isLoadingSkeleton = false,
                            syncError = null
                        )
                    }
                    scheduleRemoteThumbnailRefresh(enriched)
                }
        }
    }

    private fun scheduleRemoteThumbnailRefresh(items: List<VaultItem>) {
        if (!_uiState.value.dataSaverThumbnails || !b2Repo.isServerConfigured()) return
        val candidates = items.filter { item ->
            !item.isTrashed &&
                item.remoteThumbnailUrl == null &&
                (item.b2ThumbnailKey != null || (item.type == VaultFileType.PHOTO && item.b2ObjectKey != null))
        }.map { it.id }.take(50)

        if (candidates.isEmpty()) return

        thumbnailRefreshJob?.cancel()
        thumbnailRefreshJob = viewModelScope.launch {
            val signedMap = b2Repo.fetchBatchThumbnailUrls(candidates)
            if (signedMap.isNotEmpty()) {
                remoteThumbCache.putAll(signedMap)
                _uiState.update { state ->
                    state.copy(items = enrichItems(state.items))
                }
            }
        }
    }

    fun saveAndVerifyServerUrl(url: String) {
        b2Repo.setServerBaseUrl(url)
        remoteThumbCache.clear()
        _uiState.update { it.copy(b2ServerUrl = b2Repo.getServerBaseUrl()) }
        viewModelScope.launch {
            verifyB2ServerConnection(showFeedback = true)
        }
    }

    private suspend fun verifyB2ServerConnection(showFeedback: Boolean) {
        if (!b2Repo.isServerConfigured()) {
            _uiState.update {
                it.copy(
                    isB2ServerConnected = false,
                    accessDeniedMessage = null,
                    snackbarMessage = if (showFeedback) "Cleared B2 server URL (Firestore metadata sync active)" else it.snackbarMessage
                )
            }
            return
        }

        b2Repo.verifyServerAccess()
            .onSuccess { status ->
                if (!status.allowed) {
                    _uiState.update {
                        it.copy(
                            isB2ServerConnected = false,
                            accessDeniedMessage = status.message ?: "Your Google account is not in ALLOWED_EMAILS."
                        )
                    }
                } else {
                    _uiState.update {
                        it.copy(
                            isB2ServerConnected = true,
                            accessDeniedMessage = null,
                            snackbarMessage = if (showFeedback) "Connected to Backblaze B2 Signing Server" else it.snackbarMessage
                        )
                    }
                    scheduleRemoteThumbnailRefresh(_uiState.value.items)
                }
            }
            .onFailure { err ->
                _uiState.update {
                    it.copy(
                        isB2ServerConnected = false,
                        snackbarMessage = if (showFeedback) (err.message ?: "Unable to reach signing server") else it.snackbarMessage
                    )
                }
            }
    }

    fun triggerRefresh() {
        viewModelScope.launch {
            verifyB2ServerConnection(showFeedback = false)
            scheduleRemoteThumbnailRefresh(_uiState.value.items)
            _uiState.update { it.copy(snackbarMessage = "Vault synced with Firestore") }
        }
    }

    fun selectTab(tab: MainTab) {
        _uiState.update {
            it.copy(
                screen = AppScreen.Main(tab),
                previousTab = tab,
                selectedIds = emptySet()
            )
        }
    }

    fun openCategoryInFiles(filter: FileFilter) {
        _uiState.update {
            it.copy(
                screen = AppScreen.Main(MainTab.FILES),
                previousTab = MainTab.FILES,
                activeFilter = filter,
                searchQuery = "",
                searchInCurrentFolderOnly = false,
                selectedIds = emptySet()
            )
        }
    }

    fun openTrash() {
        _uiState.update {
            val currentTab = (it.screen as? AppScreen.Main)?.tab ?: it.previousTab
            it.copy(
                screen = AppScreen.Trash,
                previousTab = currentTab,
                selectedIds = emptySet()
            )
        }
    }

    fun navigateBackFromSecondary() {
        _uiState.update { it.copy(screen = AppScreen.Main(it.previousTab)) }
    }

    fun openPreview(item: VaultItem, contextList: List<VaultItem>) {
        if (item.isFolder) {
            enterFolder(item.id)
            return
        }
        val previewable = contextList.filter { it.isPreviewable && !it.isTrashed }
        val index = previewable.indexOfFirst { it.id == item.id }.coerceAtLeast(0)
        val ids = if (previewable.isNotEmpty()) previewable.map { it.id } else listOf(item.id)
        val currentTab = (_uiState.value.screen as? AppScreen.Main)?.tab ?: _uiState.value.previousTab
        _uiState.update {
            it.copy(
                screen = AppScreen.Preview(fileIds = ids, initialIndex = index),
                previousTab = currentTab,
                selectedIds = emptySet()
            )
        }
    }

    /**
     * Resolves a direct streaming URL (short-lived B2 presigned GET URL or local device URI)
     * for live photo, video, and audio previews.
     */
    suspend fun resolvePreviewUrl(item: VaultItem): Result<String> {
        if (!item.b2ObjectKey.isNullOrBlank() && b2Repo.isServerConfigured()) {
            val signed = b2Repo.getSignedPreviewUrl(fileId = item.id, thumbnail = false)
            if (signed.isSuccess) {
                return Result.success(signed.getOrThrow().url)
            }
            if (!item.localUri.isNullOrBlank()) {
                return Result.success(item.localUri)
            }
            return Result.failure(signed.exceptionOrNull() ?: IllegalStateException("Unable to load preview URL"))
        }
        if (!item.localUri.isNullOrBlank()) {
            return Result.success(item.localUri)
        }
        return Result.failure(
            IllegalStateException(
                if (b2Repo.isServerConfigured()) {
                    "This file has no uploaded B2 object yet."
                } else {
                    "Configure your B2 Signing Server URL in Settings to stream cloud previews."
                }
            )
        )
    }

    /**
     * Downloads a PDF or text file from B2 into app cache so Android's native PdfRenderer can render it.
     */
    suspend fun resolvePreviewCacheFile(item: VaultItem): Result<File> {
        if (!item.b2ObjectKey.isNullOrBlank() && b2Repo.isServerConfigured()) {
            return b2Repo.downloadPreviewToCache(fileId = item.id, fileName = item.name)
        }
        return Result.failure(
            IllegalStateException("Connect your Backblaze B2 signing server in Settings to fetch cloud documents.")
        )
    }

    fun enterFolder(folderId: String?) {
        _uiState.update {
            it.copy(
                currentFolderId = folderId,
                activeFilter = FileFilter.ALL,
                searchQuery = "",
                searchInCurrentFolderOnly = false,
                selectedIds = emptySet()
            )
        }
    }

    fun navigateUpFolder(): Boolean {
        val currentId = _uiState.value.currentFolderId ?: return false
        val currentFolder = _uiState.value.items.find { it.id == currentId }
        _uiState.update {
            it.copy(currentFolderId = currentFolder?.parentFolderId, selectedIds = emptySet())
        }
        return true
    }

    fun updateSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
    }

    fun toggleSearchScope() {
        _uiState.update { it.copy(searchInCurrentFolderOnly = !it.searchInCurrentFolderOnly) }
    }

    fun updateFilter(filter: FileFilter) {
        _uiState.update { it.copy(activeFilter = filter, selectedIds = emptySet()) }
    }

    fun updateSort(sort: SortOption) {
        _uiState.update { it.copy(sortOption = sort) }
    }

    fun toggleViewMode() {
        _uiState.update { it.copy(isGridView = !it.isGridView) }
    }

    fun toggleSelection(itemId: String) {
        _uiState.update { state ->
            val next = state.selectedIds.toMutableSet()
            if (!next.add(itemId)) next.remove(itemId)
            state.copy(selectedIds = next)
        }
    }

    fun selectAllVisible() {
        _uiState.update { state ->
            state.copy(selectedIds = state.visibleFilesInExplorer().map { it.id }.toSet())
        }
    }

    fun clearSelection() {
        _uiState.update { it.copy(selectedIds = emptySet()) }
    }

    fun toggleFavourite(itemId: String) {
        val target = _uiState.value.items.find { it.id == itemId } ?: return
        val nextFav = !target.isFavourite
        viewModelScope.launch {
            firestoreRepo.setFavourite(currentUserId, itemId, nextFav)
                .onSuccess {
                    showMessage(if (nextFav) "Added to Favourites" else "Removed from Favourites")
                }
                .onFailure { showMessage(it.message ?: "Failed to update favourite") }
        }
    }

    fun starSelected() {
        val ids = _uiState.value.selectedIds
        if (ids.isEmpty()) return
        clearSelection()
        viewModelScope.launch {
            ids.forEach { id -> firestoreRepo.setFavourite(currentUserId, id, true) }
            showMessage("Starred ${ids.size} item${if (ids.size > 1) "s" else ""}")
        }
    }

    fun createFolder(name: String) {
        val clean = name.trim()
        if (clean.isEmpty()) return
        val parent = _uiState.value.currentFolderId
        val duplicate = _uiState.value.activeItems.any {
            it.isFolder && it.parentFolderId == parent && it.name.equals(clean, ignoreCase = true)
        }
        if (duplicate) {
            showMessage("A folder named \"$clean\" already exists here")
            return
        }
        viewModelScope.launch {
            firestoreRepo.createFileRecord(
                userId = currentUserId,
                name = clean,
                fileType = VaultFileType.FOLDER,
                parentFolderId = parent,
                sizeBytes = 0L,
                mimeType = "inode/directory"
            ).onSuccess {
                showMessage("Created folder \"$clean\"")
            }.onFailure {
                showMessage(it.message ?: "Failed to create folder")
            }
        }
    }

    fun renameItem(itemId: String, newName: String) {
        val clean = newName.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch {
            firestoreRepo.renameItem(currentUserId, itemId, clean)
                .onSuccess { showMessage("Renamed to \"$clean\"") }
                .onFailure { showMessage(it.message ?: "Rename failed") }
        }
    }

    fun moveItems(itemIds: Set<String>, targetFolderId: String?) {
        if (itemIds.isEmpty()) return
        // Prevent moving a folder into itself or any of its descendants
        val blockedTargets = _uiState.value.collectDescendantIds(itemIds, includeTrashed = false)
        if (targetFolderId != null && targetFolderId in blockedTargets) {
            showMessage("Cannot move a folder into itself or a subfolder")
            return
        }
        clearSelection()
        viewModelScope.launch {
            firestoreRepo.moveItems(currentUserId, itemIds, targetFolderId)
                .onSuccess {
                    val destLabel = _uiState.value.folderPathLabel(targetFolderId)
                    showMessage("Moved ${itemIds.size} item${if (itemIds.size > 1) "s" else ""} to $destLabel")
                }
                .onFailure { showMessage(it.message ?: "Move failed") }
        }
    }

    fun moveToTrash(itemIds: Set<String>) {
        if (itemIds.isEmpty()) return
        // Recursively include all children inside any selected folders
        val allToTrash = _uiState.value.collectDescendantIds(itemIds, includeTrashed = false)
        val currentlyInsideTrashed = _uiState.value.currentFolderId in allToTrash
        clearSelection()
        if (currentlyInsideTrashed) {
            _uiState.update { it.copy(currentFolderId = null) }
        }
        viewModelScope.launch {
            firestoreRepo.moveToTrash(currentUserId, allToTrash)
                .onSuccess {
                    val extra = allToTrash.size - itemIds.size
                    val msg = if (extra > 0) {
                        "Moved ${itemIds.size} item(s) and $extra nested item(s) to Trash"
                    } else {
                        "Moved ${itemIds.size} item${if (itemIds.size > 1) "s" else ""} to Trash"
                    }
                    showMessage(msg)
                }
                .onFailure { showMessage(it.message ?: "Failed to move to Trash") }
        }
    }

    fun restoreFromTrash(itemId: String) {
        val state = _uiState.value
        val target = state.items.find { it.id == itemId } ?: return
        val toRestore = if (target.isFolder) {
            state.collectDescendantIds(setOf(itemId), includeTrashed = true).toList()
        } else {
            listOf(itemId)
        }
        val parentIsStillTrashed = target.parentFolderId != null &&
            state.items.any { it.id == target.parentFolderId && it.isTrashed }

        viewModelScope.launch {
            firestoreRepo.restoreItemsFromTrash(
                userId = currentUserId,
                fileIds = toRestore,
                resetToRootId = if (parentIsStillTrashed) itemId else null
            )
                .onSuccess {
                    val msg = when {
                        toRestore.size > 1 -> "Restored folder and ${toRestore.size - 1} item(s)"
                        parentIsStillTrashed -> "Restored to Vault Root (original folder is in Trash)"
                        else -> "Item restored from Trash"
                    }
                    showMessage(msg)
                }
                .onFailure { showMessage(it.message ?: "Restore failed") }
        }
    }

    fun deletePermanently(itemId: String) {
        val state = _uiState.value
        val idsToPurge = state.collectDescendantIds(setOf(itemId), includeTrashed = true).toList()
        val docsToPurge = state.items.filter { it.id in idsToPurge }
        viewModelScope.launch {
            val keys = docsToPurge.flatMap { listOfNotNull(it.b2ObjectKey, it.b2ThumbnailKey) }
            if (keys.isNotEmpty() && b2Repo.isServerConfigured()) {
                val b2Res = b2Repo.permanentDeleteFromB2(keys)
                if (b2Res.isFailure) {
                    showMessage(b2Res.exceptionOrNull()?.message ?: "Failed to purge B2 versions")
                    return@launch
                }
            }
            docsToPurge.mapNotNull { it.shareLink?.token }.forEach { token ->
                b2Repo.revokeShareToken(token)
            }
            firestoreRepo.deletePermanently(currentUserId, idsToPurge)
                .onSuccess { showMessage("Permanently deleted ${idsToPurge.size} item(s) & all B2 versions") }
                .onFailure { showMessage(it.message ?: "Permanent delete failed") }
        }
    }

    fun emptyTrash() {
        val trashed = _uiState.value.trashedItems
        if (trashed.isEmpty()) return
        viewModelScope.launch {
            val keys = trashed.flatMap { listOfNotNull(it.b2ObjectKey, it.b2ThumbnailKey) }
            if (keys.isNotEmpty() && b2Repo.isServerConfigured()) {
                val b2Res = b2Repo.permanentDeleteFromB2(keys)
                if (b2Res.isFailure) {
                    showMessage(b2Res.exceptionOrNull()?.message ?: "Failed to purge B2 versions")
                    return@launch
                }
            }
            trashed.mapNotNull { it.shareLink?.token }.forEach { token ->
                b2Repo.revokeShareToken(token)
            }
            firestoreRepo.deletePermanently(currentUserId, trashed.map { it.id })
                .onSuccess { showMessage("Emptied ${trashed.size} item(s) permanently") }
                .onFailure { showMessage(it.message ?: "Failed to empty Trash") }
        }
    }

    fun createOrUpdateShareLink(itemId: String, expiryOption: ShareExpiryOption) {
        val existing = _uiState.value.items.find { it.id == itemId }
        val previousToken = existing?.shareLink?.token
        val token = previousToken?.takeIf { it.length >= 16 } ?: generateSecureShareToken()
        val base = b2Repo.getServerBaseUrl().ifBlank { "https://skyvault.app" }
        val url = "$base/s/$token"
        viewModelScope.launch {
            firestoreRepo.updateShareLink(currentUserId, itemId, token, url, expiryOption)
                .onSuccess {
                    b2Repo.registerShareToken(fileId = itemId, token = token, previousToken = previousToken)
                    showMessage("Share link ready (${expiryOption.label})")
                }
                .onFailure { showMessage(it.message ?: "Failed to create share link") }
        }
    }

    fun toggleShareLinkEnabled(itemId: String, enabled: Boolean) {
        viewModelScope.launch {
            firestoreRepo.toggleShareEnabled(currentUserId, itemId, enabled)
                .onSuccess { showMessage(if (enabled) "Share link enabled" else "Share link turned off") }
                .onFailure { showMessage(it.message ?: "Failed to update share link") }
        }
    }

    fun revokeShareLink(itemId: String) {
        val token = _uiState.value.items.find { it.id == itemId }?.shareLink?.token
        viewModelScope.launch {
            if (!token.isNullOrBlank()) {
                b2Repo.revokeShareToken(token)
            }
            firestoreRepo.revokeShareLink(currentUserId, itemId)
                .onSuccess { showMessage("Share link revoked") }
                .onFailure { showMessage(it.message ?: "Failed to revoke share link") }
        }
    }

    private fun generateSecureShareToken(): String {
        val bytes = ByteArray(18)
        secureRandom.nextBytes(bytes)
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789_-"
        val sb = StringBuilder("sv_")
        for (b in bytes) {
            sb.append(alphabet[(b.toInt() and 0xFF) % alphabet.length])
        }
        return sb.toString()
    }

    fun setUploadSheetVisible(visible: Boolean) {
        _uiState.update { it.copy(isUploadSheetVisible = visible) }
    }

    /**
     * Enqueues a real user-picked file for direct Backblaze B2 upload (presigned single-part or
     * resumable multipart) + thumbnail generation + Firestore metadata persistence.
     */
    fun enqueuePickedFile(fileName: String, mimeType: String, sizeBytes: Long, localUri: String?) {
        val safeSize = sizeBytes.coerceAtLeast(1L)
        val summary = _uiState.value.storageSummary
        if (summary.usedBytes + safeSize > summary.limitBytes) {
            showMessage("Upload blocked: 1000 GB vault quota exceeded")
            return
        }

        val type = when {
            mimeType.startsWith("image/") -> VaultFileType.PHOTO
            mimeType.startsWith("video/") -> VaultFileType.VIDEO
            mimeType.startsWith("audio/") -> VaultFileType.AUDIO
            mimeType == "application/zip" || fileName.endsWith(".zip", ignoreCase = true) -> VaultFileType.ARCHIVE
            else -> VaultFileType.DOCUMENT
        }
        val isMultipart = safeSize > B2TransferRepository.MAX_SINGLE_PART_BYTES
        val parts = if (isMultipart) ((safeSize + 8_388_607L) / 8_388_608L).toInt().coerceAtLeast(2) else 1

        val txId = "tx_${System.currentTimeMillis()}_${localTxCounter++}"
        val tx = UploadTransfer(
            id = txId,
            fileName = fileName,
            fileType = type,
            totalBytes = safeSize,
            uploadedBytes = 0L,
            speedBytesPerSec = 0L,
            status = UploadStatus.UPLOADING,
            isMultipart = isMultipart,
            currentPart = 1,
            totalParts = parts,
            parentFolderId = _uiState.value.currentFolderId,
            localUri = localUri,
            mimeType = mimeType
        )
        _uiState.update {
            it.copy(
                transfers = listOf(tx) + it.transfers,
                isUploadSheetVisible = true
            )
        }
        launchTransferJob(txId)
    }

    fun pauseTransfer(transferId: String) {
        transferJobs[transferId]?.cancel()
        transferJobs.remove(transferId)
        _uiState.update { state ->
            state.copy(
                transfers = state.transfers.map {
                    if (it.id == transferId && it.status == UploadStatus.UPLOADING) {
                        it.copy(status = UploadStatus.PAUSED, speedBytesPerSec = 0L)
                    } else it
                }
            )
        }
    }

    fun resumeOrRetryTransfer(transferId: String) {
        _uiState.update { state ->
            state.copy(
                transfers = state.transfers.map {
                    if (it.id == transferId && (it.status == UploadStatus.PAUSED || it.status == UploadStatus.FAILED)) {
                        it.copy(status = UploadStatus.UPLOADING, errorMessage = null)
                    } else it
                }
            )
        }
        launchTransferJob(transferId)
    }

    fun cancelTransfer(transferId: String) {
        transferJobs[transferId]?.cancel()
        transferJobs.remove(transferId)
        val session = multipartSessions.remove(transferId)
        if (session != null) {
            viewModelScope.launch { b2Repo.abortMultipart(session) }
        }
        _uiState.update { state ->
            state.copy(transfers = state.transfers.filterNot { it.id == transferId })
        }
    }

    private fun launchTransferJob(transferId: String) {
        transferJobs[transferId]?.cancel()
        transferJobs[transferId] = viewModelScope.launch {
            val tx = _uiState.value.transfers.find { it.id == transferId } ?: return@launch
            val parsedUri = tx.localUri?.let { runCatching { Uri.parse(it) }.getOrNull() }

            try {
                if (b2Repo.isServerConfigured() && parsedUri != null) {
                    val result = b2Repo.uploadUriToB2(
                        uri = parsedUri,
                        fileName = tx.fileName,
                        mimeType = tx.mimeType,
                        totalBytes = tx.totalBytes,
                        existingSession = multipartSessions[transferId],
                        onSessionCreated = { session -> multipartSessions[transferId] = session },
                        onProgress = { tick ->
                            _uiState.update { state ->
                                state.copy(
                                    transfers = state.transfers.map {
                                        if (it.id == transferId) {
                                            it.copy(
                                                uploadedBytes = tick.uploadedBytes,
                                                speedBytesPerSec = tick.speedBytesPerSec,
                                                currentPart = tick.currentPart,
                                                totalParts = tick.totalParts
                                            )
                                        } else it
                                    }
                                )
                            }
                        }
                    )

                    if (tx.localUri != null) {
                        localUriCache[result.fileId] = tx.localUri
                    }

                    val saved = firestoreRepo.createFileRecord(
                        userId = currentUserId,
                        fileId = result.fileId,
                        name = tx.fileName,
                        fileType = tx.fileType,
                        parentFolderId = tx.parentFolderId,
                        sizeBytes = result.totalBytes,
                        mimeType = tx.mimeType,
                        b2ObjectKey = result.objectKey,
                        b2ThumbnailKey = result.thumbnailKey,
                        durationLabel = result.durationLabel,
                        pageCount = result.pageCount
                    )
                    if (saved.isFailure) {
                        throw saved.exceptionOrNull() ?: IllegalStateException("Failed to save file metadata to Firestore")
                    }
                    multipartSessions.remove(transferId)
                } else {
                    val localMeta = if (parsedUri != null) {
                        b2Repo.extractLocalMetadata(parsedUri, tx.mimeType, tx.fileName)
                    } else null

                    val saved = firestoreRepo.createFileRecord(
                        userId = currentUserId,
                        name = tx.fileName,
                        fileType = tx.fileType,
                        parentFolderId = tx.parentFolderId,
                        sizeBytes = tx.totalBytes,
                        mimeType = tx.mimeType,
                        durationLabel = localMeta?.durationLabel,
                        pageCount = localMeta?.pageCount
                    )
                    if (saved.isFailure) {
                        throw saved.exceptionOrNull() ?: IllegalStateException("Failed to save file metadata")
                    }
                    val docId = saved.getOrNull()
                    if (docId != null && tx.localUri != null) {
                        localUriCache[docId] = tx.localUri
                        _uiState.update { state -> state.copy(items = enrichItems(state.items)) }
                    }
                }

                _uiState.update { state ->
                    state.copy(
                        transfers = state.transfers.map {
                            if (it.id == transferId) {
                                it.copy(
                                    uploadedBytes = it.totalBytes,
                                    currentPart = it.totalParts,
                                    speedBytesPerSec = 0L,
                                    status = UploadStatus.COMPLETED
                                )
                            } else it
                        },
                        snackbarMessage = if (b2Repo.isServerConfigured()) {
                            "Uploaded \"${tx.fileName}\" to Backblaze B2"
                        } else {
                            "Indexed \"${tx.fileName}\" in Firestore (set B2 Server URL in Settings for binary upload)"
                        }
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Transfer $transferId failed", e)
                _uiState.update { state ->
                    state.copy(
                        transfers = state.transfers.map {
                            if (it.id == transferId) {
                                it.copy(
                                    status = UploadStatus.FAILED,
                                    speedBytesPerSec = 0L,
                                    errorMessage = e.message ?: "Upload failed"
                                )
                            } else it
                        }
                    )
                }
            } finally {
                transferJobs.remove(transferId)
            }
        }
    }

    fun downloadFile(item: VaultItem) {
        viewModelScope.launch {
            showMessage("Requesting signed B2 download for \"${item.name}\"…")
            b2Repo.downloadFileToDevice(
                fileId = item.id,
                fallbackName = item.name,
                mimeType = item.mimeType
            ).onSuccess { savedName ->
                showMessage("Saved \"$savedName\" to Downloads/SkyVault")
            }.onFailure { err ->
                showMessage(err.message ?: "Download failed")
            }
        }
    }

    fun setThemeMode(mode: ThemeMode) {
        _uiState.update { it.copy(themeMode = mode) }
    }

    fun setReduceMotionOverride(enabled: Boolean) {
        _uiState.update { it.copy(reduceMotionOverride = enabled) }
    }

    fun setDataSaverThumbnails(enabled: Boolean) {
        _uiState.update { it.copy(dataSaverThumbnails = enabled) }
        if (enabled) {
            scheduleRemoteThumbnailRefresh(_uiState.value.items)
        }
    }

    fun showMessage(message: String) {
        _uiState.update { it.copy(snackbarMessage = message) }
    }

    fun clearMessage() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }

    override fun onCleared() {
        super.onCleared()
        thumbnailRefreshJob?.cancel()
        transferJobs.values.forEach { it.cancel() }
        transferJobs.clear()
    }

    private companion object {
        const val TAG = "SkyVaultVM"
        val secureRandom = SecureRandom()
    }
}
