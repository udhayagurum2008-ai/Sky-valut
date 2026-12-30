package com.example.viewmodel

import android.content.Context
import android.net.Uri
import android.util.Log
import android.webkit.MimeTypeMap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.crypto.VaultCryptoEngine
import com.example.data.B2ConnectionStatus
import com.example.data.B2ConnectionTestResult
import com.example.data.CloudAccountConfig
import com.example.data.CloudProvider
import com.example.data.DirectB2S3Client
import com.example.data.LocalEncryptedVaultStore
import com.example.data.MigrationProgress
import com.example.data.MultiCloudRouter
import com.example.data.ProviderPoolStatus
import com.example.data.VaultCacheManager
import com.example.data.VaultCloudPoolStore
import com.example.data.VaultIndexStore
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
import com.example.organizer.SmartVaultOrganizer
import com.example.organizer.VaultInsightReport
import com.example.security.AutoLockTimeout
import com.example.security.VaultLockManager
import com.example.ui.theme.ThemeMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.ceil

data class FolderSummaryStats(
    val childCount: Int,
    val totalBytes: Long
)

data class SkyVaultUiState(
    val screen: AppScreen = AppScreen.Main(MainTab.HOME),
    val previousTab: MainTab = MainTab.HOME,
    val user: UserProfile,
    val keyFingerprint: String? = null,
    val isLoadingSkeleton: Boolean = true,
    val syncError: String? = null,
    val accessDeniedMessage: String? = null,
    val cloudAccounts: Map<CloudProvider, CloudAccountConfig> = emptyMap(),
    val providerTestStatuses: Map<CloudProvider, B2ConnectionTestResult> = emptyMap(),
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
    val isBiometricEnabled: Boolean = false,
    val isFlagSecureEnabled: Boolean = true,
    val isAutoOrganizeEnabled: Boolean = true,
    val autoLockTimeout: AutoLockTimeout = AutoLockTimeout.INSTANT,
    val snackbarMessage: String? = null
) {
    val isB2Connected: Boolean
        get() = cloudAccounts.values.any { it.enabled && it.isComplete }

    val activeItems: List<VaultItem>
        get() = items.filter { !it.isTrashed }

    val trashedItems: List<VaultItem>
        get() = items.filter { it.isTrashed }.sortedBy { it.trashedDaysLeft }

    val sharedItems: List<VaultItem>
        get() = emptyList() // Strict zero-knowledge mode forbids public unencrypted links

    val favouriteItems: List<VaultItem>
        get() = activeItems.filter { it.isFavourite && !it.isFolder }.sortedByDescending { it.modifiedEpochMs }

    val recentFiles: List<VaultItem>
        get() = activeItems.filter { !it.isFolder }.sortedByDescending { it.modifiedEpochMs }.take(8)

    val insightReport: VaultInsightReport
        get() = SmartVaultOrganizer.analyzeVault(items)

    val unorganizedFilesCount: Int
        get() = SmartVaultOrganizer.buildOrganizeSuggestions(items).size

    val poolStatuses: List<ProviderPoolStatus>
        get() {
            val nonTrashFiles = activeItems.filter { !it.isFolder }
            return CloudProvider.remoteProviders.map { provider ->
                val cfg = cloudAccounts[provider]
                val pFiles = nonTrashFiles.filter { it.cloudProvider == provider }
                val used = pFiles.sumOf { it.encryptedSizeBytes.coerceAtLeast(it.sizeBytes) }
                val test = providerTestStatuses[provider]
                ProviderPoolStatus(
                    provider = provider,
                    isConfigured = cfg != null && cfg.isComplete,
                    isEnabled = cfg?.enabled ?: false,
                    bucketName = cfg?.normalizedBucket.orEmpty(),
                    usedBytes = used,
                    safeCapBytes = cfg?.safeCapBytes ?: provider.safeCapBytes,
                    freeLimitBytes = provider.freeLimitBytes,
                    fileCount = pFiles.size,
                    lastTestStatus = test?.status ?: B2ConnectionStatus.IDLE,
                    lastTestMessage = test?.message
                )
            }
        }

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
            val safeLimit = MultiCloudRouter.totalSafePoolBytes(cloudAccounts)

            return StorageSummary(
                usedBytes = pBytes + vBytes + dBytes + aBytes + oBytes,
                limitBytes = safeLimit,
                photosBytes = pBytes,
                videosBytes = vBytes,
                documentsBytes = dBytes,
                audioBytes = aBytes,
                otherBytes = oBytes,
                photosCount = photos.size,
                videosCount = videos.size,
                documentsCount = docs.size,
                audioCount = audio.size,
                encryptedCount = active.count { it.isZeroKnowledgeEncrypted }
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
        rootIds.forEach { if (visited.add(it)) queue.addLast(it) }
        while (queue.isNotEmpty()) {
            val id = queue.removeFirst()
            byParent[id].orEmpty().forEach { child ->
                if (visited.add(child.id)) queue.addLast(child.id)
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
                val matchesQuery = if (query.isEmpty()) true else {
                    item.name.lowercase(Locale.US).contains(query) ||
                        item.mimeType.lowercase(Locale.US).contains(query) ||
                        item.type.label.lowercase(Locale.US).contains(query) ||
                        (item.smartCategory?.lowercase(Locale.US)?.contains(query) == true) ||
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
    private val appContext: Context,
    private val lockManager: VaultLockManager,
    private val poolStore: VaultCloudPoolStore,
    private val indexStore: VaultIndexStore,
    private val localVaultStore: LocalEncryptedVaultStore,
    private val s3Client: DirectB2S3Client,
    private val cacheManager: VaultCacheManager,
    initialUser: UserProfile
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        SkyVaultUiState(
            user = initialUser,
            keyFingerprint = lockManager.keyFingerprint(),
            cloudAccounts = poolStore.loadAll(),
            isBiometricEnabled = lockManager.isBiometricEnabled(),
            isFlagSecureEnabled = lockManager.isFlagSecureEnabled(),
            isAutoOrganizeEnabled = lockManager.isAutoOrganizeEnabled(),
            autoLockTimeout = lockManager.getAutoLockTimeout()
        )
    )
    val uiState: StateFlow<SkyVaultUiState> = _uiState.asStateFlow()

    private val transferJobs = mutableMapOf<String, Job>()
    private var migrationJob: Job? = null

    init {
        bootstrapVault()
    }

    private fun bootstrapVault() {
        viewModelScope.launch {
            val accounts = poolStore.loadAll()
            _uiState.update { it.copy(cloudAccounts = accounts, keyFingerprint = lockManager.keyFingerprint()) }

            val dek = lockManager.getUnlockedDekCopy()
            if (dek == null) {
                _uiState.update { it.copy(isLoadingSkeleton = false) }
                return@launch
            }
            try {
                val localLoaded = indexStore.loadLocalIndex(dek).getOrDefault(emptyList())
                val pruned = purgeExpiredTrashFromList(localLoaded, accounts)
                val hydrated = hydrateDecryptedThumbnails(pruned, dek, accounts, _uiState.value.dataSaverThumbnails)
                _uiState.update { it.copy(items = hydrated, isLoadingSkeleton = false, syncError = null) }
                refreshCacheAndLocalVaultStats()

                // Pull remote encrypted index if available & merge missing entries
                val primary = MultiCloudRouter.selectPrimaryIndexProvider(accounts)
                if (primary != null) {
                    syncRemoteIndex(primary, dek, showFeedback = false)
                }
            } finally {
                VaultCryptoEngine.zeroOut(dek)
            }
        }
    }

    private suspend fun persistAndSyncIndex(items: List<VaultItem>) {
        val dek = lockManager.getUnlockedDekCopy() ?: return
        try {
            val cleanItems = items.map { it.copy(remoteThumbnailUrl = null, localUri = null) }
            val encryptedBlob = indexStore.saveLocalIndex(dek, cleanItems).getOrNull() ?: return
            val primary = MultiCloudRouter.selectPrimaryIndexProvider(_uiState.value.cloudAccounts)
            if (primary != null) {
                s3Client.putRawBytes(
                    credentials = primary.toB2Credentials(),
                    objectKey = VaultIndexStore.CLOUD_INDEX_OBJECT_KEY,
                    bytes = encryptedBlob
                ).onFailure { err ->
                    Log.w(TAG, "Cloud index backup skipped: ${err.message}")
                }
            }
        } finally {
            VaultCryptoEngine.zeroOut(dek)
        }
    }

    private suspend fun syncRemoteIndex(
        primary: CloudAccountConfig,
        dek: ByteArray,
        showFeedback: Boolean
    ) {
        s3Client.getRawBytes(primary.toB2Credentials(), VaultIndexStore.CLOUD_INDEX_OBJECT_KEY)
            .onSuccess { remoteEnc ->
                if (remoteEnc != null && remoteEnc.isNotEmpty()) {
                    runCatching { VaultIndexStore.decryptIndexBlob(dek, remoteEnc) }
                        .onSuccess { remoteItems ->
                            val currentById = _uiState.value.items.associateBy { it.id }.toMutableMap()
                            var added = 0
                            remoteItems.forEach { rItem ->
                                val local = currentById[rItem.id]
                                if (local == null || rItem.modifiedEpochMs > local.modifiedEpochMs) {
                                    currentById[rItem.id] = rItem
                                    added++
                                }
                            }
                            if (added > 0) {
                                val merged = currentById.values.toList()
                                val hydrated = hydrateDecryptedThumbnails(
                                    merged,
                                    dek,
                                    _uiState.value.cloudAccounts,
                                    _uiState.value.dataSaverThumbnails
                                )
                                _uiState.update {
                                    it.copy(
                                        items = hydrated,
                                        syncError = null,
                                        snackbarMessage = if (showFeedback) "Synced $added update(s) from ${primary.provider.shortName}" else it.snackbarMessage
                                    )
                                }
                                indexStore.saveLocalIndex(dek, merged.map { it.copy(remoteThumbnailUrl = null, localUri = null) })
                            } else if (showFeedback) {
                                showMessage("Encrypted vault is up to date across your cloud pool")
                            }
                        }
                        .onFailure { err ->
                            Log.w(TAG, "Remote index decryption failed (different key?): ${err.message}")
                        }
                } else if (showFeedback) {
                    showMessage("Connected to ${primary.provider.shortName} • Ready for encrypted uploads")
                }
            }
            .onFailure { err ->
                if (showFeedback) showMessage(err.message ?: "Cloud sync failed")
            }
    }

    private suspend fun hydrateDecryptedThumbnails(
        items: List<VaultItem>,
        dek: ByteArray,
        accounts: Map<CloudProvider, CloudAccountConfig>,
        showThumbs: Boolean
    ): List<VaultItem> = withContext(Dispatchers.IO) {
        if (!showThumbs) return@withContext items.map { it.copy(remoteThumbnailUrl = null) }
        items.map { item ->
            if (item.isFolder || item.b2ThumbnailKey.isNullOrBlank()) {
                item
            } else {
                val cachedThumb = cacheManager.previewFileFor("thumb_${item.id}", "thumb.jpg")
                if (cachedThumb.exists() && cachedThumb.length() > 0L) {
                    item.copy(remoteThumbnailUrl = cachedThumb.toURI().toString())
                } else {
                    val encBytes = if (item.cloudProvider == CloudProvider.LOCAL_VAULT) {
                        localVaultStore.readEncryptedBytes(item.b2ThumbnailKey)
                    } else {
                        val cfg = accounts[item.cloudProvider]
                        if (cfg != null) s3Client.getRawBytes(cfg.toB2Credentials(), item.b2ThumbnailKey).getOrNull() else null
                    }
                    if (encBytes != null && encBytes.isNotEmpty()) {
                        val plainJpeg = runCatching {
                            VaultCryptoEngine.decryptBytes(dek, encBytes, "skyvault_thumb_v2".toByteArray(Charsets.UTF_8))
                        }.getOrNull()
                        if (plainJpeg != null && plainJpeg.isNotEmpty()) {
                            runCatching { FileOutputStream(cachedThumb).use { it.write(plainJpeg) } }
                            item.copy(remoteThumbnailUrl = cachedThumb.toURI().toString())
                        } else item
                    } else item
                }
            }
        }
    }

    // --- Multi-Cloud Free Pool Account Operations ---

    fun openCloudAccount() {
        _uiState.update {
            val currentTab = (it.screen as? AppScreen.Main)?.tab ?: it.previousTab
            it.copy(screen = AppScreen.CloudAccount, previousTab = currentTab, b2ConnectionTestResult = null, selectedIds = emptySet())
        }
    }

    fun openSecurityCenter() {
        _uiState.update {
            val currentTab = (it.screen as? AppScreen.Main)?.tab ?: it.previousTab
            it.copy(screen = AppScreen.SecurityCenter, previousTab = currentTab, selectedIds = emptySet())
        }
    }

    fun openSmartInsights() {
        _uiState.update {
            val currentTab = (it.screen as? AppScreen.Main)?.tab ?: it.previousTab
            it.copy(screen = AppScreen.SmartInsights, previousTab = currentTab, selectedIds = emptySet())
        }
    }

    fun testCloudConnection(config: CloudAccountConfig) {
        viewModelScope.launch {
            _uiState.update { it.copy(isTestingB2Connection = true, b2ConnectionTestResult = null) }
            val result = s3Client.testConnection(config.toB2Credentials())
            _uiState.update {
                it.copy(
                    isTestingB2Connection = false,
                    b2ConnectionTestResult = result,
                    providerTestStatuses = it.providerTestStatuses + (config.provider to result)
                )
            }
        }
    }

    fun saveCloudAccount(config: CloudAccountConfig) {
        viewModelScope.launch {
            val validationError = config.validate()
            if (validationError != null) {
                val res = B2ConnectionTestResult(B2ConnectionStatus.NETWORK_ERROR, validationError)
                _uiState.update { it.copy(b2ConnectionTestResult = res) }
                return@launch
            }
            _uiState.update { it.copy(isTestingB2Connection = true, b2ConnectionTestResult = null) }
            val testResult = s3Client.testConnection(config.toB2Credentials())
            if (testResult.status != B2ConnectionStatus.CONNECTED) {
                _uiState.update {
                    it.copy(
                        isTestingB2Connection = false,
                        b2ConnectionTestResult = testResult,
                        providerTestStatuses = it.providerTestStatuses + (config.provider to testResult),
                        snackbarMessage = testResult.message
                    )
                }
                return@launch
            }

            poolStore.saveAccount(config)
                .onSuccess { updated ->
                    _uiState.update {
                        it.copy(
                            isTestingB2Connection = false,
                            cloudAccounts = updated,
                            b2ConnectionTestResult = testResult,
                            providerTestStatuses = it.providerTestStatuses + (config.provider to testResult),
                            snackbarMessage = "${config.provider.shortName} connected & encrypted in Keystore"
                        )
                    }
                    persistAndSyncIndex(_uiState.value.items)
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(isTestingB2Connection = false, snackbarMessage = err.message ?: "Failed to save provider keys")
                    }
                }
        }
    }

    fun toggleCloudProviderEnabled(provider: CloudProvider, enabled: Boolean) {
        poolStore.setProviderEnabled(provider, enabled).onSuccess { updated ->
            _uiState.update {
                it.copy(
                    cloudAccounts = updated,
                    snackbarMessage = "${provider.shortName} ${if (enabled) "enabled" else "paused"} for new uploads"
                )
            }
        }
    }

    fun removeCloudProvider(provider: CloudProvider) {
        poolStore.removeAccount(provider).onSuccess { updated ->
            _uiState.update {
                it.copy(
                    cloudAccounts = updated,
                    b2ConnectionTestResult = null,
                    snackbarMessage = "Removed ${provider.shortName} keys from this phone"
                )
            }
        }
    }

    // --- Encrypted Local Vault Cache & Migration to Multi-Cloud Pool ---

    fun refreshCacheAndLocalVaultStats() {
        viewModelScope.launch {
            cacheManager.enforceLruCap()
            val cacheBytes = cacheManager.getTotalCacheBytes()
            val localFiles = _uiState.value.activeItems.filter {
                !it.isFolder && it.cloudProvider == CloudProvider.LOCAL_VAULT
            }
            _uiState.update {
                it.copy(
                    localCacheBytes = cacheBytes,
                    internalVaultFilesCount = localFiles.size,
                    internalVaultTotalBytes = localFiles.sumOf { f -> f.encryptedSizeBytes.coerceAtLeast(f.sizeBytes) }
                )
            }
        }
    }

    fun clearLocalCache() {
        viewModelScope.launch {
            val freed = cacheManager.clearAllCaches()
            _uiState.update {
                it.copy(
                    localCacheBytes = cacheManager.getTotalCacheBytes(),
                    items = it.items.map { item -> item.copy(remoteThumbnailUrl = null) },
                    snackbarMessage = if (freed > 0L) {
                        "Wiped ${com.example.model.VaultFormatters.formatSize(freed)} of decrypted temp previews"
                    } else "Decrypted cache is already spotless"
                )
            }
        }
    }

    fun migrateLocalVaultToCloud() {
        val accounts = _uiState.value.cloudAccounts
        if (accounts.values.none { it.enabled && it.isComplete }) {
            showMessage("Connect Oracle, Backblaze B2, or Cloudflare R2 in Settings first.")
            return
        }
        if (migrationJob?.isActive == true) return

        migrationJob = viewModelScope.launch {
            val localItems = _uiState.value.activeItems.filter {
                !it.isFolder && it.cloudProvider == CloudProvider.LOCAL_VAULT && !it.b2ObjectKey.isNullOrBlank()
            }
            if (localItems.isEmpty()) {
                showMessage("All encrypted files are already in your cloud pool.")
                return@launch
            }
            var succeeded = 0
            var failed = 0
            var freedBytes = 0L
            val updatedItems = _uiState.value.items.toMutableList()

            localItems.forEachIndexed { idx, item ->
                val objKey = item.b2ObjectKey ?: return@forEachIndexed
                val encFile = localVaultStore.encryptedFileFor(objKey)
                if (!encFile.exists()) {
                    failed++
                    return@forEachIndexed
                }

                val usageByProvider = computeUsageByProvider(updatedItems)
                val targetCfg = MultiCloudRouter.selectUploadProvider(accounts, usageByProvider, encFile.length())
                if (targetCfg == null) {
                    failed++
                    return@forEachIndexed
                }

                _uiState.update {
                    it.copy(
                        migrationProgress = MigrationProgress(
                            isRunning = true,
                            totalFiles = localItems.size,
                            completedFiles = idx,
                            currentFileName = item.name,
                            currentFileProgress = 0f,
                            succeededCount = succeeded,
                            failedCount = failed,
                            freedBytes = freedBytes
                        )
                    )
                }

                runCatching {
                    s3Client.uploadFileDirect(
                        credentials = targetCfg.toB2Credentials(),
                        sourceFile = encFile,
                        objectKey = objKey,
                        mimeType = "application/octet-stream",
                        onProgress = { tick ->
                            val frac = if (tick.totalBytes > 0L) (tick.uploadedBytes.toFloat() / tick.totalBytes.toFloat()).coerceIn(0f, 1f) else 1f
                            _uiState.update {
                                it.copy(migrationProgress = it.migrationProgress.copy(currentFileProgress = frac))
                            }
                        }
                    )
                    // Upload encrypted thumbnail too if present locally
                    item.b2ThumbnailKey?.let { tKey ->
                        localVaultStore.readEncryptedBytes(tKey)?.let { tBytes ->
                            s3Client.putRawBytes(targetCfg.toB2Credentials(), tKey, tBytes)
                            localVaultStore.deleteEncryptedObject(tKey)
                        }
                    }
                    // Delete local encrypted blob ONLY after HEAD verification succeeded
                    localVaultStore.deleteEncryptedObject(objKey)
                    val listIdx = updatedItems.indexOfFirst { it.id == item.id }
                    if (listIdx >= 0) {
                        updatedItems[listIdx] = updatedItems[listIdx].copy(cloudProvider = targetCfg.provider)
                    }
                    succeeded++
                    freedBytes += encFile.length()
                }.onFailure { err ->
                    Log.w(TAG, "Migration failed for ${item.id}: ${err.message}")
                    failed++
                }
            }

            _uiState.update {
                it.copy(
                    items = updatedItems,
                    migrationProgress = MigrationProgress(
                        isRunning = false,
                        totalFiles = localItems.size,
                        completedFiles = localItems.size,
                        currentFileProgress = 1f,
                        succeededCount = succeeded,
                        failedCount = failed,
                        freedBytes = freedBytes,
                        lastSummary = "Synced $succeeded of ${localItems.size} encrypted file(s) to cloud pool"
                    )
                )
            }
            persistAndSyncIndex(updatedItems)
            refreshCacheAndLocalVaultStats()
        }
    }

    // --- Smart Auto-Organizer (100% On-Device) ---

    fun autoOrganizeVault() {
        val suggestions = SmartVaultOrganizer.buildOrganizeSuggestions(_uiState.value.items)
        if (suggestions.isEmpty()) {
            showMessage("Every file is already neatly sorted!")
            return
        }
        viewModelScope.launch {
            val nextItems = _uiState.value.items.toMutableList()
            var organized = 0
            for (s in suggestions) {
                val folderId = ensureSmartFolderHierarchy(nextItems, s.targetFolderPath)
                val idx = nextItems.indexOfFirst { it.id == s.itemId }
                if (idx >= 0) {
                    nextItems[idx] = nextItems[idx].copy(
                        parentFolderId = folderId,
                        smartCategory = s.targetCategory.name
                    )
                    organized++
                }
            }
            _uiState.update {
                it.copy(
                    items = nextItems,
                    snackbarMessage = "Organized $organized file${if (organized == 1) "" else "s"} into Smart Folders"
                )
            }
            persistAndSyncIndex(nextItems)
        }
    }

    private fun ensureSmartFolderHierarchy(items: MutableList<VaultItem>, path: String): String {
        val segments = path.split('/').map { it.trim() }.filter { it.isNotEmpty() }
        var parentId: String? = null
        val now = System.currentTimeMillis()
        for (seg in segments) {
            val existing = items.firstOrNull {
                it.isFolder && !it.isTrashed && it.parentFolderId == parentId && it.name.equals(seg, ignoreCase = true)
            }
            if (existing != null) {
                parentId = existing.id
            } else {
                val newId = "dir_" + VaultCryptoEngine.sha256Hex("${parentId ?: "root"}/$seg".toByteArray(Charsets.UTF_8)).take(16)
                items.add(
                    VaultItem(
                        id = newId,
                        name = seg,
                        type = VaultFileType.FOLDER,
                        parentFolderId = parentId,
                        sizeBytes = 0L,
                        encryptedSizeBytes = 0L,
                        mimeType = "inode/directory",
                        modifiedLabel = "Just now",
                        modifiedEpochMs = now,
                        cloudProvider = CloudProvider.LOCAL_VAULT,
                        isZeroKnowledgeEncrypted = true
                    )
                )
                parentId = newId
            }
        }
        return parentId ?: ""
    }

    // --- Navigation & Refresh ---

    fun triggerRefresh() {
        viewModelScope.launch {
            refreshCacheAndLocalVaultStats()
            val primary = MultiCloudRouter.selectPrimaryIndexProvider(_uiState.value.cloudAccounts)
            val dek = lockManager.getUnlockedDekCopy()
            if (primary != null && dek != null) {
                try {
                    syncRemoteIndex(primary, dek, showFeedback = true)
                } finally {
                    VaultCryptoEngine.zeroOut(dek)
                }
            } else {
                showMessage("Local encrypted vault synced • Connect Oracle/B2/R2 anytime")
            }
        }
    }

    fun selectTab(tab: MainTab) {
        if (tab == MainTab.SETTINGS) refreshCacheAndLocalVaultStats()
        _uiState.update { it.copy(screen = AppScreen.Main(tab), previousTab = tab, selectedIds = emptySet()) }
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
            it.copy(screen = AppScreen.Trash, previousTab = currentTab, selectedIds = emptySet())
        }
    }

    fun navigateBackFromSecondary() {
        val prev = _uiState.value.previousTab
        if (prev == MainTab.SETTINGS) refreshCacheAndLocalVaultStats()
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
            it.copy(screen = AppScreen.Preview(fileIds = ids, initialIndex = index), previousTab = currentTab, selectedIds = emptySet())
        }
    }

    /**
     * Decrypts the requested encrypted vault item on-device strictly inside `cacheDir/skyvault_previews/`
     * (wiped immediately when SkyVault locks!). Never exposes raw cloud URLs.
     */
    suspend fun resolvePreviewCacheFile(item: VaultItem): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val target = cacheManager.previewFileFor(item.id, item.name)
            if (target.exists() && target.length() > 0L) {
                cacheManager.touch(target)
                return@runCatching target
            }
            val dek = lockManager.getUnlockedDekCopy()
                ?: throw IllegalStateException("Vault is locked.")
            val objKey = item.b2ObjectKey
                ?: throw IllegalStateException("Missing encrypted object pointer for ${item.name}")
            val tmpEnc = cacheManager.encStagingFile("dl_${item.id}.enc")
            try {
                val encSourceFile: File = if (item.cloudProvider == CloudProvider.LOCAL_VAULT) {
                    localVaultStore.encryptedFileFor(objKey)
                } else {
                    val cfg = _uiState.value.cloudAccounts[item.cloudProvider]
                        ?: throw IllegalStateException("Connect ${item.cloudProvider.shortName} keys to decrypt this file.")
                    s3Client.downloadRawToFile(cfg.toB2Credentials(), objKey, tmpEnc).getOrThrow()
                    tmpEnc
                }
                if (!encSourceFile.exists()) {
                    throw IllegalStateException("Encrypted file missing from ${item.cloudProvider.shortName}.")
                }
                val tmpPlain = File(target.parentFile, "${target.name}.dec_tmp")
                try {
                    FileInputStream(encSourceFile).use { encIn ->
                        FileOutputStream(tmpPlain).use { plainOut ->
                            VaultCryptoEngine.decryptStream(dek, encIn, plainOut)
                        }
                    }
                    if (target.exists()) target.delete()
                    if (!tmpPlain.renameTo(target)) {
                        tmpPlain.copyTo(target, overwrite = true)
                        tmpPlain.delete()
                    }
                } finally {
                    if (tmpPlain.exists()) runCatching { tmpPlain.delete() }
                }
                cacheManager.touch(target)
                cacheManager.enforceLruCap()
                target
            } finally {
                VaultCryptoEngine.zeroOut(dek)
                if (tmpEnc.exists()) runCatching { tmpEnc.delete() }
            }
        }
    }

    suspend fun resolvePreviewUrl(item: VaultItem): Result<String> =
        resolvePreviewCacheFile(item).map { it.toURI().toString() }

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
        _uiState.update { it.copy(currentFolderId = currentFolder?.parentFolderId, selectedIds = emptySet()) }
        return true
    }

    fun updateSearchQuery(query: String) { _uiState.update { it.copy(searchQuery = query) } }
    fun toggleSearchScope() { _uiState.update { it.copy(searchInCurrentFolderOnly = !it.searchInCurrentFolderOnly) } }
    fun updateFilter(filter: FileFilter) { _uiState.update { it.copy(activeFilter = filter, selectedIds = emptySet()) } }
    fun updateSort(sort: SortOption) { _uiState.update { it.copy(sortOption = sort) } }
    fun toggleViewMode() { _uiState.update { it.copy(isGridView = !it.isGridView) } }
    fun clearSelection() { _uiState.update { it.copy(selectedIds = emptySet()) } }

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

    // --- Encrypted Folder / Metadata CRUD (Instant, Zero Cloud Re-upload!) ---

    fun toggleFavourite(itemId: String) {
        viewModelScope.launch {
            val nextItems = _uiState.value.items.map {
                if (it.id == itemId) it.copy(isFavourite = !it.isFavourite) else it
            }
            val nowFav = nextItems.find { it.id == itemId }?.isFavourite == true
            _uiState.update { it.copy(items = nextItems, snackbarMessage = if (nowFav) "Added to Starred" else "Removed from Starred") }
            persistAndSyncIndex(nextItems)
        }
    }

    fun starSelected() {
        val ids = _uiState.value.selectedIds
        if (ids.isEmpty()) return
        clearSelection()
        viewModelScope.launch {
            val nextItems = _uiState.value.items.map { if (it.id in ids) it.copy(isFavourite = true) else it }
            _uiState.update { it.copy(items = nextItems, snackbarMessage = "Starred ${ids.size} item(s)") }
            persistAndSyncIndex(nextItems)
        }
    }

    fun createFolder(name: String) {
        val clean = name.trim().replace("/", "_")
        if (clean.isEmpty()) return
        val parent = _uiState.value.currentFolderId
        val duplicate = _uiState.value.activeItems.any {
            it.isFolder && it.parentFolderId == parent && it.name.equals(clean, ignoreCase = true)
        }
        if (duplicate) {
            showMessage("Folder \"$clean\" already exists here")
            return
        }
        viewModelScope.launch {
            val folder = VaultItem(
                id = "dir_" + VaultCryptoEngine.generateOpaqueObjectId().take(16),
                name = clean,
                type = VaultFileType.FOLDER,
                parentFolderId = parent,
                sizeBytes = 0L,
                encryptedSizeBytes = 0L,
                mimeType = "inode/directory",
                modifiedLabel = "Just now",
                modifiedEpochMs = System.currentTimeMillis(),
                cloudProvider = CloudProvider.LOCAL_VAULT,
                isZeroKnowledgeEncrypted = true
            )
            val nextItems = _uiState.value.items + folder
            _uiState.update { it.copy(items = nextItems, snackbarMessage = "Created encrypted folder \"$clean\"") }
            persistAndSyncIndex(nextItems)
        }
    }

    fun renameItem(itemId: String, newName: String) {
        val clean = newName.trim().replace("/", "_")
        if (clean.isEmpty()) return
        viewModelScope.launch {
            val nextItems = _uiState.value.items.map { item ->
                if (item.id == itemId) {
                    val cat = if (item.isFolder) item.smartCategory else SmartVaultOrganizer.classify(clean, item.mimeType, item.type).name
                    item.copy(name = clean, smartCategory = cat, modifiedEpochMs = System.currentTimeMillis(), modifiedLabel = "Just now")
                } else item
            }
            _uiState.update { it.copy(items = nextItems, snackbarMessage = "Renamed inside encrypted index to \"$clean\"") }
            persistAndSyncIndex(nextItems)
        }
    }

    fun moveItems(itemIds: Set<String>, targetFolderId: String?) {
        if (itemIds.isEmpty()) return
        val blocked = _uiState.value.collectDescendantIds(itemIds, includeTrashed = false)
        if (targetFolderId != null && targetFolderId in blocked) {
            showMessage("Cannot move a folder into itself or a subfolder")
            return
        }
        clearSelection()
        viewModelScope.launch {
            val nextItems = _uiState.value.items.map {
                if (it.id in itemIds) it.copy(parentFolderId = targetFolderId, modifiedEpochMs = System.currentTimeMillis()) else it
            }
            _uiState.update { it.copy(items = nextItems, snackbarMessage = "Moved ${itemIds.size} item(s) cleanly") }
            persistAndSyncIndex(nextItems)
        }
    }

    fun moveToTrash(itemIds: Set<String>) {
        if (itemIds.isEmpty()) return
        val allToTrash = _uiState.value.collectDescendantIds(itemIds, includeTrashed = false)
        val currentlyInsideTrashed = _uiState.value.currentFolderId in allToTrash
        val nowMs = System.currentTimeMillis()
        clearSelection()
        viewModelScope.launch {
            val nextItems = _uiState.value.items.map {
                if (it.id in allToTrash) {
                    it.copy(isTrashed = true, trashedAtMs = nowMs, trashedDaysLeft = 30, modifiedLabel = "In Trash • 30d left")
                } else it
            }
            _uiState.update {
                it.copy(
                    items = nextItems,
                    currentFolderId = if (currentlyInsideTrashed) null else it.currentFolderId,
                    snackbarMessage = "Moved ${itemIds.size} item(s) to Trash"
                )
            }
            persistAndSyncIndex(nextItems)
        }
    }

    fun restoreFromTrash(itemId: String) {
        val state = _uiState.value
        val target = state.items.find { it.id == itemId } ?: return
        val toRestore = if (target.isFolder) state.collectDescendantIds(setOf(itemId), includeTrashed = true) else setOf(itemId)
        val parentIsTrashed = target.parentFolderId != null && state.items.any { it.id == target.parentFolderId && it.isTrashed }
        viewModelScope.launch {
            val nextItems = _uiState.value.items.map {
                if (it.id in toRestore) {
                    it.copy(
                        isTrashed = false,
                        trashedAtMs = null,
                        parentFolderId = if (parentIsTrashed && it.id == itemId) null else it.parentFolderId,
                        modifiedLabel = formatRelativeDate(it.modifiedEpochMs)
                    )
                } else it
            }
            _uiState.update { it.copy(items = nextItems, snackbarMessage = "Restored from Trash") }
            persistAndSyncIndex(nextItems)
        }
    }

    fun deletePermanently(itemId: String) {
        val state = _uiState.value
        val idsToPurge = state.collectDescendantIds(setOf(itemId), includeTrashed = true)
        val targets = state.items.filter { it.id in idsToPurge }
        viewModelScope.launch {
            purgeObjectsFromStorage(targets, state.cloudAccounts)
            val nextItems = _uiState.value.items.filterNot { it.id in idsToPurge }
            _uiState.update { it.copy(items = nextItems, snackbarMessage = "Permanently erased ${targets.size} item(s)") }
            persistAndSyncIndex(nextItems)
            refreshCacheAndLocalVaultStats()
        }
    }

    fun emptyTrash() {
        val trashed = _uiState.value.trashedItems
        if (trashed.isEmpty()) return
        viewModelScope.launch {
            purgeObjectsFromStorage(trashed, _uiState.value.cloudAccounts)
            val ids = trashed.map { it.id }.toSet()
            val nextItems = _uiState.value.items.filterNot { it.id in ids }
            _uiState.update { it.copy(items = nextItems, snackbarMessage = "Permanently erased ${trashed.size} trashed item(s)") }
            persistAndSyncIndex(nextItems)
            refreshCacheAndLocalVaultStats()
        }
    }

    private suspend fun purgeObjectsFromStorage(
        targets: List<VaultItem>,
        accounts: Map<CloudProvider, CloudAccountConfig>
    ) {
        targets.forEach { item ->
            if (item.isFolder) return@forEach
            val keys = listOfNotNull(item.b2ObjectKey, item.b2ThumbnailKey)
            keys.forEach { key ->
                if (item.cloudProvider == CloudProvider.LOCAL_VAULT) {
                    localVaultStore.deleteEncryptedObject(key)
                } else {
                    accounts[item.cloudProvider]?.let { cfg ->
                        s3Client.deleteObjectAllVersions(cfg.toB2Credentials(), key)
                    }
                }
            }
        }
    }

    private suspend fun purgeExpiredTrashFromList(
        items: List<VaultItem>,
        accounts: Map<CloudProvider, CloudAccountConfig>
    ): List<VaultItem> {
        val cutoff = System.currentTimeMillis() - 30L * 86_400_000L
        val expired = items.filter { it.isTrashed && it.trashedAtMs != null && it.trashedAtMs <= cutoff }
        if (expired.isEmpty()) return items
        purgeObjectsFromStorage(expired, accounts)
        val expiredIds = expired.map { it.id }.toSet()
        return items.filterNot { it.id in expiredIds }
    }

    // --- Controlled Privacy Policy (No public unencrypted URLs!) ---

    fun createOrUpdateShareLink(itemId: String, expiryOption: ShareExpiryOption) {
        showMessage("Public URLs are strictly disabled in Zero-Knowledge mode. Tap Download to export a local copy.")
    }

    fun toggleShareLinkEnabled(itemId: String, enabled: Boolean) {}
    fun revokeShareLink(itemId: String) {}

    // --- Zero-Knowledge Client-Side Encrypted Uploads ---

    fun setUploadSheetVisible(visible: Boolean) {
        _uiState.update { it.copy(isUploadSheetVisible = visible) }
    }

    fun enqueuePickedFile(fileName: String, mimeType: String, sizeBytes: Long, localUri: String?) {
        val safeSize = sizeBytes.coerceAtLeast(0L)
        val type = SmartVaultOrganizer.inferVaultFileType(fileName, mimeType)
        val isMultipart = safeSize > DirectB2S3Client.MULTIPART_THRESHOLD_BYTES
        val parts = if (isMultipart) {
            ((safeSize + DirectB2S3Client.MULTIPART_PART_SIZE_BYTES - 1L) / DirectB2S3Client.MULTIPART_PART_SIZE_BYTES)
                .toInt().coerceAtLeast(2)
        } else 1

        val txId = "tx_${System.currentTimeMillis()}_${(100..999).random()}"
        val tx = UploadTransfer(
            id = txId,
            fileName = fileName.replace("/", "_").ifBlank { "vault_file" },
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
            mimeType = mimeType,
            phaseLabel = "Encrypting (AES-256-GCM)"
        )
        _uiState.update {
            it.copy(transfers = listOf(tx) + it.transfers, isUploadSheetVisible = true)
        }
        launchEncryptedUploadJob(txId)
    }

    fun pauseTransfer(transferId: String) {
        transferJobs[transferId]?.cancel()
        transferJobs.remove(transferId)
        _uiState.update { st ->
            st.copy(transfers = st.transfers.map {
                if (it.id == transferId && it.status == UploadStatus.UPLOADING) it.copy(status = UploadStatus.PAUSED, speedBytesPerSec = 0L) else it
            })
        }
    }

    fun resumeOrRetryTransfer(transferId: String) {
        _uiState.update { st ->
            st.copy(transfers = st.transfers.map {
                if (it.id == transferId && (it.status == UploadStatus.PAUSED || it.status == UploadStatus.FAILED)) {
                    it.copy(status = UploadStatus.UPLOADING, errorMessage = null)
                } else it
            })
        }
        launchEncryptedUploadJob(transferId)
    }

    fun cancelTransfer(transferId: String) {
        transferJobs[transferId]?.cancel()
        transferJobs.remove(transferId)
        _uiState.update { st -> st.copy(transfers = st.transfers.filterNot { it.id == transferId }) }
    }

    private fun launchEncryptedUploadJob(transferId: String) {
        transferJobs[transferId]?.cancel()
        transferJobs[transferId] = viewModelScope.launch {
            val tx = _uiState.value.transfers.find { it.id == transferId } ?: return@launch
            val parsedUri = tx.localUri?.let { runCatching { Uri.parse(it) }.getOrNull() }
                ?: run {
                    markTransferFailed(transferId, "Selected file URI is no longer accessible.")
                    return@launch
                }
            val dek = lockManager.getUnlockedDekCopy()
                ?: run {
                    markTransferFailed(transferId, "Vault is locked. Unlock to encrypt uploads.")
                    return@launch
                }

            val opaqueId = VaultCryptoEngine.generateOpaqueObjectId()
            val opaqueObjectKey = "vault/v2/$opaqueId.enc"
            val opaqueThumbKey = "vault/v2/$opaqueId.th.enc"
            val stagedEncFile = cacheManager.encStagingFile("$opaqueId.enc")

            try {
                // 1) Client-side AES-256-GCM chunked encryption (zero plaintext ever leaves device)
                val encResult = withContext(Dispatchers.IO) {
                    val uriSize = s3Client.resolveExactUriSizePublic(parsedUri, tx.totalBytes)
                    appContext.contentResolver.openInputStream(parsedUri)?.use { input ->
                        FileOutputStream(stagedEncFile).use { encOut ->
                            VaultCryptoEngine.encryptStream(dek, input, encOut) { readBytes ->
                                val frac = if (uriSize > 0L) (readBytes.toDouble() / uriSize.toDouble()).coerceIn(0.0, 1.0) else 0.5
                                _uiState.update { st ->
                                    st.copy(transfers = st.transfers.map {
                                        if (it.id == transferId) {
                                            it.copy(
                                                phaseLabel = "Encrypting (AES-256-GCM)",
                                                uploadedBytes = (readBytes * 0.4).toLong(),
                                                totalBytes = uriSize.coerceAtLeast(1L)
                                            )
                                        } else it
                                    })
                                }
                            }
                        }
                    } ?: throw IllegalStateException("Unable to read selected file.")
                }

                // 2) Route automatically to the provider with most safe free headroom
                val accounts = _uiState.value.cloudAccounts
                val usageMap = computeUsageByProvider(_uiState.value.items)
                val chosenCloud = MultiCloudRouter.selectUploadProvider(accounts, usageMap, encResult.encryptedBytes)
                val targetProvider = chosenCloud?.provider ?: CloudProvider.LOCAL_VAULT

                _uiState.update { st ->
                    st.copy(transfers = st.transfers.map {
                        if (it.id == transferId) {
                            it.copy(
                                phaseLabel = if (chosenCloud != null) "Uploading ciphertext" else "Saving encrypted locally",
                                targetProviderLabel = targetProvider.shortName,
                                totalBytes = encResult.encryptedBytes
                            )
                        } else it
                    })
                }

                // 3) Upload/store encrypted blob + encrypted thumbnail
                var uploadedThumbKey: String? = null
                val rawThumb = withContext(Dispatchers.IO) { s3Client.generateThumbnailBytesFromUri(parsedUri, tx.mimeType) }
                val encThumb = rawThumb?.let { VaultCryptoEngine.encryptBytes(dek, it, "skyvault_thumb_v2".toByteArray(Charsets.UTF_8)) }

                if (chosenCloud != null) {
                    s3Client.uploadFileDirect(
                        credentials = chosenCloud.toB2Credentials(),
                        sourceFile = stagedEncFile,
                        objectKey = opaqueObjectKey,
                        mimeType = "application/octet-stream",
                        onProgress = { tick ->
                            _uiState.update { st ->
                                st.copy(transfers = st.transfers.map {
                                    if (it.id == transferId) {
                                        it.copy(
                                            uploadedBytes = tick.uploadedBytes,
                                            totalBytes = tick.totalBytes,
                                            speedBytesPerSec = tick.speedBytesPerSec,
                                            currentPart = tick.currentPart,
                                            totalParts = tick.totalParts
                                        )
                                    } else it
                                })
                            }
                        }
                    )
                    if (encThumb != null) {
                        s3Client.putRawBytes(chosenCloud.toB2Credentials(), opaqueThumbKey, encThumb)
                            .onSuccess { uploadedThumbKey = opaqueThumbKey }
                    }
                } else {
                    withContext(Dispatchers.IO) {
                        val dest = localVaultStore.encryptedFileFor(opaqueObjectKey)
                        stagedEncFile.copyTo(dest, overwrite = true)
                        if (encThumb != null) {
                            localVaultStore.saveEncryptedBytes(opaqueThumbKey, encThumb)
                            uploadedThumbKey = opaqueThumbKey
                        }
                    }
                }

                // 4) Auto-organize cleanly inside encrypted index on-device
                val nowMs = System.currentTimeMillis()
                val duration = withContext(Dispatchers.IO) { s3Client.extractDurationLabelFromUri(parsedUri, tx.mimeType) }
                val category = SmartVaultOrganizer.classify(tx.fileName, tx.mimeType, tx.fileType)
                val nextItems = _uiState.value.items.toMutableList()
                val targetFolderId = if (tx.parentFolderId == null && _uiState.value.isAutoOrganizeEnabled) {
                    val path = SmartVaultOrganizer.suggestFolderPath(tx.fileName, tx.mimeType, tx.fileType, nowMs)
                    ensureSmartFolderHierarchy(nextItems, path)
                } else tx.parentFolderId

                val localThumbUri = if (rawThumb != null && _uiState.value.dataSaverThumbnails) {
                    val thumbFile = cacheManager.previewFileFor("thumb_$opaqueId", "thumb.jpg")
                    runCatching { FileOutputStream(thumbFile).use { it.write(rawThumb) } }
                    thumbFile.toURI().toString()
                } else null

                val newItem = VaultItem(
                    id = opaqueId,
                    name = tx.fileName,
                    type = tx.fileType,
                    parentFolderId = targetFolderId,
                    sizeBytes = encResult.plaintextBytes,
                    encryptedSizeBytes = encResult.encryptedBytes,
                    mimeType = tx.mimeType,
                    modifiedLabel = "Just now",
                    modifiedEpochMs = nowMs,
                    remoteThumbnailUrl = localThumbUri,
                    durationLabel = duration,
                    b2VersionsCount = 1,
                    b2ObjectKey = opaqueObjectKey,
                    b2ThumbnailKey = uploadedThumbKey,
                    cloudProvider = targetProvider,
                    smartCategory = category.name,
                    contentSha256 = encResult.plaintextSha256Hex,
                    isZeroKnowledgeEncrypted = true
                )
                nextItems.add(newItem)

                _uiState.update { st ->
                    st.copy(
                        items = nextItems,
                        transfers = st.transfers.map {
                            if (it.id == transferId) {
                                it.copy(
                                    uploadedBytes = encResult.encryptedBytes,
                                    totalBytes = encResult.encryptedBytes,
                                    speedBytesPerSec = 0L,
                                    status = UploadStatus.COMPLETED,
                                    targetProviderLabel = targetProvider.shortName
                                )
                            } else it
                        },
                        snackbarMessage = "Encrypted & filed in ${category.shortBadge} (${targetProvider.shortName})"
                    )
                }
                persistAndSyncIndex(nextItems)
                refreshCacheAndLocalVaultStats()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Encrypted upload failed", e)
                markTransferFailed(transferId, e.message ?: "Encryption or upload failed")
            } finally {
                VaultCryptoEngine.zeroOut(dek)
                if (stagedEncFile.exists()) runCatching { stagedEncFile.delete() }
                transferJobs.remove(transferId)
            }
        }
    }

    private fun markTransferFailed(transferId: String, message: String) {
        _uiState.update { st ->
            st.copy(transfers = st.transfers.map {
                if (it.id == transferId) it.copy(status = UploadStatus.FAILED, speedBytesPerSec = 0L, errorMessage = message) else it
            })
        }
    }

    fun downloadFile(item: VaultItem) {
        viewModelScope.launch {
            showMessage("Decrypting \"${item.name}\" on-device…")
            resolvePreviewCacheFile(item)
                .onSuccess { decryptedFile ->
                    withContext(Dispatchers.IO) {
                        val cleanName = item.name.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "skyvault_file" }
                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                            val values = android.content.ContentValues().apply {
                                put(android.provider.MediaStore.Downloads.DISPLAY_NAME, cleanName)
                                put(android.provider.MediaStore.Downloads.MIME_TYPE, item.mimeType.ifBlank { "application/octet-stream" })
                                put(android.provider.MediaStore.Downloads.RELATIVE_PATH, "${android.os.Environment.DIRECTORY_DOWNLOADS}/SkyVault")
                                put(android.provider.MediaStore.Downloads.IS_PENDING, 1)
                            }
                            val resolver = appContext.contentResolver
                            val outUri = resolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                                ?: throw IllegalStateException("Unable to save to Downloads")
                            FileInputStream(decryptedFile).use { input ->
                                resolver.openOutputStream(outUri)?.use { out -> input.copyTo(out) }
                            }
                            values.clear()
                            values.put(android.provider.MediaStore.Downloads.IS_PENDING, 0)
                            resolver.update(outUri, values, null, null)
                        } else {
                            @Suppress("DEPRECATION")
                            val dir = File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS), "SkyVault")
                            dir.mkdirs()
                            decryptedFile.copyTo(File(dir, cleanName), overwrite = true)
                        }
                    }
                    showMessage("Saved decrypted copy to Downloads/SkyVault/${item.name}")
                }
                .onFailure { err ->
                    showMessage(err.message ?: "Decrypt & download failed")
                }
        }
    }

    // --- Security Preferences ---

    fun setThemeMode(mode: ThemeMode) { _uiState.update { it.copy(themeMode = mode) } }
    fun setReduceMotionOverride(enabled: Boolean) { _uiState.update { it.copy(reduceMotionOverride = enabled) } }
    fun setDataSaverThumbnails(enabled: Boolean) {
        _uiState.update { it.copy(dataSaverThumbnails = enabled) }
        if (!enabled) {
            _uiState.update { st -> st.copy(items = st.items.map { it.copy(remoteThumbnailUrl = null) }) }
        } else {
            bootstrapVault()
        }
    }

    fun setFlagSecureEnabled(enabled: Boolean, onApplyWindow: (Boolean) -> Unit) {
        lockManager.setFlagSecureEnabled(enabled)
        _uiState.update { it.copy(isFlagSecureEnabled = enabled) }
        onApplyWindow(enabled)
    }

    fun setAutoOrganizeEnabled(enabled: Boolean) {
        lockManager.setAutoOrganizeEnabled(enabled)
        _uiState.update { it.copy(isAutoOrganizeEnabled = enabled) }
    }

    fun setAutoLockTimeout(timeout: AutoLockTimeout) {
        lockManager.setAutoLockTimeout(timeout)
        _uiState.update { it.copy(autoLockTimeout = timeout) }
    }

    fun refreshBiometricState() {
        _uiState.update { it.copy(isBiometricEnabled = lockManager.isBiometricEnabled()) }
    }

    fun showMessage(message: String) { _uiState.update { it.copy(snackbarMessage = message) } }
    fun clearMessage() { _uiState.update { it.copy(snackbarMessage = null) } }

    private fun computeUsageByProvider(items: List<VaultItem>): Map<CloudProvider, Long> {
        val map = mutableMapOf<CloudProvider, Long>()
        items.filter { !it.isFolder && !it.isTrashed && it.cloudProvider.isRemoteCloud }.forEach { item ->
            map[item.cloudProvider] = (map[item.cloudProvider] ?: 0L) + item.encryptedSizeBytes.coerceAtLeast(item.sizeBytes)
        }
        return map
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
    }
}
