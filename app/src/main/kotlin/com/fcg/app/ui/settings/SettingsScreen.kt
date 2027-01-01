package com.fcg.app.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.fcg.app.BuildConfig
import com.fcg.app.platform.AppTheme
import com.fcg.app.platform.GridDensity
import com.fcg.app.platform.ReducedMotionMode
import com.fcg.app.platform.UiPreferencesState
import com.fcg.app.ui.designsystem.FcgDimens
import com.fcg.app.ui.designsystem.FcgIcons
import com.fcg.app.ui.designsystem.FcgTheme
import androidx.compose.ui.platform.LocalContext
import com.fcg.app.ui.backup.BackupFormatting
import com.fcg.app.ui.backup.BackupRoute
import com.fcg.core.data.CacheUsage
import com.fcg.core.data.RemoteMediaCache

private enum class SettingsPage { HUB, DISPLAY, HELP }

@Composable
fun SettingsScreen(
    preferences: UiPreferencesState,
    onSetTheme: (AppTheme) -> Unit,
    onSetGridDensity: (GridDensity) -> Unit,
    onSetReducedMotion: (ReducedMotionMode) -> Unit,
    modifier: Modifier = Modifier,
    onOpenBackupRoute: (BackupRoute) -> Unit = {},
    cacheUsage: CacheUsage = CacheUsage(
        totalBytes = 0L,
        maxBytes = RemoteMediaCache.DEFAULT_MAX_CACHE_BYTES,
        entryCount = 0,
    ),
    onClearCache: () -> Unit = {},
    onRefreshCache: () -> Unit = {},
) {
    var page by rememberSaveable { mutableStateOf(SettingsPage.HUB) }
    BackHandler(enabled = page != SettingsPage.HUB) { page = SettingsPage.HUB }

    val colors = FcgTheme.colors
    Box(modifier.fillMaxSize().background(colors.background)) {
        when (page) {
            SettingsPage.HUB -> SettingsScaffold(
                title = "Settings",
                onBack = null,
            ) {
                SettingsHubContent(
                    onOpenPage = { page = it },
                    onOpenBackupRoute = onOpenBackupRoute,
                    cacheUsage = cacheUsage,
                    onClearCache = onClearCache,
                    onRefreshCache = onRefreshCache,
                )
            }
            SettingsPage.DISPLAY -> SettingsScaffold(
                title = "Display & accessibility",
                onBack = { page = SettingsPage.HUB },
            ) {
                DisplayAccessibilityContent(
                    preferences = preferences,
                    onSetTheme = onSetTheme,
                    onSetGridDensity = onSetGridDensity,
                    onSetReducedMotion = onSetReducedMotion,
                )
            }
            SettingsPage.HELP -> SettingsScaffold(
                title = "Help & transparency",
                onBack = { page = SettingsPage.HUB },
            ) {
                HelpTransparencyContent()
            }
        }
    }
}

@Composable
private fun SettingsScaffold(
    title: String,
    onBack: (() -> Unit)?,
    content: @Composable () -> Unit,
) {
    val colors = FcgTheme.colors
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = colors.background,
        contentWindowInsets = androidx.compose.foundation.layout.WindowInsets(0, 0, 0, 0),
        topBar = {
            Surface(color = colors.surface, contentColor = colors.onSurface) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .heightIn(min = 56.dp)
                        .padding(horizontal = FcgDimens.xxs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (onBack != null) {
                        IconButton(
                            onClick = onBack,
                            modifier = Modifier.size(FcgDimens.touchTarget),
                        ) {
                            Icon(FcgIcons.ArrowBack, contentDescription = "Back to Settings")
                        }
                    }
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleLarge,
                        color = colors.onSurface,
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = if (onBack == null) FcgDimens.sm else FcgDimens.xxs)
                            .semantics { heading() },
                        maxLines = 2,
                    )
                }
            }
        },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .navigationBarsPadding(),
            contentAlignment = Alignment.TopCenter,
        ) {
            Box(modifier = Modifier.widthIn(max = 680.dp).fillMaxWidth()) {
                content()
            }
        }
    }
}

