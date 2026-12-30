package com.example

import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.data.DirectB2S3Client
import com.example.data.LocalEncryptedVaultStore
import com.example.data.VaultCacheManager
import com.example.data.VaultCloudPoolStore
import com.example.data.VaultIndexStore
import com.example.model.AppScreen
import com.example.model.MainTab
import com.example.model.UserProfile
import com.example.security.VaultLockManager
import com.example.ui.components.VaultAtmosphereBackground
import com.example.ui.components.VaultBottomBar
import com.example.ui.components.VaultNavigationRail
import com.example.ui.screens.CloudAccountScreen
import com.example.ui.screens.FilesScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.PreviewScreen
import com.example.ui.screens.SecurityCenterScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.SharedScreen
import com.example.ui.screens.SmartInsightsScreen
import com.example.ui.screens.SplashScreen
import com.example.ui.screens.TrashScreen
import com.example.ui.screens.UploadBottomSheet
import com.example.ui.screens.VaultUnlockScreen
import com.example.ui.theme.SkyVaultTheme
import com.example.ui.theme.ThemeMode
import com.example.viewmodel.SkyVaultUiState
import com.example.viewmodel.SkyVaultViewModel

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class MainActivity : FragmentActivity() {

    lateinit var lockManager: VaultLockManager
        private set
    lateinit var cacheManager: VaultCacheManager
        private set

    private var lockStateVersion = mutableIntStateOf(0)
    private var suppressAutoLockUntilElapsedMs = 0L
    private var pendingRecoveryKeyState = mutableStateOf<String?>(null)

    private class RetainedVaultState(val pendingRecoveryKey: String?)

    override fun onRetainCustomNonConfigurationInstance(): Any? {
        val key = pendingRecoveryKeyState.value
        return if (key != null) RetainedVaultState(key) else null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lockManager = VaultLockManager(applicationContext)
        cacheManager = VaultCacheManager(applicationContext)
        val retained = lastCustomNonConfigurationInstance as? RetainedVaultState
        if (retained?.pendingRecoveryKey != null && lockManager.isUnlocked()) {
            pendingRecoveryKeyState.value = retained.pendingRecoveryKey
        }
        applyFlagSecure(lockManager.isFlagSecureEnabled())

        enableEdgeToEdge()
        setContent {
            SkyVaultRoot(
                activity = this,
                lockManager = lockManager,
                cacheManager = cacheManager,
                lockStateTick = lockStateVersion.intValue,
                pendingRecoveryKey = pendingRecoveryKeyState.value,
                onSetPendingRecoveryKey = { pendingRecoveryKeyState.value = it },
                onLockStateChanged = { lockStateVersion.intValue++ },
                onApplyFlagSecure = ::applyFlagSecure,
                onSuppressNextAutoLock = {
                    suppressAutoLockUntilElapsedMs = android.os.SystemClock.elapsedRealtime() + 60_000L
                }
            )
        }
    }

    override fun onStop() {
        super.onStop()
        val now = android.os.SystemClock.elapsedRealtime()
        val suppressed = now < suppressAutoLockUntilElapsedMs
        if (!suppressed && !isChangingConfigurations) {
            lockManager.recordAppBackgrounded()
        }
        suppressAutoLockUntilElapsedMs = 0L
    }

    override fun onStart() {
        super.onStart()
        if (lockManager.shouldLockOnResume()) {
            lockVaultAndWipe()
        }
        lockManager.clearBackgroundTimestamp()
    }

    fun applyFlagSecure(enabled: Boolean) {
        if (enabled) {
            window.setFlags(
                WindowManager.LayoutParams.FLAG_SECURE,
                WindowManager.LayoutParams.FLAG_SECURE
            )
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    fun lockVaultAndWipe() {
        pendingRecoveryKeyState.value = null
        lockManager.lock()
        cacheManager.wipeDecryptedTempFilesSync()
        lockStateVersion.intValue++
    }

    fun launchBiometricUnlock(onSuccess: () -> Unit, onFailure: (String) -> Unit) {
        val bm = BiometricManager.from(this)
        val canAuth = bm.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG)
        if (canAuth != BiometricManager.BIOMETRIC_SUCCESS) {
            onFailure("No strong fingerprint or face biometric enrolled on this phone.")
            return
        }
        val cipher = lockManager.createBiometricDecryptCipher().getOrElse { err ->
            onFailure(err.message ?: "Biometric key needs re-enabling after Master Password unlock.")
            return
        }
        val prompt = BiometricPrompt(
            this,
            ContextCompat.getMainExecutor(this),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    val authedCipher = result.cryptoObject?.cipher ?: run {
                        onFailure("Biometric cipher unavailable.")
                        return
                    }
                    lockManager.unlockWithAuthenticatedBiometricCipher(authedCipher)
                        .onSuccess {
                            lockStateVersion.intValue++
                            onSuccess()
                        }
                        .onFailure { e -> onFailure(e.message ?: "Biometric unlock failed.") }
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    if (errorCode != BiometricPrompt.ERROR_NEGATIVE_BUTTON &&
                        errorCode != BiometricPrompt.ERROR_USER_CANCELED
                    ) {
                        onFailure(errString.toString())
                    }
                }
            }
        )
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Unlock SkyVault")
            .setSubtitle("Verify to decrypt your zero-knowledge vault")
            .setNegativeButtonText("Use Master Password")
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
            .build()
        prompt.authenticate(info, BiometricPrompt.CryptoObject(cipher))
    }

    fun launchBiometricEnable(onSuccess: () -> Unit, onFailure: (String) -> Unit) {
        val bm = BiometricManager.from(this)
        val canAuth = bm.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG)
        if (canAuth != BiometricManager.BIOMETRIC_SUCCESS) {
            onFailure("Enroll Fingerprint or strong Face Unlock in Android Settings first.")
            return
        }
        val cipher = lockManager.createBiometricEncryptCipher().getOrElse { err ->
            onFailure(err.message ?: "Unable to initialize Android Keystore biometric key.")
            return
        }
        val prompt = BiometricPrompt(
            this,
            ContextCompat.getMainExecutor(this),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    val authedCipher = result.cryptoObject?.cipher ?: return
                    lockManager.persistBiometricWrappedDek(authedCipher)
                        .onSuccess { onSuccess() }
                        .onFailure { e -> onFailure(e.message ?: "Failed to save biometric key.") }
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    onFailure(errString.toString())
                }
            }
        )
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Enable Biometric Unlock")
            .setSubtitle("Protect your vault decryption key with hardware biometrics")
            .setNegativeButtonText("Cancel")
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
            .build()
        prompt.authenticate(info, BiometricPrompt.CryptoObject(cipher))
    }
}

