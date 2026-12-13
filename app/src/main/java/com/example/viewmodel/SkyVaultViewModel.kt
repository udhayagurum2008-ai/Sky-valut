package com.example.viewmodel

import android.net.Uri
import android.util.Log
import android.webkit.MimeTypeMap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.B2ConnectionStatus
import com.example.data.B2ConnectionTestResult
import com.example.data.B2Credentials
import com.example.data.B2CredentialsStore
import com.example.data.B2ObjectEntry
import com.example.data.B2SigV4Signer
import com.example.data.DirectB2S3Client
import com.example.data.InternalVaultMigrator
import com.example.data.MigrationProgress
import com.example.data.VaultCacheManager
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
import java.text.SimpleDateFormat
import java.util.Date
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
    val b2Credentials: B2Credentials? = null,
    val b2BucketName: String = "",
    val isB2Connected: Boolean = false,
    val isTestingB2Connection: Boolean = false,
    val b2ConnectionTestResult: B2ConnectionTestResult? = null,
    val localCacheBytes: Long = 0L,
    val internalVaultFilesCount: Int = 0,
    val internalVaultTotalBytes: Long = 0L,
    val migrationProgress: MigrationProgress = MigrationProgress(),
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

    fun folderPrefixFor(parentFolderId: String?): String {
        if (parentFolderId == null) return ""
        val names = mutableListOf<String>()
        var cursor: String? = parentFolderId
        var guard = 0
        while (cursor != null && guard < 16) {
            val folder = items.find { it.id == cursor } ?: break
            names.add(0, folder.name.trim('/'))
            cursor = folder.parentFolderId
            guard++
        }
        return names.filter { it.isNotBlank() }.joinToString("/")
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
    private val credentialsStore: B2CredentialsStore,
    private val s3Client: DirectB2S3Client,
    private val cacheManager: VaultCacheManager,
    private val internalMigrator: InternalVaultMigrator,
    private val currentUserId: String,
    initialUser: UserProfile
) : ViewModel() {

    private val storedInitialCreds = credentialsStore.load()

    private val _uiState = MutableStateFlow(
        SkyVaultUiState(
            user = initialUser,
            b2Credentials = storedInitialCreds,
            b2BucketName = storedInitialCreds?.normalizedBucket.orEmpty(),
            isB2Connected = storedInitialCreds != null
        )
    )
    val uiState: StateFlow<SkyVaultUiState> = _uiState.asStateFlow()

    private val transferJobs = mutableMapOf<String, Job>()
    private val transferObjectKeys = mutableMapOf<String, String>()
    private var latestFirestoreItems: List<VaultItem> = emptyList()
    private var latestB2Objects: List<B2ObjectEntry>? = null
    private var localTxCounter = 1
    private var migrationJob: Job? = null

    init {
        bootstrapSession()
        observeFirestoreMetadata()
    }

    private fun bootstrapSession() {
        viewModelScope.launch {
            val u = _uiState.value.user
            firestoreRepo.ensureUserProfile(currentUserId, u.email, u.displayName)
            refreshCacheAndInternalFiles()
            val creds = credentialsStore.load()
            if (creds != null) {
                refreshBucketFromB2(creds, showFeedback = false)
            } else {
                _uiState.update { it.copy(isLoadingSkeleton = false, isB2Connected = false) }
            }
        }
    }

    private fun observeFirestoreMetadata() {
        viewModelScope.launch {
            firestoreRepo.observeVaultItems(currentUserId)
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    Log.w(TAG, "Error observing Firestore metadata", firestoreError ?: error)
                }
                .collect { cloudDocs ->
                    latestFirestoreItems = cloudDocs
                    reconcileAndPublishItems()
                }
        }
    }

    /**
     * Populates the file list directly from Backblaze B2 (ListObjectsV2 with pagination)
     * whenever B2 credentials are configured, reconciling favourites/trash/share metadata
     * from Firestore by exact B2 object key.
     */
    private suspend fun refreshBucketFromB2(creds: B2Credentials, showFeedback: Boolean) {
        val result = s3Client.listAllObjects(creds)
        result.onSuccess { entries ->
            latestB2Objects = entries
            _uiState.update {
                it.copy(
                    b2Credentials = creds,
                    b2BucketName = creds.normalizedBucket,
                    isB2Connected = true,
                    isLoadingSkeleton = false,
                    syncError = null,
                    snackbarMessage = if (showFeedback) {
                        val fileCount = entries.count { e ->
                            !e.key.startsWith(DirectB2S3Client.THUMBNAIL_PREFIX) && !e.key.endsWith("/")
                        }
                        "Synced $fileCount file${if (fileCount == 1) "" else "s"} from B2 bucket \"${creds.normalizedBucket}\""
                    } else it.snackbarMessage
                )
            }
            reconcileAndPublishItems()
        }.onFailure { err ->
            Log.w(TAG, "Failed to list B2 bucket objects", err)
            _uiState.update {
                it.copy(
                    isLoadingSkeleton = false,
                    syncError = err.message ?: "Unable to sync Backblaze B2 bucket",
                    snackbarMessage = if (showFeedback) (err.message ?: "B2 bucket sync failed") else it.snackbarMessage
                )
            }
        }
    }

    private fun reconcileAndPublishItems() {
        val creds = _uiState.value.b2Credentials
        val b2Objects = latestB2Objects
        val showThumbs = _uiState.value.dataSaverThumbnails

        if (creds == null || b2Objects == null) {
            // B2 not yet configured or first sync pending
            if (creds == null) {
                _uiState.update {
                    it.copy(items = emptyList(), isLoadingSkeleton = false)
                }
            }
            return
        }

        val thumbKeys = b2Objects
            .asSequence()
            .map { it.key }
            .filter { it.startsWith(DirectB2S3Client.THUMBNAIL_PREFIX) }
            .toHashSet()

        val firestoreByKey = latestFirestoreItems
            .filter { !it.b2ObjectKey.isNullOrBlank() }
            .associateBy { it.b2ObjectKey!! }

        val folderItemsByPath = linkedMapOf<String, VaultItem>()
        val fileItems = mutableListOf<VaultItem>()

        fun ensureFolderHierarchy(folderPath: String, modifiedMs: Long): String? {
            val clean = folderPath.trim('/')
            if (clean.isEmpty()) return null
            val segments = clean.split('/').filter { it.isNotBlank() }
            var accPath = ""
            var parentId: String? = null
            for (seg in segments) {
                accPath = if (accPath.isEmpty()) seg else "$accPath/$seg"
                val folderKey = "$accPath/"
                val existing = folderItemsByPath[accPath]
                if (existing != null) {
                    parentId = existing.id
                } else {
                    val fsMatch = firestoreByKey[folderKey]
                    val folderId = fsMatch?.id ?: deterministicFolderId(accPath)
                    val item = VaultItem(
                        id = folderId,
                        name = seg,
                        type = VaultFileType.FOLDER,
                        parentFolderId = parentId,
                        sizeBytes = 0L,
                        mimeType = "inode/directory",
                        modifiedLabel = fsMatch?.modifiedLabel ?: formatRelativeDate(modifiedMs),
                        modifiedEpochMs = fsMatch?.modifiedEpochMs ?: modifiedMs,
                        isFavourite = fsMatch?.isFavourite ?: false,
                        isTrashed = fsMatch?.isTrashed ?: false,
                        trashedDaysLeft = fsMatch?.trashedDaysLeft ?: 30,
                        b2ObjectKey = folderKey
                    )
                    folderItemsByPath[accPath] = item
                    parentId = folderId
                }
            }
            return parentId
        }

        for (entry in b2Objects) {
            if (entry.key.startsWith(DirectB2S3Client.THUMBNAIL_PREFIX)) continue

            if (entry.key.endsWith("/")) {
                ensureFolderHierarchy(entry.key.trimEnd('/'), entry.lastModifiedMs)
                continue
            }

            val cleanKey = entry.key.trimStart('/')
            if (cleanKey.isEmpty()) continue
            val lastSlash = cleanKey.lastIndexOf('/')
            val folderPath = if (lastSlash >= 0) cleanKey.substring(0, lastSlash) else ""
            val fileName = if (lastSlash >= 0) cleanKey.substring(lastSlash + 1) else cleanKey
            if (fileName.isBlank()) continue

            val parentFolderId = ensureFolderHierarchy(folderPath, entry.lastModifiedMs)
            val fsMatch = firestoreByKey[entry.key]
            val mimeType = fsMatch?.mimeType?.takeIf { it.isNotBlank() && it != "application/octet-stream" }
                ?: inferMimeTypeFromName(fileName)
            val fileType = inferVaultFileType(fileName, mimeType)

            val candidateThumbKey = fsMatch?.b2ThumbnailKey?.takeIf { it in thumbKeys }
                ?: DirectB2S3Client.thumbnailKeyFor(entry.key).takeIf { it in thumbKeys }

            val thumbUrl: String? = if (!showThumbs) {
                null
            } else if (candidateThumbKey != null) {
                s3Client.presignGetUrl(creds, candidateThumbKey)
            } else if (fileType == VaultFileType.PHOTO && entry.sizeBytes <= 8L * 1024L * 1024L) {
                s3Client.presignGetUrl(creds, entry.key)
            } else {
                null
            }

            fileItems.add(
                VaultItem(
                    id = fsMatch?.id ?: deterministicObjectId(entry.key),
                    name = fileName,
                    type = fileType,
                    parentFolderId = parentFolderId,
                    sizeBytes = entry.sizeBytes,
                    mimeType = mimeType,
                    modifiedLabel = if (fsMatch?.isTrashed == true) {
                        fsMatch.modifiedLabel
                    } else {
                        formatRelativeDate(entry.lastModifiedMs)
                    },
                    modifiedEpochMs = entry.lastModifiedMs,
                    isFavourite = fsMatch?.isFavourite ?: false,
                    isTrashed = fsMatch?.isTrashed ?: false,
                    trashedDaysLeft = fsMatch?.trashedDaysLeft ?: 30,
                    remoteThumbnailUrl = thumbUrl,
                    durationLabel = fsMatch?.durationLabel,
                    pageCount = fsMatch?.pageCount,
                    shareLink = fsMatch?.shareLink,
                    b2VersionsCount = fsMatch?.b2VersionsCount ?: 1,
                    b2ObjectKey = entry.key,
                    b2ThumbnailKey = candidateThumbKey
                )
            )
        }

        val combined = folderItemsByPath.values.toList() + fileItems
        _uiState.update { state ->
            // If currentFolderId no longer exists in B2, return safely to root
            val validCurrentFolder = state.currentFolderId?.takeIf { fid ->
                combined.any { it.id == fid && it.isFolder && !it.isTrashed }
            }
            state.copy(
                items = combined,
                currentFolderId = validCurrentFolder,
                isLoadingSkeleton = false
            )
        }
    }

    // --- Cloud Account Settings (Backblaze B2 S3 Credentials) ---

    fun openCloudAccount() {
        _uiState.update {
            val currentTab = (it.screen as? AppScreen.Main)?.tab ?: it.previousTab
            it.copy(
                screen = AppScreen.CloudAccount,
                previousTab = currentTab,
                b2ConnectionTestResult = null,
                selectedIds = emptySet()
            )
        }
    }

    fun testB2Connection(credentials: B2Credentials) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isTestingB2Connection = true,
                    b2ConnectionTestResult = null
                )
            }
            val result = s3Client.testConnection(credentials)
            _uiState.update {
                it.copy(
                    isTestingB2Connection = false,
                    b2ConnectionTestResult = result
                )
            }
        }
    }

    fun saveB2Credentials(credentials: B2Credentials) {
        viewModelScope.launch {
            val validationError = credentials.validate()
            if (validationError != null) {
                _uiState.update {
                    it.copy(
                        b2ConnectionTestResult = B2ConnectionTestResult(
                            status = B2ConnectionStatus.NETWORK_ERROR,
                            message = validationError
                        )
                    )
                }
                return@launch
            }

            _uiState.update { it.copy(isTestingB2Connection = true, b2ConnectionTestResult = null) }
            val testResult = s3Client.testConnection(credentials)
            if (testResult.status != B2ConnectionStatus.CONNECTED) {
                _uiState.update {
                    it.copy(
                        isTestingB2Connection = false,
                        b2ConnectionTestResult = testResult,
                        snackbarMessage = testResult.message
                    )
                }
                return@launch
            }

            credentialsStore.save(credentials)
                .onSuccess {
                    _uiState.update {
                        it.copy(
                            isTestingB2Connection = false,
                            b2Credentials = credentials,
                            b2BucketName = credentials.normalizedBucket,
                            isB2Connected = true,
                            b2ConnectionTestResult = testResult,
                            snackbarMessage = "Cloud account saved (encrypted with Android Keystore)"
                        )
                    }
                    refreshBucketFromB2(credentials, showFeedback = true)
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isTestingB2Connection = false,
                            snackbarMessage = err.message ?: "Failed to encrypt and save credentials"
                        )
                    }
                }
        }
    }

    fun clearB2Credentials() {
        credentialsStore.clear()
        latestB2Objects = null
        _uiState.update {
            it.copy(
                b2Credentials = null,
                b2BucketName = "",
                isB2Connected = false,
                b2ConnectionTestResult = null,
                items = emptyList(),
                currentFolderId = null,
                snackbarMessage = "Cleared saved Backblaze B2 credentials"
            )
        }
    }

    // --- Local Cache (200 MB Strict LRU Cap) & Legacy Internal Storage Migration ---

    fun refreshCacheAndInternalFiles() {
        viewModelScope.launch {
            cacheManager.enforceLruCap()
            val cacheBytes = cacheManager.getTotalCacheBytes()
            val internalFiles = internalMigrator.scanInternalVaultFiles()
            _uiState.update {
                it.copy(
                    localCacheBytes = cacheBytes,
                    internalVaultFilesCount = internalFiles.size,
                    internalVaultTotalBytes = internalFiles.sumOf { f -> f.sizeBytes }
                )
            }
        }
    }

    fun clearLocalCache() {
        viewModelScope.launch {
            val freed = cacheManager.clearAllCaches()
            val remaining = cacheManager.getTotalCacheBytes()
            _uiState.update {
                it.copy(
                    localCacheBytes = remaining,
                    snackbarMessage = if (freed > 0L) {
                        "Cleared ${com.example.model.VaultFormatters.formatSize(freed)} of cached previews & media"
                    } else {
                        "Cache is already empty"
                    }
                )
            }
        }
    }

    fun migrateInternalFilesToCloud() {
        val creds = _uiState.value.b2Credentials
        if (creds == null) {
            showMessage("Set up your Backblaze B2 Cloud account in Settings first.")
            return
        }
        if (migrationJob?.isActive == true) return

        migrationJob = viewModelScope.launch {
            val summary = internalMigrator.migrateAllToCloud(
                credentials = creds,
                s3Client = s3Client,
                onProgress = { progress ->
                    _uiState.update { it.copy(migrationProgress = progress) }
                }
            )
            refreshCacheAndInternalFiles()
            refreshBucketFromB2(creds, showFeedback = false)
            summary.lastSummary?.let { showMessage(it) }
        }
    }

    // --- Navigation & Refresh ---

    fun triggerRefresh() {
        viewModelScope.launch {
            refreshCacheAndInternalFiles()
            val creds = _uiState.value.b2Credentials
            if (creds != null) {
                refreshBucketFromB2(creds, showFeedback = true)
            } else {
                showMessage("Configure your Backblaze B2 Cloud account in Settings to sync files")
            }
        }
    }

    fun selectTab(tab: MainTab) {
        if (tab == MainTab.SETTINGS) {
            refreshCacheAndInternalFiles()
        }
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
        val prev = _uiState.value.previousTab
        if (prev == MainTab.SETTINGS) {
            refreshCacheAndInternalFiles()
        }
        _uiState.update { it.copy(screen = AppScreen.Main(prev)) }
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
     * Generates a temporary presigned Backblaze B2 GET URL valid for 6 hours (21,600 seconds)
     * so videos, audio, and photos stream directly from B2 in SkyVault's player AND in "Open with"
     * (e.g., VLC) without downloading the full file first.
     */
    suspend fun resolvePreviewUrl(item: VaultItem): Result<String> {
        val creds = _uiState.value.b2Credentials
        val key = item.b2ObjectKey
        if (creds != null && !key.isNullOrBlank()) {
            return runCatching {
                s3Client.presignGetUrl(
                    credentials = creds,
                    objectKey = key,
                    expiresSeconds = DirectB2S3Client.DEFAULT_STREAM_EXPIRY_SECONDS,
                    mimeType = item.mimeType
                )
            }
        }
        if (!item.localUri.isNullOrBlank()) {
            return Result.success(item.localUri)
        }
        return Result.failure(
            IllegalStateException("Configure your Backblaze B2 Cloud account in Settings to stream files.")
        )
    }

    /**
     * Downloads a PDF or plain-text file from B2 into SkyVault's 200 MB LRU preview cache
     * so Android's native PdfRenderer can display it cleanly.
     */
    suspend fun resolvePreviewCacheFile(item: VaultItem): Result<File> {
        val creds = _uiState.value.b2Credentials
            ?: return Result.failure(IllegalStateException("Configure your Backblaze B2 Cloud account in Settings."))
        val key = item.b2ObjectKey
            ?: return Result.failure(IllegalStateException("Missing Backblaze B2 object key for ${item.name}"))
        val result = s3Client.downloadToPreviewCache(
            credentials = creds,
            objectKey = key,
            cacheId = item.id,
            fileName = item.name
        )
        refreshCacheAndInternalFiles()
        return result
    }

    // --- Explorer Navigation, Search, Selection ---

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

    // --- Metadata & B2 Bucket Operations ---

    private suspend fun ensureFirestoreDocForItem(item: VaultItem): String {
        val existsInFs = latestFirestoreItems.any { it.id == item.id }
        if (existsInFs) return item.id
        val created = firestoreRepo.createFileRecord(
            userId = currentUserId,
            fileId = item.id,
            name = item.name,
            fileType = item.type,
            parentFolderId = item.parentFolderId,
            sizeBytes = item.sizeBytes,
            mimeType = item.mimeType,
            b2ObjectKey = item.b2ObjectKey,
            b2ThumbnailKey = item.b2ThumbnailKey,
            durationLabel = item.durationLabel,
            pageCount = item.pageCount
        )
        return created.getOrDefault(item.id)
    }

    fun toggleFavourite(itemId: String) {
        val target = _uiState.value.items.find { it.id == itemId } ?: return
        val nextFav = !target.isFavourite
        viewModelScope.launch {
            val docId = ensureFirestoreDocForItem(target)
            firestoreRepo.setFavourite(currentUserId, docId, nextFav)
                .onSuccess {
                    showMessage(if (nextFav) "Added to Favourites" else "Removed from Favourites")
                }
                .onFailure { showMessage(it.message ?: "Failed to update favourite") }
        }
    }

    fun starSelected() {
        val ids = _uiState.value.selectedIds
        if (ids.isEmpty()) return
        val itemsToStar = _uiState.value.items.filter { it.id in ids }
        clearSelection()
        viewModelScope.launch {
            itemsToStar.forEach { item ->
                val docId = ensureFirestoreDocForItem(item)
                firestoreRepo.setFavourite(currentUserId, docId, true)
            }
            showMessage("Starred ${ids.size} item${if (ids.size > 1) "s" else ""}")
        }
    }

    fun createFolder(name: String) {
        val clean = name.trim().replace("/", "_")
        if (clean.isEmpty()) return
        val creds = _uiState.value.b2Credentials
        if (creds == null) {
            showMessage("Configure your Backblaze B2 Cloud account in Settings first.")
            return
        }
        val parent = _uiState.value.currentFolderId
        val duplicate = _uiState.value.activeItems.any {
            it.isFolder && it.parentFolderId == parent && it.name.equals(clean, ignoreCase = true)
        }
        if (duplicate) {
            showMessage("A folder named \"$clean\" already exists here")
            return
        }
        val prefix = _uiState.value.folderPrefixFor(parent)
        val folderKey = if (prefix.isEmpty()) "$clean/" else "$prefix/$clean/"
        viewModelScope.launch {
            s3Client.createFolderMarker(creds, folderKey)
                .onSuccess {
                    firestoreRepo.createFileRecord(
                        userId = currentUserId,
                        fileId = deterministicFolderId(folderKey.trimEnd('/')),
                        name = clean,
                        fileType = VaultFileType.FOLDER,
                        parentFolderId = parent,
                        sizeBytes = 0L,
                        mimeType = "inode/directory",
                        b2ObjectKey = folderKey
                    )
                    refreshBucketFromB2(creds, showFeedback = false)
                    showMessage("Created folder \"$clean\" in B2")
                }
                .onFailure { err ->
                    showMessage(err.message ?: "Failed to create folder in B2")
                }
        }
    }

    fun renameItem(itemId: String, newName: String) {
        val clean = newName.trim().replace("/", "_")
        if (clean.isEmpty()) return
        val creds = _uiState.value.b2Credentials ?: run {
            showMessage("Configure your Backblaze B2 Cloud account in Settings first.")
            return
        }
        val target = _uiState.value.items.find { it.id == itemId } ?: return
        val oldKey = target.b2ObjectKey ?: return

        viewModelScope.launch {
            if (target.isFolder) {
                val oldPrefix = oldKey.trimEnd('/') + "/"
                val parentPrefix = oldPrefix.trimEnd('/').substringBeforeLast('/', "")
                val newPrefix = if (parentPrefix.isEmpty()) "$clean/" else "$parentPrefix/$clean/"
                val descendants = latestB2Objects.orEmpty().filter { it.key == oldPrefix || it.key.startsWith(oldPrefix) }
                for (entry in descendants) {
                    val renamedKey = newPrefix + entry.key.removePrefix(oldPrefix)
                    val res = s3Client.copyAndDeleteObject(creds, entry.key, renamedKey, if (entry.key.endsWith("/")) null else entry.sizeBytes)
                    if (res.isFailure) {
                        showMessage(res.exceptionOrNull()?.message ?: "Folder rename failed")
                        return@launch
                    }
                }
                refreshBucketFromB2(creds, showFeedback = false)
                showMessage("Renamed folder to \"$clean\"")
            } else {
                val parentPrefix = oldKey.substringBeforeLast('/', "")
                val newKey = if (parentPrefix.isEmpty()) clean else "$parentPrefix/$clean"
                s3Client.copyAndDeleteObject(creds, oldKey, newKey, target.sizeBytes)
                    .onSuccess {
                        if (latestFirestoreItems.any { it.id == target.id }) {
                            firestoreRepo.deletePermanently(currentUserId, listOf(target.id))
                        }
                        refreshBucketFromB2(creds, showFeedback = false)
                        showMessage("Renamed to \"$clean\"")
                    }
                    .onFailure { err ->
                        showMessage(err.message ?: "Rename failed")
                    }
            }
        }
    }

    fun moveItems(itemIds: Set<String>, targetFolderId: String?) {
        if (itemIds.isEmpty()) return
        val creds = _uiState.value.b2Credentials ?: run {
            showMessage("Configure your Backblaze B2 Cloud account in Settings first.")
            return
        }
        val blockedTargets = _uiState.value.collectDescendantIds(itemIds, includeTrashed = false)
        if (targetFolderId != null && targetFolderId in blockedTargets) {
            showMessage("Cannot move a folder into itself or a subfolder")
            return
        }
        val destPrefix = _uiState.value.folderPrefixFor(targetFolderId)
        val itemsToMove = _uiState.value.items.filter { it.id in itemIds }
        clearSelection()

        viewModelScope.launch {
            var movedCount = 0
            for (item in itemsToMove) {
                val oldKey = item.b2ObjectKey ?: continue
                if (item.isFolder) {
                    val oldPrefix = oldKey.trimEnd('/') + "/"
                    val newBasePrefix = if (destPrefix.isEmpty()) "${item.name}/" else "$destPrefix/${item.name}/"
                    val descendants = latestB2Objects.orEmpty().filter { it.key == oldPrefix || it.key.startsWith(oldPrefix) }
                    for (entry in descendants) {
                        val newKey = newBasePrefix + entry.key.removePrefix(oldPrefix)
                        s3Client.copyAndDeleteObject(creds, entry.key, newKey, if (entry.key.endsWith("/")) null else entry.sizeBytes)
                    }
                    movedCount++
                } else {
                    val newKey = if (destPrefix.isEmpty()) item.name else "$destPrefix/${item.name}"
                    val res = s3Client.copyAndDeleteObject(creds, oldKey, newKey, item.sizeBytes)
                    if (res.isSuccess) movedCount++
                }
            }
            refreshBucketFromB2(creds, showFeedback = false)
            val destLabel = _uiState.value.folderPathLabel(targetFolderId)
            showMessage("Moved $movedCount item${if (movedCount == 1) "" else "s"} to $destLabel")
        }
    }

    fun moveToTrash(itemIds: Set<String>) {
        if (itemIds.isEmpty()) return
        val allToTrash = _uiState.value.collectDescendantIds(itemIds, includeTrashed = false)
        val itemsToTrash = _uiState.value.items.filter { it.id in allToTrash }
        val currentlyInsideTrashed = _uiState.value.currentFolderId in allToTrash
        clearSelection()
        if (currentlyInsideTrashed) {
            _uiState.update { it.copy(currentFolderId = null) }
        }
        viewModelScope.launch {
            val docIds = itemsToTrash.map { ensureFirestoreDocForItem(it) }.toSet()
            firestoreRepo.moveToTrash(currentUserId, docIds)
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
            ).onSuccess {
                showMessage(if (toRestore.size > 1) "Restored folder and ${toRestore.size - 1} item(s)" else "Item restored from Trash")
            }.onFailure { showMessage(it.message ?: "Restore failed") }
        }
    }

    fun deletePermanently(itemId: String) {
        val creds = _uiState.value.b2Credentials
        val state = _uiState.value
        val idsToPurge = state.collectDescendantIds(setOf(itemId), includeTrashed = true).toList()
        val docsToPurge = state.items.filter { it.id in idsToPurge }

        viewModelScope.launch {
            if (creds != null) {
                val keys = docsToPurge.flatMap { listOfNotNull(it.b2ObjectKey, it.b2ThumbnailKey) }.distinct()
                for (key in keys) {
                    val res = s3Client.deleteObjectAllVersions(creds, key)
                    if (res.isFailure) {
                        showMessage(res.exceptionOrNull()?.message ?: "Failed to delete \"$key\" from B2")
                        return@launch
                    }
                }
            }
            val fsIds = idsToPurge.filter { id -> latestFirestoreItems.any { it.id == id } }
            if (fsIds.isNotEmpty()) {
                firestoreRepo.deletePermanently(currentUserId, fsIds)
            }
            if (creds != null) {
                refreshBucketFromB2(creds, showFeedback = false)
            }
            showMessage("Permanently deleted ${idsToPurge.size} item(s) & all B2 versions")
        }
    }

    fun emptyTrash() {
        val trashed = _uiState.value.trashedItems
        if (trashed.isEmpty()) return
        val creds = _uiState.value.b2Credentials
        viewModelScope.launch {
            if (creds != null) {
                val keys = trashed.flatMap { listOfNotNull(it.b2ObjectKey, it.b2ThumbnailKey) }.distinct()
                for (key in keys) {
                    val res = s3Client.deleteObjectAllVersions(creds, key)
                    if (res.isFailure) {
                        showMessage(res.exceptionOrNull()?.message ?: "Failed to purge B2 object versions")
                        return@launch
                    }
                }
            }
            val fsIds = trashed.map { it.id }.filter { id -> latestFirestoreItems.any { it.id == id } }
            if (fsIds.isNotEmpty()) {
                firestoreRepo.deletePermanently(currentUserId, fsIds)
            }
            if (creds != null) {
                refreshBucketFromB2(creds, showFeedback = false)
            }
            showMessage("Emptied ${trashed.size} item(s) permanently from Backblaze B2")
        }
    }

    fun createOrUpdateShareLink(itemId: String, expiryOption: ShareExpiryOption) {
        val creds = _uiState.value.b2Credentials
        val existing = _uiState.value.items.find { it.id == itemId } ?: return
        val key = existing.b2ObjectKey
        if (creds == null || key.isNullOrBlank()) {
            showMessage("Configure your Backblaze B2 Cloud account in Settings to create share links.")
            return
        }
        val expirySeconds = when (expiryOption) {
            ShareExpiryOption.HOURS_24 -> 86_400L
            ShareExpiryOption.DAYS_7, ShareExpiryOption.DAYS_30, ShareExpiryOption.NEVER -> 604_800L // S3 SigV4 max 7 days
        }
        val token = existing.shareLink?.token?.takeIf { it.length >= 16 } ?: generateSecureShareToken()
        val signedUrl = s3Client.presignGetUrl(
            credentials = creds,
            objectKey = key,
            expiresSeconds = expirySeconds,
            mimeType = existing.mimeType
        )
        viewModelScope.launch {
            val docId = ensureFirestoreDocForItem(existing)
            firestoreRepo.updateShareLink(currentUserId, docId, token, signedUrl, expiryOption)
                .onSuccess {
                    val label = if (expiryOption == ShareExpiryOption.HOURS_24) "24 hours" else "7 days (SigV4 max)"
                    showMessage("Presigned B2 share link ready ($label)")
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
        viewModelScope.launch {
            firestoreRepo.revokeShareLink(currentUserId, itemId)
                .onSuccess { showMessage("Share link revoked") }
                .onFailure { showMessage(it.message ?: "Failed to revoke share link") }
        }
    }

    // --- Direct Backblaze B2 Streaming Uploads (Zero Internal Storage Copy + HEAD Verify) ---

    fun setUploadSheetVisible(visible: Boolean) {
        _uiState.update { it.copy(isUploadSheetVisible = visible) }
    }

    fun enqueuePickedFile(fileName: String, mimeType: String, sizeBytes: Long, localUri: String?) {
        val creds = _uiState.value.b2Credentials
        if (creds == null) {
            showMessage("Configure your Backblaze B2 Cloud account in Settings before uploading.")
            return
        }
        val safeSize = sizeBytes.coerceAtLeast(0L)
        val summary = _uiState.value.storageSummary
        if (summary.usedBytes + safeSize > summary.limitBytes) {
            showMessage("Upload blocked: 1000 GB vault quota exceeded")
            return
        }

        val type = inferVaultFileType(fileName, mimeType)
        val isMultipart = safeSize > DirectB2S3Client.MULTIPART_THRESHOLD_BYTES
        val parts = if (isMultipart) {
            ((safeSize + DirectB2S3Client.MULTIPART_PART_SIZE_BYTES - 1L) / DirectB2S3Client.MULTIPART_PART_SIZE_BYTES)
                .toInt()
                .coerceAtLeast(2)
        } else 1

        val currentPrefix = _uiState.value.folderPrefixFor(_uiState.value.currentFolderId)
        val cleanName = fileName.replace("/", "_").ifBlank { "upload_${System.currentTimeMillis()}" }
        val objectKey = if (currentPrefix.isEmpty()) cleanName else "$currentPrefix/$cleanName"

        val txId = "tx_${System.currentTimeMillis()}_${localTxCounter++}"
        transferObjectKeys[txId] = objectKey
        val tx = UploadTransfer(
            id = txId,
            fileName = cleanName,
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
        val tx = _uiState.value.transfers.find { it.id == transferId }
        val objectKey = transferObjectKeys.remove(transferId)
        val creds = _uiState.value.b2Credentials
        if (creds != null && tx?.localUri != null && objectKey != null) {
            viewModelScope.launch {
                s3Client.abortResumableUpload(creds, tx.localUri, objectKey, tx.totalBytes)
            }
        }
        _uiState.update { state ->
            state.copy(transfers = state.transfers.filterNot { it.id == transferId })
        }
    }

    private fun launchTransferJob(transferId: String) {
        transferJobs[transferId]?.cancel()
        transferJobs[transferId] = viewModelScope.launch {
            val tx = _uiState.value.transfers.find { it.id == transferId } ?: return@launch
            val creds = _uiState.value.b2Credentials
                ?: run {
                    markTransferFailed(transferId, "Backblaze B2 Cloud account is not configured.")
                    return@launch
                }
            val parsedUri = tx.localUri?.let { runCatching { Uri.parse(it) }.getOrNull() }
                ?: run {
                    markTransferFailed(transferId, "Selected file URI is no longer readable.")
                    return@launch
                }
            val objectKey = transferObjectKeys[transferId] ?: tx.fileName

            try {
                // Streams directly from ContentResolver to Backblaze B2 (zero internal copy)
                // and runs mandatory HEAD verification (HTTP 200 + exact Content-Length)
                val result = s3Client.uploadUriDirect(
                    credentials = creds,
                    uri = parsedUri,
                    objectKey = objectKey,
                    mimeType = tx.mimeType,
                    declaredSizeBytes = tx.totalBytes,
                    onProgress = { tick ->
                        _uiState.update { state ->
                            state.copy(
                                transfers = state.transfers.map {
                                    if (it.id == transferId) {
                                        it.copy(
                                            totalBytes = tick.totalBytes,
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

                // Record verified metadata in Firestore
                firestoreRepo.createFileRecord(
                    userId = currentUserId,
                    fileId = deterministicObjectId(result.objectKey),
                    name = tx.fileName,
                    fileType = tx.fileType,
                    parentFolderId = tx.parentFolderId,
                    sizeBytes = result.verifiedSizeBytes,
                    mimeType = tx.mimeType,
                    b2ObjectKey = result.objectKey,
                    b2ThumbnailKey = result.thumbnailKey,
                    durationLabel = result.durationLabel,
                    pageCount = result.pageCount
                )

                // Refresh live B2 bucket listing
                refreshBucketFromB2(creds, showFeedback = false)
                transferObjectKeys.remove(transferId)

                // Mark "Uploaded" ONLY after B2 HEAD confirms HTTP 200 + exact Content-Length
                _uiState.update { state ->
                    state.copy(
                        transfers = state.transfers.map {
                            if (it.id == transferId) {
                                it.copy(
                                    totalBytes = result.verifiedSizeBytes,
                                    uploadedBytes = result.verifiedSizeBytes,
                                    currentPart = it.totalParts,
                                    speedBytesPerSec = 0L,
                                    status = UploadStatus.COMPLETED
                                )
                            } else it
                        },
                        snackbarMessage = "Uploaded \"${tx.fileName}\" to Backblaze B2 (HEAD verified)"
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Direct B2 upload $transferId failed", e)
                markTransferFailed(transferId, e.message ?: "Upload to Backblaze B2 failed")
            } finally {
                transferJobs.remove(transferId)
            }
        }
    }

    private fun markTransferFailed(transferId: String, message: String) {
        _uiState.update { state ->
            state.copy(
                transfers = state.transfers.map {
                    if (it.id == transferId) {
                        it.copy(
                            status = UploadStatus.FAILED,
                            speedBytesPerSec = 0L,
                            errorMessage = message
                        )
                    } else it
                }
            )
        }
    }

    fun downloadFile(item: VaultItem) {
        val creds = _uiState.value.b2Credentials
        val key = item.b2ObjectKey
        if (creds == null || key.isNullOrBlank()) {
            showMessage("Configure your Backblaze B2 Cloud account in Settings to download files.")
            return
        }
        viewModelScope.launch {
            showMessage("Downloading \"${item.name}\" from Backblaze B2…")
            s3Client.downloadToDevice(
                credentials = creds,
                objectKey = key,
                fileName = item.name,
                mimeType = item.mimeType
            ).onSuccess { savedName ->
                showMessage("Saved \"$savedName\" to Downloads/SkyVault")
            }.onFailure { err ->
                showMessage(err.message ?: "Download failed")
            }
        }
    }

    // --- Preferences & Helpers ---

    fun setThemeMode(mode: ThemeMode) {
        _uiState.update { it.copy(themeMode = mode) }
    }

    fun setReduceMotionOverride(enabled: Boolean) {
        _uiState.update { it.copy(reduceMotionOverride = enabled) }
    }

    fun setDataSaverThumbnails(enabled: Boolean) {
        _uiState.update { it.copy(dataSaverThumbnails = enabled) }
        reconcileAndPublishItems()
    }

    fun showMessage(message: String) {
        _uiState.update { it.copy(snackbarMessage = message) }
    }

    fun clearMessage() {
        _uiState.update { it.copy(snackbarMessage = null) }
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

    private fun deterministicFolderId(folderPath: String): String =
        "b2dir_" + B2SigV4Signer.sha256Hex(folderPath.toByteArray(Charsets.UTF_8)).take(24)

    private fun deterministicObjectId(objectKey: String): String =
        "b2obj_" + B2SigV4Signer.sha256Hex(objectKey.toByteArray(Charsets.UTF_8)).take(24)

    private fun inferMimeTypeFromName(fileName: String): String {
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.US)
        return when (ext) {
            "mp4", "m4v" -> "video/mp4"
            "mkv" -> "video/x-matroska"
            "mov" -> "video/quicktime"
            "webm" -> "video/webm"
            "mp3" -> "audio/mpeg"
            "wav" -> "audio/wav"
            "m4a" -> "audio/mp4"
            "flac" -> "audio/flac"
            "ogg" -> "audio/ogg"
            "pdf" -> "application/pdf"
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            "heic" -> "image/heic"
            "zip" -> "application/zip"
            "txt", "md", "log" -> "text/plain"
            "json" -> "application/json"
            else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
        }
    }

    private fun inferVaultFileType(fileName: String, mimeType: String): VaultFileType {
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.US)
        return when {
            mimeType.startsWith("image/") || ext in setOf("jpg", "jpeg", "png", "webp", "gif", "heic", "bmp") -> VaultFileType.PHOTO
            mimeType.startsWith("video/") || ext in setOf("mp4", "mkv", "mov", "webm", "avi", "m4v", "3gp") -> VaultFileType.VIDEO
            mimeType.startsWith("audio/") || ext in setOf("mp3", "wav", "m4a", "flac", "ogg", "aac", "opus") -> VaultFileType.AUDIO
            mimeType == "application/zip" || ext in setOf("zip", "rar", "7z", "tar", "gz") -> VaultFileType.ARCHIVE
            else -> VaultFileType.DOCUMENT
        }
    }

    private fun formatRelativeDate(epochMs: Long): String {
        val diff = (System.currentTimeMillis() - epochMs).coerceAtLeast(0L)
        return when {
            diff < 60_000L -> "Just now"
            diff < 3_600_000L -> "${(diff / 60_000L).coerceAtLeast(1)} mins ago"
            diff < 86_400_000L -> "${(diff / 3_600_000L).coerceAtLeast(1)} hrs ago"
            else -> SimpleDateFormat("MMM d, yyyy", Locale.US).format(Date(epochMs))
        }
    }

    override fun onCleared() {
        super.onCleared()
        migrationJob?.cancel()
        transferJobs.values.forEach { it.cancel() }
        transferJobs.clear()
    }

    private companion object {
        const val TAG = "SkyVaultVM"
        val secureRandom = SecureRandom()
    }
}