@Composable
private fun SettingsHubContent(
    onOpenPage: (SettingsPage) -> Unit,
    onOpenBackupRoute: (BackupRoute) -> Unit,
    cacheUsage: CacheUsage,
    onClearCache: () -> Unit,
    onRefreshCache: () -> Unit,
) {
    val colors = FcgTheme.colors
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = FcgDimens.screenPaddingCompact, vertical = FcgDimens.md),
        verticalArrangement = Arrangement.spacedBy(FcgDimens.sm),
    ) {
        Text(
            text = "Local gallery settings",
            style = MaterialTheme.typography.titleMedium,
            color = colors.onSurface,
            modifier = Modifier.semantics { heading() },
        )
        SettingsLinkRow(
            icon = FcgIcons.Tune,
            title = "Display & accessibility",
            subtitle = "Theme, grid density, reduced motion",
            onClick = { onOpenPage(SettingsPage.DISPLAY) },
        )
        SettingsLinkRow(
            icon = FcgIcons.Help,
            title = "Help & transparency",
            subtitle = "How FCG works, copy separation, limits and privacy",
            onClick = { onOpenPage(SettingsPage.HELP) },
        )
        Spacer(Modifier.size(FcgDimens.xs))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(FcgDimens.xs),
        ) {
            Icon(
                imageVector = FcgIcons.CloudUpload,
                contentDescription = null,
                tint = colors.backup,
                modifier = Modifier.size(FcgDimens.iconSize),
            )
            Text(
                text = "Telegram backup",
                style = MaterialTheme.typography.titleMedium,
                color = colors.onSurface,
                modifier = Modifier.semantics { heading() },
            )
        }
        Text(
            text = "Telegram backup is optional. No media is uploaded until you connect an account, select a destination, and explicitly back up selected media or confirm an automatic rule.",
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceMuted,
        )
        SettingsLinkRow(
            icon = FcgIcons.Lock,
            title = "Connection & account",
            subtitle = "Connect, reconnect or disconnect Telegram locally",
            onClick = { onOpenBackupRoute(BackupRoute.CONNECTION) },
        )
        SettingsLinkRow(
            icon = FcgIcons.Folder,
            title = "Backup destinations",
            subtitle = "Saved Messages or a private channel you can post to",
            onClick = { onOpenBackupRoute(BackupRoute.DESTINATIONS) },
        )
        SettingsLinkRow(
            icon = FcgIcons.Check,
            title = "Backup rules",
            subtitle = "Folders, categories, network policy and explicit enablement",
            onClick = { onOpenBackupRoute(BackupRoute.RULES) },
        )
        SettingsLinkRow(
            icon = FcgIcons.Schedule,
            title = "Queue & status",
            subtitle = "Pause, resume, retry, cancel and truthful work states",
            onClick = { onOpenBackupRoute(BackupRoute.QUEUE) },
        )
        SettingsLinkRow(
            icon = FcgIcons.CloudUpload,
            title = "Backup Gallery",
            subtitle = "Device-lock protected confirmed remote items, details and restore",
            onClick = { onOpenBackupRoute(BackupRoute.GALLERY) },
        )
        SettingsLinkRow(
            icon = FcgIcons.Refresh,
            title = "Recovery & remote deletion",
            subtitle = "Archive scan, availability checks and explicit remote delete",
            onClick = { onOpenBackupRoute(BackupRoute.RECOVERY) },
        )

        Surface(
            color = colors.surfaceContainer,
            contentColor = colors.onSurface,
            shape = MaterialTheme.shapes.medium,
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(FcgDimens.md),
                verticalArrangement = Arrangement.spacedBy(FcgDimens.xs),
            ) {
                Text(
                    text = "Remote viewing cache",
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.onSurface,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    text = "${BackupFormatting.formatBytes(cacheUsage.totalBytes)} used of ${BackupFormatting.formatBytes(cacheUsage.maxBytes)} · ${cacheUsage.entryCount} cached item(s)",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurface,
                )
                Text(
                    text = "Bound app-private cache for originals you explicitly request in the remote viewer. Clearing it never deletes Telegram backups, local media, hidden state or restored files.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceMuted,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(FcgDimens.xs)) {
                    OutlinedButton(
                        onClick = onRefreshCache,
                        modifier = Modifier.heightIn(min = FcgDimens.touchTarget),
                    ) { Text("Refresh usage") }
                    Button(
                        onClick = onClearCache,
                        modifier = Modifier.heightIn(min = FcgDimens.touchTarget),
                    ) { Text("Clear app cache") }
                }
            }
        }

        Spacer(Modifier.size(FcgDimens.xs))
        Text(
            text = "Local Gallery remains independent of Telegram and works offline. Backup Gallery and recovery require device authentication before showing confirmed remote items.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceMuted,
        )
    }
}