@Composable
fun SkyVaultRoot(
    activity: MainActivity,
    lockManager: VaultLockManager,
    cacheManager: VaultCacheManager,
    lockStateTick: Int,
    pendingRecoveryKey: String?,
    onSetPendingRecoveryKey: (String?) -> Unit,
    onLockStateChanged: () -> Unit,
    onApplyFlagSecure: (Boolean) -> Unit,
    onSuppressNextAutoLock: () -> Unit
) {
    val context = LocalContext.current
    val systemReduceMotion = remember(context) {
        runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            ) == 0f
        }.getOrDefault(false)
    }

    var splashCompleted by remember { mutableStateOf(pendingRecoveryKey != null) }

    val isConfigured = remember(lockStateTick) { lockManager.isVaultConfigured() }
    val isUnlocked = remember(lockStateTick, pendingRecoveryKey) {
        lockManager.isUnlocked() && pendingRecoveryKey == null
    }

    if (!splashCompleted) {
        SkyVaultTheme(themeMode = ThemeMode.DARK, reduceMotion = systemReduceMotion) {
            SplashScreen(onFinished = { splashCompleted = true })
        }
        return
    }

    if (!isConfigured || !isUnlocked) {
        SkyVaultTheme(themeMode = ThemeMode.DARK, reduceMotion = systemReduceMotion) {
            VaultUnlockScreen(
                isVaultConfigured = isConfigured,
                isBiometricEnabled = lockManager.isBiometricEnabled(),
                keyFingerprint = lockManager.keyFingerprint(),
                lockoutSecondsProvider = lockManager::getRemainingLockoutSeconds,
                pendingRecoveryKey = pendingRecoveryKey,
                onSetupVault = { password ->
                    val res = withContext(Dispatchers.Default) { lockManager.setupVault(password) }
                    res.onSuccess { recKey -> onSetPendingRecoveryKey(recKey) }
                    res
                },
                onConfirmSetupDone = {
                    onSetPendingRecoveryKey(null)
                    onLockStateChanged()
                },
                onUnlockPassword = { password ->
                    val res = withContext(Dispatchers.Default) { lockManager.unlockWithPassword(password) }
                    if (res.isSuccess) onLockStateChanged()
                    res
                },
                onUnlockRecoveryAndReset = { recKey, newPw ->
                    val res = withContext(Dispatchers.Default) {
                        lockManager.resetPasswordWithRecoveryKey(recKey, newPw)
                    }
                    if (res.isSuccess) onLockStateChanged()
                    res
                },
                onTriggerBiometric = {
                    activity.launchBiometricUnlock(
                        onSuccess = {},
                        onFailure = { msg -> Toast.makeText(context, msg, Toast.LENGTH_SHORT).show() }
                    )
                }
            )
        }
        return
    }

    val sessionKey = lockManager.keyFingerprint() ?: "unlocked"
    key(sessionKey) {
        AuthenticatedSkyVaultShell(
            activity = activity,
            lockManager = lockManager,
            cacheManager = cacheManager,
            systemReduceMotion = systemReduceMotion,
            onLockVault = { activity.lockVaultAndWipe() },
            onApplyFlagSecure = onApplyFlagSecure,
            onSuppressNextAutoLock = onSuppressNextAutoLock
        )
    }
}

