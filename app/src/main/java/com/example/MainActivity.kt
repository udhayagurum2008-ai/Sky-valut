package com.example

import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.auth.GoogleAuthManager
import com.example.auth.authStateFlow
import com.example.data.B2CredentialsStore
import com.example.data.DirectB2S3Client
import com.example.data.InternalVaultMigrator
import com.example.data.VaultCacheManager
import com.example.data.VaultFirestoreRepository
import com.example.model.AppScreen
import com.example.model.MainTab
import com.example.model.UserProfile
import com.example.ui.components.GlassCard
import com.example.ui.components.VaultAtmosphereBackground
import com.example.ui.components.VaultBottomBar
import com.example.ui.components.VaultNavigationRail
import com.example.ui.screens.CloudAccountScreen
import com.example.ui.screens.FilesScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.LoginScreen
import com.example.ui.screens.PreviewScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.SharedScreen
import com.example.ui.screens.SplashScreen
import com.example.ui.screens.TrashScreen
import com.example.ui.screens.UploadBottomSheet
import com.example.ui.theme.SkyVaultTheme
import com.example.ui.theme.ThemeMode
import com.example.viewmodel.SkyVaultUiState
import com.example.viewmodel.SkyVaultViewModel
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            SkyVaultRoot()
        }
    }
}

@Composable
fun SkyVaultRoot() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    val systemReduceMotion = remember(context) {
        runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            ) == 0f
        }.getOrDefault(false)
    }

    var splashCompleted by remember { mutableStateOf(false) }
    val currentUser by remember { Firebase.auth.authStateFlow() }
        .collectAsStateWithLifecycle(initialValue = Firebase.auth.currentUser)

    // Attempt silent auto sign-in during splash so returning users glide straight into their vault
    LaunchedEffect(Unit) {
        GoogleAuthManager.attemptAutoSignIn(
            context = context,
            credentialManager = credentialManager,
            scope = scope,
            onAuthSuccess = {},
            onUnauthenticated = {}
        )
    }

    if (!splashCompleted) {
        SkyVaultTheme(themeMode = ThemeMode.DARK, reduceMotion = systemReduceMotion) {
            SplashScreen(onFinished = { splashCompleted = true })
        }
        return
    }

    val signedInUser = currentUser
    if (signedInUser == null) {
        // Unauthenticated gate: no Firestore listeners or feature ViewModels are created here
        SkyVaultTheme(themeMode = ThemeMode.DARK, reduceMotion = systemReduceMotion) {
            LoginScreen(onAuthSuccess = {})
        }
    } else {
        // Authenticated session keyed strictly by uid so account switches tear down listeners cleanly
        key(signedInUser.uid) {
            AuthenticatedSkyVaultShell(
                firebaseUser = signedInUser,
                systemReduceMotion = systemReduceMotion,
                onSignOut = {
                    GoogleAuthManager.signOut(credentialManager, scope)
                }
            )
        }
    }
}

