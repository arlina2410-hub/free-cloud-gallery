package com.fcg.app

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.fcg.app.platform.GridDensity
import com.fcg.app.platform.MediaPermissionRequests
import com.fcg.app.ui.designsystem.FcgDimens
import com.fcg.app.ui.designsystem.FcgIcons
import com.fcg.app.ui.designsystem.FcgMotion
import com.fcg.app.ui.designsystem.FcgTheme
import com.fcg.app.ui.local.GalleryCallbacks
import com.fcg.app.ui.local.GalleryEvent
import com.fcg.app.ui.local.GalleryViewModel
import com.fcg.app.ui.local.LocalDeleteConfirmDialog
import com.fcg.app.ui.local.LocalDetailsSheet
import com.fcg.app.ui.local.LocalGalleryScreen
import com.fcg.app.ui.local.PhotoViewerScreen
import com.fcg.app.ui.local.VideoPlayerScreen
import com.fcg.app.ui.onboarding.OnboardingScreen
import com.fcg.app.ui.backup.BackupCallbacks
import com.fcg.app.ui.backup.ManualBackupSheet
import com.fcg.app.ui.backup.BackupRemoteViewerScreen
import com.fcg.app.ui.backup.BackupRestoreSheet
import com.fcg.app.ui.backup.BackupRoute
import com.fcg.app.ui.backup.BackupScreen
import com.fcg.app.ui.backup.BackupUiState
import com.fcg.app.ui.backup.BackupViewModel
import com.fcg.app.ui.settings.SettingsScreen
import kotlinx.coroutines.delay

private enum class ShellTab(val label: String, val icon: ImageVector) {
    LOCAL("Local", FcgIcons.Gallery),
    BACKUP("Backup", FcgIcons.CloudBackup),
    SETTINGS("Settings", FcgIcons.Settings),
}