@Composable
private fun SettingsLinkRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    val colors = FcgTheme.colors
    Surface(
        color = colors.surface,
        contentColor = colors.onSurface,
        shape = MaterialTheme.shapes.medium,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 64.dp)
                .clickable(role = Role.Button, onClick = onClick)
                .padding(horizontal = FcgDimens.md, vertical = FcgDimens.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(FcgDimens.sm),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = colors.primary,
                modifier = Modifier.size(FcgDimens.iconSize),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.onSurface,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceMuted,
                )
            }
            Icon(
                imageVector = FcgIcons.ChevronRight,
                contentDescription = null,
                tint = colors.onSurfaceMuted,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun DisplayAccessibilityContent(
    preferences: UiPreferencesState,
    onSetTheme: (AppTheme) -> Unit,
    onSetGridDensity: (GridDensity) -> Unit,
    onSetReducedMotion: (ReducedMotionMode) -> Unit,
) {
    val colors = FcgTheme.colors
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = FcgDimens.screenPaddingCompact, vertical = FcgDimens.md),
        verticalArrangement = Arrangement.spacedBy(FcgDimens.md),
    ) {
        PreferenceSection(
            title = "Theme",
            description = "FCG uses its own warm paper and ink palette. Android dynamic colors are not applied.",
        ) {
            ChoiceRow(
                title = "System default",
                subtitle = "Follow the device light or dark setting",
                selected = preferences.theme == AppTheme.SYSTEM,
                onSelect = { onSetTheme(AppTheme.SYSTEM) },
            )
            ChoiceRow(
                title = "Light",
                subtitle = "Warm paper background with dark ink text",
                selected = preferences.theme == AppTheme.LIGHT,
                onSelect = { onSetTheme(AppTheme.LIGHT) },
            )
            ChoiceRow(
                title = "Dark",
                subtitle = "Charcoal background with light ink text",
                selected = preferences.theme == AppTheme.DARK,
                onSelect = { onSetTheme(AppTheme.DARK) },
            )
        }

        PreferenceSection(
            title = "Grid density",
            description = "Changes the number of columns in the Local Gallery grid on this screen size.",
        ) {
            ChoiceRow(
                title = "Standard",
                subtitle = "3 columns on phones, 4 on medium screens, 5 on large screens",
                selected = preferences.gridDensity == GridDensity.STANDARD,
                onSelect = { onSetGridDensity(GridDensity.STANDARD) },
            )
            ChoiceRow(
                title = "Compact",
                subtitle = "4 columns on phones, 5 on medium screens, 6 on large screens",
                selected = preferences.gridDensity == GridDensity.COMPACT,
                onSelect = { onSetGridDensity(GridDensity.COMPACT) },
            )
        }

        PreferenceSection(
            title = "Reduced motion",
            description = "Reduced turns off non-essential transitions such as pager scrolling and sheet motion. System follows Android's animator scale.",
        ) {
            ChoiceRow(
                title = "System default",
                subtitle = "Follow Android's animation settings",
                selected = preferences.reducedMotion == ReducedMotionMode.SYSTEM,
                onSelect = { onSetReducedMotion(ReducedMotionMode.SYSTEM) },
            )
            ChoiceRow(
                title = "Reduced",
                subtitle = "Turn off non-essential animation",
                selected = preferences.reducedMotion == ReducedMotionMode.REDUCED,
                onSelect = { onSetReducedMotion(ReducedMotionMode.REDUCED) },
            )
            ChoiceRow(
                title = "Full",
                subtitle = "Keep standard FCG transitions",
                selected = preferences.reducedMotion == ReducedMotionMode.FULL,
                onSelect = { onSetReducedMotion(ReducedMotionMode.FULL) },
            )
        }
        Text(
            text = "System text size and display scaling are always respected throughout FCG.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceMuted,
        )
        Spacer(Modifier.size(FcgDimens.md))
    }
}

@Composable
private fun PreferenceSection(
    title: String,
    description: String,
    content: @Composable () -> Unit,
) {
    val colors = FcgTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(FcgDimens.xs)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = colors.onSurface,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            text = description,
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceMuted,
        )
        Surface(
            color = colors.surface,
            contentColor = colors.onSurface,
            shape = MaterialTheme.shapes.medium,
        ) {
            Column(modifier = Modifier.fillMaxWidth().selectableGroup()) {
                content()
            }
        }
    }
}

@Composable
private fun ChoiceRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    onSelect: () -> Unit,
) {
    val colors = FcgTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .selectable(
                selected = selected,
                onClick = onSelect,
                role = Role.RadioButton,
            )
            .padding(horizontal = FcgDimens.sm, vertical = FcgDimens.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(FcgDimens.xs),
    ) {
        RadioButton(
            selected = selected,
            onClick = null,
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = colors.onSurface,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceMuted,
            )
        }
    }
}