@Composable
private fun AuthenticatedSkyVaultShell(
    firebaseUser: FirebaseUser,
    systemReduceMotion: Boolean,
    onSignOut: () -> Unit
) {
    val uid = firebaseUser.uid
    val initialProfile = remember(uid, firebaseUser.displayName, firebaseUser.email) {
        val name = firebaseUser.displayName?.takeIf { it.isNotBlank() }
            ?: firebaseUser.email?.substringBefore("@")
            ?: "SkyVault User"
        val email = firebaseUser.email ?: "$uid@skyvault.app"
        val initials = name.split(" ")
            .mapNotNull { it.firstOrNull()?.uppercaseChar() }
            .take(2)
            .joinToString("")
            .ifBlank { "SV" }
        UserProfile(displayName = name, email = email, initials = initials, isAllowlisted = true)
    }

    val viewModel: SkyVaultViewModel = viewModel(
        key = uid,
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) {
                    "APPLICATION_KEY missing from CreationExtras"
                }
                val appContext = app.applicationContext
                val databaseId = app.getString(R.string.firestore_database_id)
                val db = FirebaseFirestore.getInstance(databaseId)
                val cacheManager = VaultCacheManager(appContext)
                SkyVaultViewModel(
                    firestoreRepo = VaultFirestoreRepository(db),
                    credentialsStore = B2CredentialsStore(appContext),
                    s3Client = DirectB2S3Client(appContext, cacheManager),
                    cacheManager = cacheManager,
                    internalMigrator = InternalVaultMigrator(appContext),
                    currentUserId = uid,
                    initialUser = initialProfile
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
        // Enforce server ALLOWED_EMAILS rejection when configured
        val deniedMessage = state.accessDeniedMessage
        if (deniedMessage != null) {
            VaultAtmosphereBackground {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    GlassCard(
                        modifier = Modifier
                            .widthIn(max = 420.dp)
                            .fillMaxWidth(),
                        cornerRadius = 22.dp,
                        accentBorder = SkyVaultTheme.colors.danger.copy(alpha = 0.55f)
                    ) {
                        Column(
                            modifier = Modifier.padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Block,
                                contentDescription = null,
                                tint = SkyVaultTheme.colors.danger,
                                modifier = Modifier.size(44.dp)
                            )
                            Text(
                                text = "Access Restricted",
                                style = MaterialTheme.typography.headlineSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = deniedMessage,
                                style = MaterialTheme.typography.bodyMedium,
                                color = SkyVaultTheme.colors.mutedText,
                                textAlign = TextAlign.Center
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Button(
                                onClick = onSignOut,
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = SkyVaultTheme.colors.danger),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Sign Out & Switch Account", color = Color.White)
                            }
                        }
                    }
                }
            }
            return@SkyVaultTheme
        }

        AnimatedContent(
            targetState = state.screen,
            transitionSpec = {
                val duration = if (effectiveReduceMotion) 0 else 240
                fadeIn(tween(duration)) togetherWith fadeOut(tween(duration))
            },
            label = "authenticated_screen_transition"
        ) { targetScreen ->
            when (targetScreen) {
                is AppScreen.Splash, is AppScreen.Login -> {
                    // Handled by SkyVaultRoot auth gate
                }

                is AppScreen.CloudAccount -> {
                    VaultAtmosphereBackground {
                        Scaffold(
                            containerColor = Color.Transparent,
                            snackbarHost = { SnackbarHost(snackbarHostState) },
                            contentWindowInsets = WindowInsets(0, 0, 0, 0)
                        ) { innerPadding ->
                            Box(modifier = Modifier.padding(innerPadding)) {
                                CloudAccountScreen(
                                    initialCredentials = state.b2Credentials,
                                    connectionTestResult = state.b2ConnectionTestResult,
                                    isTestingConnection = state.isTestingB2Connection,
                                    onBack = viewModel::navigateBackFromSecondary,
                                    onTestConnection = viewModel::testB2Connection,
                                    onSaveCredentials = viewModel::saveB2Credentials,
                                    onClearCredentials = viewModel::clearB2Credentials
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
                        containerColor = Color(0xFF060914),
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
                                            onSignOut = onSignOut,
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
                                        onSignOut = onSignOut,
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
                                onEnqueuePickedFile = viewModel::enqueuePickedFile,
                                onPause = viewModel::pauseTransfer,
                                onResumeOrRetry = viewModel::resumeOrRetryTransfer,
                                onCancel = viewModel::cancelTransfer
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
    onSignOut: () -> Unit,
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
                onOpenUpload = { viewModel.setUploadSheetVisible(true) }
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
                onToggleEnabled = viewModel::toggleShareLinkEnabled,
                onChangeExpiry = viewModel::createOrUpdateShareLink,
                onRevoke = viewModel::revokeShareLink,
                onCopyLink = { viewModel.showMessage("Share link copied to clipboard") },
                onPreviewItem = { item -> viewModel.openPreview(item, state.sharedItems) },
                onGoToFiles = { viewModel.selectTab(MainTab.FILES) }
            )

            MainTab.SETTINGS -> SettingsScreen(
                state = state,
                effectiveReduceMotion = effectiveReduceMotion,
                onSelectThemeMode = viewModel::setThemeMode,
                onToggleReduceMotion = viewModel::setReduceMotionOverride,
                onToggleDataSaver = viewModel::setDataSaverThumbnails,
                onOpenCloudAccount = viewModel::openCloudAccount,
                onClearCache = viewModel::clearLocalCache,
                onMoveInternalFilesToCloud = viewModel::migrateInternalFilesToCloud,
                onOpenTrash = viewModel::openTrash,
                onSignOut = onSignOut
            )
        }
    }
}
