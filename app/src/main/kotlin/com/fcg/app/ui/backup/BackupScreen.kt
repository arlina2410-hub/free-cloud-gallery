package com.fcg.app.ui.backup

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.fcg.app.ui.designsystem.FcgDimens
import com.fcg.app.ui.designsystem.FcgTheme

/**
 * Host for the Backup top-level destination. Every section is backed by the real Phase 1
 * repositories; Backup Gallery and Recovery never compose confirmed remote rows while locked.
 */
@Composable
fun BackupScreen(
    state: BackupUiState,
    callbacks: BackupCallbacks,
    initialSection: BackupSection = BackupSection.GALLERY,
    sectionRequest: BackupRoute? = null,
    onSectionRequestConsumed: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var section by rememberSaveable { mutableStateOf(initialSection.name) }
    val currentSection = BackupSection.entries.firstOrNull { it.name == section } ?: initialSection

    LaunchedEffect(sectionRequest) {
        val route = sectionRequest ?: return@LaunchedEffect
        section = route.section.name
        onSectionRequestConsumed()
    }
    LaunchedEffect(initialSection) {
        if (sectionRequest == null && section != initialSection.name) {
            section = initialSection.name
        }
    }

    val colors = FcgTheme.colors
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background),
    ) {
        Surface(color = colors.surface, contentColor = colors.onSurface) {
            Column(modifier = Modifier.fillMaxWidth()) {
                BackupSectionTabs(
                    selected = currentSection,
                    onSelect = { section = it.name },
                )
            }
        }
        Box(modifier = Modifier.fillMaxSize()) {
            when (currentSection) {
                BackupSection.GALLERY -> BackupGalleryScreen(
                    state = state,
                    callbacks = callbacks,
                )
                BackupSection.QUEUE -> BackupQueueScreen(
                    state = state,
                    callbacks = callbacks,
                )
                BackupSection.RULES -> BackupRulesScreen(
                    state = state,
                    callbacks = callbacks,
                )
                BackupSection.DESTINATIONS -> BackupDestinationsScreen(
                    state = state,
                    callbacks = callbacks,
                )
                BackupSection.CONNECTION -> BackupConnectionScreen(
                    auth = state.auth,
                    callbacks = callbacks,
                    gate = state.gate,
                )
                BackupSection.RECOVERY -> BackupRecoveryScreen(
                    state = state,
                    callbacks = callbacks,
                )
            }
        }
    }
}