@Composable
fun FcgApp(container: AppContainer) {
    val context = LocalContext.current
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val activity = remember(context) { context.findActivity() }
    val preferences by container.uiPreferences.state.collectAsStateWithLifecycle()
    val viewModel: GalleryViewModel = viewModel(factory = GalleryViewModel.factory(container))
    val state by viewModel.state.collectAsStateWithLifecycle()
    val backupViewModel: BackupViewModel = viewModel(factory = BackupViewModel.factory(container))
    val backupState by backupViewModel.state.collectAsStateWithLifecycle()
    val backupCallbacks = remember(backupViewModel) { BackupCallbacks.from(backupViewModel) }
    var backupSurfaceVisible by remember { mutableStateOf(false) }
    val secureBackupSurface = backupSurfaceVisible ||
        backupState.remoteViewer != null ||
        backupState.restorePlan != null ||
        backupState.manualBackup != null ||
        backupState.detailsBackup != null

    val systemDark = isSystemInDarkTheme()
    val darkTheme = when (preferences.theme) {
        com.fcg.app.platform.AppTheme.SYSTEM -> systemDark
        com.fcg.app.platform.AppTheme.LIGHT -> false
        com.fcg.app.platform.AppTheme.DARK -> true
    }
    var animatorScale by remember { mutableStateOf(readAnimatorScale(context)) }
    val reducedMotion = MediaPermissionRequests.shouldReduceMotion(preferences.reducedMotion, animatorScale)
    val motion = FcgMotion.forReducedMotion(reducedMotion)

    SideEffect {
        val window = activity?.window ?: return@SideEffect
        WindowCompat.getInsetsController(window, view).apply {
            isAppearanceLightStatusBars = !darkTheme
            isAppearanceLightNavigationBars = !darkTheme
        }
    }

    // Remote metadata and confirmed backup surfaces are excluded from screenshots and recents
    // thumbnails while visible (OD-13 / T07). The flag is cleared when leaving those surfaces.
    DisposableEffect(activity, secureBackupSurface) {
        val window = activity?.window
        if (window != null) {
            if (secureBackupSurface) {
                window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            } else {
                window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        }
        onDispose {
            if (secureBackupSurface) {
                window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        }
    }

    FcgTheme(darkTheme = darkTheme, motion = motion) {
        val rationale: (String) -> Boolean = { permission ->
            try {
                activity?.shouldShowRequestPermissionRationale(permission) == true
            } catch (_: Exception) {
                false
            }
        }
        val permissionLauncher = rememberLauncherForActivityResult(
            contract = ActivityResultContracts.RequestMultiplePermissions(),
        ) {
            viewModel.onPermissionResult(rationale)
        }
        val deleteConfirmationLauncher = rememberLauncherForActivityResult(
            contract = ActivityResultContracts.StartIntentSenderForResult(),
        ) { result ->
            viewModel.onOsDeleteResult(result.resultCode == Activity.RESULT_OK)
        }

        LaunchedEffect(viewModel) {
            viewModel.events.collect { event ->
                when (event) {
                    is GalleryEvent.LaunchOsDeleteConfirmation -> {
                        try {
                            deleteConfirmationLauncher.launch(
                                IntentSenderRequest.Builder(event.intentSender).build(),
                            )
                        } catch (_: Exception) {
                            viewModel.onOsDeleteResult(false)
                        }
                    }
                }
            }
        }

        DisposableEffect(lifecycleOwner, activity, backupViewModel) {
            fun recheck() {
                animatorScale = readAnimatorScale(context)
                viewModel.onResume(rationale)
                backupViewModel.refreshForResume()
            }
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) recheck()
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                recheck()
            }
            onDispose {
                lifecycleOwner.lifecycle.removeObserver(observer)
            }
        }

        val openAppSettings: () -> Unit = {
            val intent = Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", context.packageName, null),
            )
            try {
                context.startActivity(intent)
            } catch (_: Exception) {
                // Android always provides the app details screen; ignore if an OEM build does not.
            }
        }
        val requestPermission: () -> Unit = {
            viewModel.onPermissionRequestLaunched()
            try {
                permissionLauncher.launch(
                    MediaPermissionRequests.permissionsForSdk(Build.VERSION.SDK_INT).toTypedArray(),
                )
            } catch (_: Exception) {
                viewModel.onPermissionResult(rationale)
            }
        }
        val callbacks = GalleryCallbacks.from(viewModel).copy(
            onRequestPermission = requestPermission,
            onOpenSettings = openAppSettings,
            onBackupSelected = { selectedIds -> backupViewModel.prepareManualBackup(selectedIds) },
        )

        val snackbarHostState = remember { SnackbarHostState() }
        val message = state.message
        LaunchedEffect(message?.id) {
            if (message != null) {
                snackbarHostState.showSnackbar(
                    message = message.text,
                    withDismissAction = true,
                    duration = SnackbarDuration.Short,
                )
                viewModel.dismissMessage(message.id)
            }
        }
        val backupMessage = backupState.message
        LaunchedEffect(backupMessage?.id) {
            if (backupMessage != null) {
                snackbarHostState.showSnackbar(
                    message = backupMessage.text,
                    withDismissAction = true,
                    duration = SnackbarDuration.Short,
                )
                backupViewModel.dismissMessage(backupMessage.id)
            }
        }
        LaunchedEffect(backupState.gate.isUnlocked) {
            if (backupState.gate.isUnlocked) {
                while (true) {
                    delay(1_000L)
                    backupViewModel.refreshLocalAuthState()
                }
            }
        }

        val navController = rememberNavController()
        val startDestination = remember {
            if (container.uiPreferences.state.value.onboardingCompleted) "shell" else "onboarding"
        }

        Box(modifier = Modifier.fillMaxSize().background(FcgTheme.colors.background)) {
            NavHost(
                navController = navController,
                startDestination = startDestination,
                modifier = Modifier.fillMaxSize(),
            ) {
                composable("onboarding") {
                    OnboardingScreen(
                        onContinueWithLocalGallery = {
                            viewModel.completeOnboarding()
                            navController.navigate("shell") {
                                popUpTo("onboarding") { inclusive = true }
                            }
                        },
                    )
                }
                composable("shell") {
                    AppShell(
                        state = state,
                        callbacks = callbacks,
                        preferences = preferences,
                        compactDensity = preferences.gridDensity == GridDensity.COMPACT,
                        onSetTheme = container.uiPreferences::setTheme,
                        onSetGridDensity = container.uiPreferences::setGridDensity,
                        onSetReducedMotion = container.uiPreferences::setReducedMotion,
                        backupState = backupState,
                        backupCallbacks = backupCallbacks,
                        onBackupSurfaceChanged = { backupSurfaceVisible = it },
                    )
                }
            }

            val viewer = state.viewer
            if (viewer != null) {
                PhotoViewerScreen(
                    viewer = viewer,
                    permissionDenied = state.isDeniedStatus,
                    callbacks = callbacks,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                val player = state.player
                if (player != null) {
                    VideoPlayerScreen(
                        player = player,
                        permissionDenied = state.isDeniedStatus,
                        callbacks = callbacks,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }

            if (state.detailsEntry != null) {
                LocalDetailsSheet(state = state, callbacks = callbacks)
            }
            if (state.deleteDialogVisible) {
                LocalDeleteConfirmDialog(
                    count = state.deleteDialogIds.size,
                    onConfirm = callbacks.onConfirmDelete,
                    onCancel = callbacks.onCancelDeleteDialog,
                )
            }

            backupState.remoteViewer?.let { viewer ->
                BackupRemoteViewerScreen(
                    viewer = viewer,
                    cacheState = backupState.cacheStates[viewer.backupId],
                    callbacks = backupCallbacks,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            backupState.restorePlan?.let { plan ->
                BackupRestoreSheet(
                    plan = plan,
                    outcomes = backupState.restoreOutcomes,
                    callbacks = backupCallbacks,
                )
            }
            backupState.manualBackup?.let { plan ->
                ManualBackupSheet(plan = plan, callbacks = backupCallbacks)
            }

            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 72.dp),
            )
        }
    }
}

@Composable
internal fun AppShell(
    state: com.fcg.app.ui.local.GalleryUiState,
    callbacks: GalleryCallbacks,
    preferences: com.fcg.app.platform.UiPreferencesState,
    compactDensity: Boolean,
    onSetTheme: (com.fcg.app.platform.AppTheme) -> Unit,
    onSetGridDensity: (GridDensity) -> Unit,
    onSetReducedMotion: (com.fcg.app.platform.ReducedMotionMode) -> Unit,
    backupState: BackupUiState = BackupUiState(),
    backupCallbacks: BackupCallbacks = BackupCallbacks(),
    onBackupSurfaceChanged: (Boolean) -> Unit = {},
) {
    var tab by rememberSaveable { mutableStateOf(ShellTab.LOCAL) }
    var backupRouteRequest by remember { mutableStateOf<BackupRoute?>(null) }
    val colors = FcgTheme.colors

    LaunchedEffect(tab) {
        onBackupSurfaceChanged(tab == ShellTab.BACKUP)
    }
    DisposableEffect(Unit) {
        onDispose { onBackupSurfaceChanged(false) }
    }

    BackHandler(enabled = tab != ShellTab.LOCAL) { tab = ShellTab.LOCAL }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val expanded = maxWidth >= 600.dp
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = colors.background,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            bottomBar = {
                if (!expanded) {
                    BottomNavBar(
                        current = tab,
                        onSelect = { tab = it },
                    )
                }
            },
        ) { padding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .consumeWindowInsets(padding),
            ) {
                if (expanded) {
                    NavRail(
                        current = tab,
                        onSelect = { tab = it },
                        modifier = Modifier
                            .statusBarsPadding()
                            .navigationBarsPadding(),
                    )
                }
                Box(modifier = Modifier.weight(1f).fillMaxSize()) {
                    when (tab) {
                        ShellTab.LOCAL -> LocalGalleryScreen(
                            state = state,
                            callbacks = callbacks,
                            compactDensity = compactDensity,
                        )
                        ShellTab.BACKUP -> BackupScreen(
                            state = backupState,
                            callbacks = backupCallbacks,
                            sectionRequest = backupRouteRequest,
                            onSectionRequestConsumed = { backupRouteRequest = null },
                        )
                        ShellTab.SETTINGS -> SettingsScreen(
                            preferences = preferences,
                            onSetTheme = onSetTheme,
                            onSetGridDensity = onSetGridDensity,
                            onSetReducedMotion = onSetReducedMotion,
                            onOpenBackupRoute = { route ->
                                backupRouteRequest = route
                                tab = ShellTab.BACKUP
                            },
                            cacheUsage = backupState.cacheUsage,
                            onClearCache = backupCallbacks.onClearRemoteCache,
                            onRefreshCache = backupCallbacks.onRefreshCacheUsage,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BottomNavBar(
    current: ShellTab,
    onSelect: (ShellTab) -> Unit,
) {
    val colors = FcgTheme.colors
    Surface(color = colors.surface, contentColor = colors.onSurface) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .heightIn(min = 64.dp)
                .padding(horizontal = FcgDimens.xs, vertical = FcgDimens.xxs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceEvenly,
        ) {
            for (tab in ShellTab.entries) {
                NavItem(
                    tab = tab,
                    selected = tab == current,
                    vertical = true,
                    onClick = { onSelect(tab) },
                )
            }
        }
    }
}

@Composable
private fun NavRail(
    current: ShellTab,
    onSelect: (ShellTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FcgTheme.colors
    Surface(
        modifier = modifier,
        color = colors.surface,
        contentColor = colors.onSurface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxHeight()
                .padding(vertical = FcgDimens.xs),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(FcgDimens.xs),
        ) {
            for (tab in ShellTab.entries) {
                NavItem(
                    tab = tab,
                    selected = tab == current,
                    vertical = true,
                    onClick = { onSelect(tab) },
                    modifier = Modifier.size(width = 80.dp, height = 64.dp),
                )
            }
        }
    }
}

@Composable
private fun NavItem(
    tab: ShellTab,
    selected: Boolean,
    vertical: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = FcgTheme.colors
    val container = if (selected) colors.primaryContainer else colors.surface
    val content = if (selected) colors.onPrimaryContainer else colors.onSurfaceMuted
    val base = modifier
        .heightIn(min = 56.dp)
        .selectable(
            selected = selected,
            onClick = onClick,
            role = Role.Tab,
        )
        .semantics { this.selected = selected }
        .padding(horizontal = FcgDimens.xs, vertical = FcgDimens.xxs)
    if (vertical) {
        Column(
            modifier = base.background(container, MaterialTheme.shapes.small),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
        ) {
            Icon(
                imageVector = tab.icon,
                contentDescription = null,
                tint = content,
                modifier = Modifier.size(FcgDimens.iconSize),
            )
            Text(
                text = tab.label,
                style = MaterialTheme.typography.labelSmall,
                color = content,
            )
        }
    } else {
        Row(
            modifier = base.background(container, MaterialTheme.shapes.small),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = tab.icon,
                contentDescription = null,
                tint = content,
                modifier = Modifier.size(FcgDimens.iconSize),
            )
            Text(
                text = tab.label,
                style = MaterialTheme.typography.labelLarge,
                color = content,
                modifier = Modifier.padding(start = FcgDimens.xs),
            )
        }
    }
}

private fun readAnimatorScale(context: Context): Float = try {
    Settings.Global.getFloat(
        context.contentResolver,
        Settings.Global.ANIMATOR_DURATION_SCALE,
        1f,
    )
} catch (_: Exception) {
    1f
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