@Composable
private fun HelpTransparencyContent() {
    val colors = FcgTheme.colors
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = FcgDimens.screenPaddingCompact, vertical = FcgDimens.md),
        verticalArrangement = Arrangement.spacedBy(FcgDimens.md),
    ) {
        HelpSection(
            title = "Local Gallery first",
            body = "The Local Gallery reads the photos and videos already on this device through Android's media library. It works offline and without a Telegram account. Granting media access never uploads or backs up anything.",
        )
        HelpSection(
            title = "Telegram backup is optional",
            body = "Telegram backup is optional and controlled by you. When no Telegram application credentials are configured in a build, the connection screen reports that Telegram credentials are not configured and FCG makes no network request. When configured, connection, destination selection, rules, queue and restore are explicit; FCG is not affiliated with or endorsed by Telegram. Storage available through Telegram depends on Telegram's service, your account and the chosen destination; FCG promises no total quota and never requires Telegram Premium for ordinary operation.",
        )
        HelpSection(
            title = "Separate copies, separate actions",
            body = "A local file and its Telegram backup are separate copies. Hiding only removes an item from the default Local Gallery view; the file is not deleted and nothing is uploaded. Deleting a local copy removes it from this device and from FCG's local catalogue, while any Telegram backup is unaffected and is not deleted. Deleting a Telegram remote copy is a separate explicit action in the Backup Gallery or Recovery screen, requires destination capability verification and confirmation, and never deletes local files, hidden state, app cache or restored copies.",
        )
        HelpSection(
            title = "How backup status is shown",
            body = "\"Not backed up\" means no confirmed Telegram backup is associated with the local item. \"Backed up\" appears only when a confirmed remote record is persisted after Telegram accepts the upload and FCG saves the remote reference. Queued, uploading, failed or unconfirmed work never appears in the Backup Gallery. \"Local file changed\" and \"Backup unavailable\" describe confirmed records that changed locally or whose remote copy is unavailable or deleted.",
        )
        HelpSection(
            title = "Backup Gallery protection and cache",
            body = "Backup Gallery and Recovery start locked and require device screen lock authentication (strong biometric or device credential). They relock when FCG is backgrounded or idle, and remote content is never composed while locked. Remote originals are viewed only after an explicit on-demand download into a bounded app-private cache that verifies size and SHA-256 when available; clearing or evicting the cache never deletes remote backups or restored files.",
        )
        HelpSection(
            title = "What the app lock does and does not protect",
            body = "FCG's local app lock protects entry to the Backup Gallery on this device only. It does not make Telegram Saved Messages or private-channel content end-to-end encrypted, and it does not make backups invisible to Telegram or anyone who can access your Telegram account. Telegram storage is governed by Telegram's own service and privacy terms; FCG does not add end-to-end encryption to Telegram-backed content.",
        )
        HelpSection(
            title = "Archive recovery",
            body = "Archive reconstruction can scan a destination's Telegram history to rebuild remote references after a fresh install or lost local database. It reconstructs references from real remote history only, records persisted scan progress that can be resumed, and cannot undo a confirmed remote deletion. Existing confirmed backup timestamps may not be refreshed by a scan.",
        )
        HelpSection(
            title = "Media access",
            body = "FCG asks for photo and video read access only when needed. On Android 14 and later you can allow selected photos and videos instead of full access, then change that selection later. If access is denied or revoked, items already indexed may show as unavailable and can be refreshed after access returns. FCG does not request broad all-files access, and additional folders outside Android's media library are not scanned in this build.",
        )
        HelpSection(
            title = "Originals and unsupported files",
            body = "FCG never compresses, transcodes or splits original files to make an action succeed. Photos and videos are displayed or played with the formats supported by this device; corrupt or unsupported files show an error without changing the original. Video playback support depends on the device's media codecs.",
        )
        HelpSection(
            title = "Not included in this build",
            body = "There is no photo editor, no Local Gallery lock, no backup notifications, no diagnostics/export package and no ads, analytics or telemetry. Hidden items are managed from the Local Gallery overflow menu. Unsupported features are absent rather than shown as inactive controls.",
        )
        HelpSection(
            title = "Privacy",
            body = "FCG contains no ads, analytics or telemetry. Local browsing needs no internet connection. Filenames, locations and media content are not written to logs. Sharing uses Android's share sheet with temporary read access to the selected content and no file paths.",
        )
        HelpSection(
            title = "Limitations",
            body = "Folders and dates come from metadata reported by Android's media library; missing values appear as \"Unknown folder\" or \"Date unknown\". File operations depend on Android's media permissions and confirmation dialogs, so deleting a local copy can be cancelled or fail, in which case nothing is removed from FCG's catalogue.",
        )
        HorizontalDivider(color = colors.outline.copy(alpha = 0.5f))
        Text(
            text = "Free Cloud Gallery",
            style = MaterialTheme.typography.titleMedium,
            color = colors.onSurface,
        )
        Text(
            text = "Version ${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})",
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceMuted,
        )
        Text(
            text = "A local-first Android gallery with optional Telegram backup.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceMuted,
        )
        Spacer(Modifier.size(FcgDimens.md))
    }
}

@Composable
private fun HelpSection(title: String, body: String) {
    val colors = FcgTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(FcgDimens.xxs)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = colors.onSurface,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            text = body,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceMuted,
        )
    }
}