@Composable
private fun AuthenticatedSkyVaultShell(
    activity: MainActivity,
    lockManager: VaultLockManager,
    cacheManager: VaultCacheManager,
    systemReduceMotion: Boolean,
    onLockVault: () -> Unit,
    onApplyFlagSecure: (Boolean) -> Unit,
    onSuppressNextAutoLock: () -> Unit
) {
    val context = LocalContext.current
    val viewModel: SkyVaultViewModel = viewModel(
        key = lockManager.keyFingerprint() ?: "vault",
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY])
                val appContext = app.applicationContext
                SkyVaultViewModel(
                    appContext = appContext,
                    lockManager = lockManager,
                    poolStore = VaultCloudPoolStore(appContext),
                    indexStore = VaultIndexStore(appContext),
                    localVaultStore = LocalEncryptedVaultStore(appContext),
                    s3Client = DirectB2S3Client(appContext, cacheManager),
                    cacheManager = cacheManager,
                    initialUser = UserProfile(
                        displayName = "Private Vault",
                        email = "Zero-Knowledge Keys Only",
                        initials = "SV",
                        isAllowlisted = true
                    )
                )
            }
        }
    )

    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val effectiveReduceMotion = state.reduceMotionOverride ?: systemReduceMotion

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(state.snackbarMessage) {
        val message = state.snackbarMessage
        if (message != null) {
            snackbarHostState.showSnackbar(message)
            viewModel.clearMessage()
        }
    }

    SkyVaultTheme(
        themeMode = state.themeMode,
        reduceMotion = effectiveReduceMotion
    ) {
        AnimatedContent(
            targetState = state.screen,
            transitionSpec = {
                val duration = if (effectiveReduceMotion) 0 else 240
                fadeIn(tween(duration)) togetherWith fadeOut(tween(duration))
            },
            label = "authenticated_screen_transition"
        ) { targetScreen ->
            when (targetScreen) {
                is AppScreen.Splash, is AppScreen.Login -> {}

                is AppScreen.CloudAccount -> {
                    VaultAtmosphereBackground {
                        Scaffold(
                            containerColor = Color.Transparent,
                            snackbarHost = { SnackbarHost(snackbarHostState) },
                            contentWindowInsets = WindowInsets(0, 0, 0, 0)
                        ) { innerPadding ->
                            Box(modifier = Modifier.padding(innerPadding)) {
                                CloudAccountScreen(
                                    cloudAccounts = state.cloudAccounts,
                                    poolStatuses = state.poolStatuses,
                                    connectionTestResult = state.b2ConnectionTestResult,
                                    isTestingConnection = state.isTestingB2Connection,
                                    testingProvider = state.testingCloudProvider,
                                    onBack = viewModel::navigateBackFromSecondary,
                                    onTestConnection = viewModel::testCloudConnection,
                                    onSaveAccount = viewModel::saveCloudAccount,
                                    onToggleProviderEnabled = viewModel::toggleCloudProviderEnabled,
                                    onRemoveProvider = viewModel::removeCloudProvider
                                )
                            }
                        }
                    }
                }

                is AppScreen.SecurityCenter -> {
                    VaultAtmosphereBackground {
                        Scaffold(
                            containerColor = Color.Transparent,
                            snackbarHost = { SnackbarHost(snackbarHostState) },
                            contentWindowInsets = WindowInsets(0, 0, 0, 0)
                        ) { innerPadding ->
                            Box(modifier = Modifier.padding(innerPadding)) {
                                SecurityCenterScreen(
                                    keyFingerprint = state.keyFingerprint,
                                    isBiometricEnabled = state.isBiometricEnabled,
                                    isFlagSecureEnabled = state.isFlagSecureEnabled,
                                    isAutoOrganizeEnabled = state.isAutoOrganizeEnabled,
                                    autoLockTimeout = state.autoLockTimeout,
                                    onBack = viewModel::navigateBackFromSecondary,
                                    onToggleBiometric = { enable ->
                                        if (enable) {
                                            activity.launchBiometricEnable(
                                                onSuccess = {
                                                    viewModel.refreshBiometricState()
                                                    viewModel.showMessage("Biometric unlock enabled")
                                                },
                                                onFailure = { msg -> viewModel.showMessage(msg) }
                                            )
                                        } else {
                                            lockManager.disableBiometricUnlock()
                                            viewModel.refreshBiometricState()
                                            viewModel.showMessage("Biometric unlock disabled")
                                        }
                                    },
                                    onToggleFlagSecure = { enabled ->
                                        viewModel.setFlagSecureEnabled(enabled, onApplyFlagSecure)
                                        viewModel.showMessage(
                                            if (enabled) "Screenshots & screen recording blocked"
                                            else "Screenshot blocking turned off"
                                        )
                                    },
                                    onToggleAutoOrganize = { enabled ->
                                        viewModel.setAutoOrganizeEnabled(enabled)
                                    },
                                    onSelectAutoLockTimeout = viewModel::setAutoLockTimeout,
                                    onChangePassword = { curr, next ->
                                        val res = withContext(Dispatchers.Default) {
                                            lockManager.changeMasterPassword(curr, next)
                                        }
                                        if (res.isSuccess) viewModel.showMessage("Master Password updated (zero re-upload)")
                                        res
                                    },
                                    onLockNow = onLockVault
                                )
                            }
                        }
                    }
                }

                is AppScreen.SmartInsights -> {
                    VaultAtmosphereBackground {
                        Scaffold(
                            containerColor = Color.Transparent,
                            snackbarHost = { SnackbarHost(snackbarHostState) },
                            contentWindowInsets = WindowInsets(0, 0, 0, 0)
                        ) { innerPadding ->
                            Box(modifier = Modifier.padding(innerPadding)) {
                                SmartInsightsScreen(
                                    report = state.insightReport,
                                    unorganizedCount = state.unorganizedFilesCount,
                                    onBack = viewModel::navigateBackFromSecondary,
                                    onAutoOrganizeNow = viewModel::autoOrganizeVault,
                                    onTrashDuplicates = viewModel::moveToTrash,
                                    onOpenItem = { item -> viewModel.openPreview(item, state.activeItems) }
                                )
                            }
                        }
                    }
                }

                is AppScreen.Trash -> {
                    VaultAtmosphereBackground {
                        Scaffold(
                            containerColor = Color.Transparent,
                            snackbarHost = { SnackbarHost(snackbarHostState) },
                            contentWindowInsets = WindowInsets(0, 0, 0, 0)
                        ) { innerPadding ->
                            Box(modifier = Modifier.padding(innerPadding)) {
                                TrashScreen(
                                    trashedItems = state.trashedItems,
                                    showThumbnails = state.dataSaverThumbnails,
                                    onBack = viewModel::navigateBackFromSecondary,
                                    onRestore = viewModel::restoreFromTrash,
                                    onDeleteForever = viewModel::deletePermanently,
                                    onEmptyTrash = viewModel::emptyTrash
                                )
                            }
                        }
                    }
                }

                is AppScreen.Preview -> {
                    val previewFiles = remember(state.items, targetScreen.fileIds) {
                        targetScreen.fileIds.mapNotNull { id ->
                            state.items.find { it.id == id && !it.isTrashed }
                        }
                    }
                    Scaffold(
                        containerColor = Color(0xFF050814),
                        snackbarHost = { SnackbarHost(snackbarHostState) },
                        contentWindowInsets = WindowInsets(0, 0, 0, 0)
                    ) { innerPadding ->
                        Box(modifier = Modifier.padding(innerPadding)) {
                            PreviewScreen(
                                files = previewFiles,
                                initialIndex = targetScreen.initialIndex,
                                resolvePreviewUrl = viewModel::resolvePreviewUrl,
                                resolvePreviewCacheFile = viewModel::resolvePreviewCacheFile,
                                onClose = viewModel::navigateBackFromSecondary,
                                onToggleFavourite = viewModel::toggleFavourite,
                                onShare = viewModel::createOrUpdateShareLink,
                                onDownload = viewModel::downloadFile,
                                onDelete = { id -> viewModel.moveToTrash(setOf(id)) }
                            )
                        }
                    }
                }

                is AppScreen.Main -> {
                    VaultAtmosphereBackground {
                        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                            val useRail = maxWidth >= 720.dp
                            if (useRail) {
                                Row(modifier = Modifier.fillMaxSize()) {
                                    VaultNavigationRail(
                                        selectedTab = targetScreen.tab,
                                        activeUploadCount = state.activeUploadCount,
                                        onSelectTab = viewModel::selectTab,
                                        onOpenUpload = { viewModel.setUploadSheetVisible(true) }
                                    )
                                    Scaffold(
                                        containerColor = Color.Transparent,
                                        snackbarHost = { SnackbarHost(snackbarHostState) },
                                        contentWindowInsets = WindowInsets(0, 0, 0, 0),
                                        modifier = Modifier.weight(1f)
                                    ) { innerPadding ->
                                        MainTabContent(
                                            tab = targetScreen.tab,
                                            state = state,
                                            effectiveReduceMotion = effectiveReduceMotion,
                                            viewModel = viewModel,
                                            onLockVault = onLockVault,
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .statusBarsPadding()
                                                .padding(innerPadding)
                                        )
                                    }
                                }
                            } else {
                                Scaffold(
                                    containerColor = Color.Transparent,
                                    snackbarHost = { SnackbarHost(snackbarHostState) },
                                    contentWindowInsets = WindowInsets(0, 0, 0, 0),
                                    bottomBar = {
                                        VaultBottomBar(
                                            selectedTab = targetScreen.tab,
                                            activeUploadCount = state.activeUploadCount,
                                            onSelectTab = viewModel::selectTab,
                                            onOpenUpload = { viewModel.setUploadSheetVisible(true) }
                                        )
                                    }
                                ) { innerPadding ->
                                    MainTabContent(
                                        tab = targetScreen.tab,
                                        state = state,
                                        effectiveReduceMotion = effectiveReduceMotion,
                                        viewModel = viewModel,
                                        onLockVault = onLockVault,
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .statusBarsPadding()
                                            .padding(bottom = innerPadding.calculateBottomPadding())
                                    )
                                }
                            }
                        }

                        if (state.isUploadSheetVisible) {
                            UploadBottomSheet(
                                transfers = state.transfers,
                                storageSummary = state.storageSummary,
                                isB2ServerConnected = state.isB2Connected,
                                onDismiss = { viewModel.setUploadSheetVisible(false) },
                                onEnqueuePickedFile = { name, mime, size, uri ->
                                    viewModel.enqueuePickedFile(name, mime, size, uri)
                                },
                                onPause = viewModel::pauseTransfer,
                                onResumeOrRetry = viewModel::resumeOrRetryTransfer,
                                onCancel = viewModel::cancelTransfer,
                                onBeforeSystemPicker = onSuppressNextAutoLock
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MainTabContent(
    tab: MainTab,
    state: SkyVaultUiState,
    effectiveReduceMotion: Boolean,
    viewModel: SkyVaultViewModel,
    onLockVault: () -> Unit,
    modifier: Modifier = Modifier
) {
    AnimatedContent(
        targetState = tab,
        transitionSpec = {
            val duration = if (effectiveReduceMotion) 0 else 220
            fadeIn(tween(duration)) togetherWith fadeOut(tween(duration))
        },
        modifier = modifier,
        label = "main_tab_transition"
    ) { activeTab ->
        when (activeTab) {
            MainTab.HOME -> HomeScreen(
                state = state,
                onCategoryClick = viewModel::openCategoryInFiles,
                onFileClick = viewModel::openPreview,
                onToggleFavourite = viewModel::toggleFavourite,
                onOpenTrash = viewModel::openTrash,
                onOpenAllFiles = { viewModel.selectTab(MainTab.FILES) },
                onRefresh = viewModel::triggerRefresh,
                onOpenUpload = { viewModel.setUploadSheetVisible(true) },
                onOpenSmartInsights = viewModel::openSmartInsights,
                onOpenSecurityCenter = viewModel::openSecurityCenter
            )

            MainTab.FILES -> FilesScreen(
                state = state,
                onSearchChange = viewModel::updateSearchQuery,
                onToggleSearchScope = viewModel::toggleSearchScope,
                onFilterChange = viewModel::updateFilter,
                onSortChange = viewModel::updateSort,
                onToggleViewMode = viewModel::toggleViewMode,
                onEnterFolder = viewModel::enterFolder,
                onNavigateUpFolder = viewModel::navigateUpFolder,
                onOpenItem = viewModel::openPreview,
                onToggleSelect = viewModel::toggleSelection,
                onSelectAll = viewModel::selectAllVisible,
                onClearSelection = viewModel::clearSelection,
                onCreateFolder = viewModel::createFolder,
                onRenameItem = viewModel::renameItem,
                onMoveItems = viewModel::moveItems,
                onToggleFavourite = viewModel::toggleFavourite,
                onStarSelected = viewModel::starSelected,
                onCreateShareLink = viewModel::createOrUpdateShareLink,
                onDownloadFile = viewModel::downloadFile,
                onMoveToTrash = viewModel::moveToTrash,
                onOpenUpload = { viewModel.setUploadSheetVisible(true) }
            )

            MainTab.SHARED -> SharedScreen(
                sharedItems = state.sharedItems,
                showThumbnails = state.dataSaverThumbnails,
                keyFingerprint = state.keyFingerprint,
                encryptedFileCount = state.storageSummary.encryptedCount,
                connectedProviderCount = state.cloudAccounts.values.count { it.enabled && it.isComplete },
                onToggleEnabled = viewModel::toggleShareLinkEnabled,
                onChangeExpiry = viewModel::createOrUpdateShareLink,
                onRevoke = viewModel::revokeShareLink,
                onCopyLink = { viewModel.showMessage(it) },
                onPreviewItem = { item -> viewModel.openPreview(item, state.activeItems) },
                onGoToFiles = { viewModel.selectTab(MainTab.FILES) },
                onOpenSecurityCenter = viewModel::openSecurityCenter
            )

            MainTab.SETTINGS -> SettingsScreen(
                state = state,
                effectiveReduceMotion = effectiveReduceMotion,
                onSelectThemeMode = viewModel::setThemeMode,
                onToggleReduceMotion = viewModel::setReduceMotionOverride,
                onToggleDataSaver = viewModel::setDataSaverThumbnails,
                onOpenCloudAccount = viewModel::openCloudAccount,
                onClearCache = viewModel::clearLocalCache,
                onMoveInternalFilesToCloud = viewModel::migrateLocalVaultToCloud,
                onOpenTrash = viewModel::openTrash,
                onSignOut = onLockVault,
                onOpenSecurityCenter = viewModel::openSecurityCenter,
                onOpenSmartInsights = viewModel::openSmartInsights
            )
        }
    }
}
