package com.fcg.app.ui.onboarding

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import com.fcg.app.ui.designsystem.FcgDimens
import com.fcg.app.ui.designsystem.FcgIcons
import com.fcg.app.ui.designsystem.FcgTheme

/**
 * S-00/S-01 onboarding: explains local-first FCG, optional Telegram backup, and contextual media
 * access without requesting any permission automatically. "Continue with Local Gallery" is always
 * available and never implies a backup has started.
 */
@Composable
fun OnboardingScreen(onContinueWithLocalGallery: () -> Unit) {
    val colors = FcgTheme.colors
    var page by rememberSaveable { mutableIntStateOf(0) }
    BackHandler(enabled = page > 0) { page = 0 }

    BoxWithConstraints(Modifier.fillMaxSize().background(colors.background)) {
        val expanded = maxWidth >= 600.dp
        val horizontal = if (expanded) FcgDimens.screenPaddingExpanded else FcgDimens.screenPaddingCompact
        Scaffold(containerColor = colors.background) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .navigationBarsPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = horizontal, vertical = FcgDimens.lg),
                verticalArrangement = Arrangement.spacedBy(FcgDimens.md),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(FcgDimens.sm),
                ) {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .background(colors.primaryContainer, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = FcgIcons.PhotoLibrary,
                            contentDescription = null,
                            tint = colors.onPrimaryContainer,
                            modifier = Modifier.size(FcgDimens.iconSize),
                        )
                    }
                    Column {
                        Text(
                            text = "Free Cloud Gallery",
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.onSurface,
                        )
                        Text(
                            text = "Local first. Telegram optional.",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceMuted,
                        )
                    }
                }

                Spacer(Modifier.height(FcgDimens.xs))
                Text(
                    text = if (page == 0) "Your local gallery, under your control" else "Access your photos and videos",
                    style = MaterialTheme.typography.displayLarge,
                    color = colors.onSurface,
                    modifier = Modifier.semantics { heading() },
                )

                if (page == 0) {
                    Text(
                        text = "Browse the photos, videos and files already on this device. The Local Gallery works offline and does not need a Telegram account.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = colors.onSurfaceMuted,
                    )
                    InfoRow(
                        icon = FcgIcons.PhotoLibrary,
                        title = "Local Gallery stays local",
                        body = "Your media stays in Android's media storage. FCG reads it only to show it here and never uploads anything by itself.",
                    )
                    InfoRow(
                        icon = FcgIcons.CloudUpload,
                        title = "Telegram backup is optional",
                        body = "Nothing is backed up when you install FCG or allow access. A separate, explicit setup is required before any upload.",
                    )
                    InfoRow(
                        icon = FcgIcons.VisibilityOff,
                        title = "Hiding and deleting are separate",
                        body = "Hiding only removes an item from this view. Deleting a local copy never deletes a Telegram backup, and the reverse is also true.",
                    )
                    Spacer(Modifier.height(FcgDimens.md))
                    Text(
                        text = "Step 1 of 2",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceMuted,
                    )
                    Button(
                        onClick = { page = 1 },
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                    ) {
                        Text("Continue")
                    }
                } else {
                    Text(
                        text = "Android controls access to the media on this device. You can allow full access, selected photos only, or skip for now and still use FCG.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = colors.onSurfaceMuted,
                    )
                    InfoRow(
                        icon = FcgIcons.Image,
                        title = "Photos and videos",
                        body = "FCG asks for read access to show your local library. It does not modify or upload files when you grant access.",
                    )
                    InfoRow(
                        icon = FcgIcons.Lock,
                        title = "You stay in control",
                        body = "On Android 14 and later you can share only selected photos and videos with FCG, then change that selection later.",
                    )
                    InfoRow(
                        icon = FcgIcons.Info,
                        title = "No backup starts here",
                        body = "Telegram backup is not configured in this build. You can explore the Local Gallery without connecting anything.",
                    )
                    Spacer(Modifier.height(FcgDimens.md))
                    Text(
                        text = "Step 2 of 2",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceMuted,
                    )
                    Button(
                        onClick = onContinueWithLocalGallery,
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                    ) {
                        Text("Continue with Local Gallery")
                    }
                    TextButton(
                        onClick = { page = 0 },
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                    ) {
                        Text("Back")
                    }
                    Text(
                        text = "You can choose to grant media access on the next screen, or skip and browse later.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceMuted,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Composable
private fun InfoRow(icon: ImageVector, title: String, body: String) {
    val colors = FcgTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = FcgDimens.xxs),
        horizontalArrangement = Arrangement.spacedBy(FcgDimens.sm),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .background(colors.surfaceContainer, MaterialTheme.shapes.medium),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = colors.primary,
                modifier = Modifier.size(FcgDimens.iconSize),
            )
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = colors.onSurface,
            )
            Text(
                text = body,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceMuted,
            )
        }
    }
}
