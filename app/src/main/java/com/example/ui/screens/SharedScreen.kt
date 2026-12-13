package com.example.ui.screens

import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.ShareExpiryOption
import com.example.model.VaultFormatters
import com.example.model.VaultItem
import com.example.ui.components.EmptyVaultState
import com.example.ui.components.FileThumbnailBox
import com.example.ui.components.GlassCard
import com.example.ui.components.StaggeredEntrance
import com.example.ui.theme.SkyVaultTheme
import com.example.ui.theme.VaultCyan

@Composable
fun SharedScreen(
    sharedItems: List<VaultItem>,
    showThumbnails: Boolean,
    onToggleEnabled: (String, Boolean) -> Unit,
    onChangeExpiry: (String, ShareExpiryOption) -> Unit,
    onRevoke: (String) -> Unit,
    onCopyLink: (String) -> Unit,
    onPreviewItem: (VaultItem) -> Unit,
    onGoToFiles: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = SkyVaultTheme.colors
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    var editExpiryTarget by remember { mutableStateOf<VaultItem?>(null) }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 680.dp)
                .fillMaxSize()
                .padding(horizontal = 16.dp)
                .testTag("shared_screen")
        ) {
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = stringResource(id = R.string.shared_title),
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onBackground
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = stringResource(id = R.string.shared_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = colors.mutedText
            )

            Spacer(modifier = Modifier.height(16.dp))

            if (sharedItems.isEmpty()) {
                EmptyVaultState(
                    title = stringResource(id = R.string.shared_empty_title),
                    subtitle = stringResource(id = R.string.shared_empty_subtitle),
                    actionLabel = "Browse files",
                    onAction = onGoToFiles,
                    modifier = Modifier.weight(1f)
                )
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(bottom = 104.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    itemsIndexed(sharedItems, key = { _, it -> it.id }) { index, item ->
                        val link = item.shareLink ?: return@itemsIndexed
                        val isExpired = link.expiryLabel.equals("Expired", ignoreCase = true)
                        val isLive = link.isEnabled && !isExpired

                        StaggeredEntrance(index = index) {
                            GlassCard(
                                modifier = Modifier.fillMaxWidth(),
                                accentBorder = when {
                                    isExpired -> colors.danger.copy(alpha = 0.45f)
                                    isLive -> VaultCyan.copy(alpha = 0.4f)
                                    else -> null
                                },
                                onClick = { onPreviewItem(item) }
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        FileThumbnailBox(
                                            fileType = item.type,
                                            thumbnailRes = item.thumbnailRes,
                                            localUri = item.localUri,
                                            remoteThumbnailUrl = item.remoteThumbnailUrl,
                                            contentDescription = item.name,
                                            showDataSaverThumbnail = showThumbnails,
                                            modifier = Modifier.size(48.dp),
                                            cornerRadius = 12.dp
                                        )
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
                                            Text(
                                                text = VaultFormatters.formatSize(item.sizeBytes),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = colors.mutedText
                                            )
                                        }
                                        Switch(
                                            checked = link.isEnabled,
                                            onCheckedChange = { onToggleEnabled(item.id, it) },
                                            colors = SwitchDefaults.colors(
                                                checkedThumbColor = Color.White,
                                                checkedTrackColor = VaultCyan
                                            ),
                                            modifier = Modifier.testTag("share_switch_${item.id}")
                                        )
                                    }

                                    // Link URL, Copy, System Share & Revoke Row
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = if (colors.isDark) Color(0xFF0D1426) else Color(0xFFF1F5F9),
                                        border = BorderStroke(1.dp, colors.glassBorder)
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(start = 12.dp, end = 2.dp, top = 2.dp, bottom = 2.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(
                                                imageVector = if (isLive) Icons.Rounded.Link else Icons.Rounded.LinkOff,
                                                contentDescription = null,
                                                tint = if (isLive) VaultCyan else colors.mutedText,
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text(
                                                text = link.url,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = if (isLive) MaterialTheme.colorScheme.onSurface else colors.mutedText,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f)
                                            )
                                            IconButton(
                                                onClick = {
                                                    clipboard.setText(AnnotatedString(link.url))
                                                    onCopyLink(link.url)
                                                }
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Outlined.ContentCopy,
                                                    contentDescription = "Copy share link",
                                                    tint = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                            IconButton(
                                                onClick = {
                                                    val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                                        type = "text/plain"
                                                        putExtra(Intent.EXTRA_SUBJECT, item.name)
                                                        putExtra(Intent.EXTRA_TEXT, "${item.name}\n${link.url}")
                                                    }
                                                    runCatching {
                                                        context.startActivity(Intent.createChooser(sendIntent, "Share ${item.name}"))
                                                    }
                                                }
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Outlined.Share,
                                                    contentDescription = "Share link via apps",
                                                    tint = VaultCyan,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                            IconButton(onClick = { onRevoke(item.id) }) {
                                                Icon(
                                                    imageVector = Icons.Outlined.DeleteOutline,
                                                    contentDescription = "Revoke share link",
                                                    tint = colors.danger,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        }
                                    }

                                    // Interactive Expiry Pill & Views Counter
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        val badgeTint = when {
                                            isExpired -> colors.danger
                                            link.isEnabled -> VaultCyan
                                            else -> colors.mutedText
                                        }
                                        Surface(
                                            shape = CircleShape,
                                            color = if (isLive || isExpired) badgeTint.copy(alpha = 0.14f) else colors.subtleDivider,
                                            modifier = Modifier.clickable { editExpiryTarget = item }
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Schedule,
                                                    contentDescription = "Change link expiry",
                                                    tint = badgeTint,
                                                    modifier = Modifier.size(13.dp)
                                                )
                                                Spacer(modifier = Modifier.width(5.dp))
                                                Text(
                                                    text = when {
                                                        isExpired -> "Expired • Tap to renew"
                                                        link.isEnabled -> "${link.expiryLabel} • Edit"
                                                        else -> "Paused • ${link.expiryLabel}"
                                                    },
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = badgeTint
                                                )
                                            }
                                        }

                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Icon(
                                                imageVector = Icons.Rounded.Visibility,
                                                contentDescription = null,
                                                tint = colors.mutedText,
                                                modifier = Modifier.size(14.dp)
                                            )
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text(
                                                text = "${link.viewsCount} view${if (link.viewsCount == 1) "" else "s"}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = colors.mutedText
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    editExpiryTarget?.let { target ->
        var selectedOption by remember(target.id) {
            mutableStateOf(target.shareLink?.expiryOption ?: ShareExpiryOption.DAYS_7)
        }
        AlertDialog(
            onDismissRequest = { editExpiryTarget = null },
            title = { Text("Update link expiry") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Choose a new expiration window for \"${target.name}\":",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.mutedText
                    )
                    ShareExpiryOption.entries.forEach { option ->
                        val chosen = option == selectedOption
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (chosen) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f) else Color.Transparent,
                            border = BorderStroke(
                                1.dp,
                                if (chosen) MaterialTheme.colorScheme.primary else colors.glassBorder
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { selectedOption = option }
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
                        onChangeExpiry(target.id, selectedOption)
                        editExpiryTarget = null
                    }
                ) {
                    Text("Save Expiry")
                }
            },
            dismissButton = {
                TextButton(onClick = { editExpiryTarget = null }) { Text("Cancel") }
            }
        )
    }
}
