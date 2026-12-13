package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.DeleteForever
import androidx.compose.material.icons.rounded.AutoDelete
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.VaultFormatters
import com.example.model.VaultItem
import com.example.ui.components.EmptyVaultState
import com.example.ui.components.FileThumbnailBox
import com.example.ui.components.GlassCard
import com.example.ui.components.StaggeredEntrance
import com.example.ui.theme.SkyVaultTheme

@Composable
fun TrashScreen(
    trashedItems: List<VaultItem>,
    showThumbnails: Boolean,
    onBack: () -> Unit,
    onRestore: (String) -> Unit,
    onDeleteForever: (String) -> Unit,
    onEmptyTrash: () -> Unit
) {
    BackHandler { onBack() }

    val colors = SkyVaultTheme.colors
    var confirmEmptyTrash by remember { mutableStateOf(false) }
    var confirmPermanentItem by remember { mutableStateOf<VaultItem?>(null) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 680.dp)
                .fillMaxSize()
                .padding(horizontal = 16.dp)
                .testTag("trash_screen")
        ) {
            // Top bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("trash_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back",
                            tint = MaterialTheme.colorScheme.onBackground
                        )
                    }
                    Text(
                        text = stringResource(id = R.string.trash_title),
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                }

                if (trashedItems.isNotEmpty()) {
                    TextButton(
                        onClick = { confirmEmptyTrash = true },
                        modifier = Modifier.testTag("trash_empty_all_button")
                    ) {
                        Text(
                            text = stringResource(id = R.string.trash_empty_action),
                            color = colors.danger
                        )
                    }
                }
            }

            // 30-day Retention Info Banner
            val totalTrashedBytes = remember(trashedItems) {
                trashedItems.filter { !it.isFolder }.sumOf { it.sizeBytes }
            }
            GlassCard(
                modifier = Modifier.fillMaxWidth(),
                accentBorder = colors.warning.copy(alpha = 0.45f)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoDelete,
                        contentDescription = null,
                        tint = colors.warning,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(id = R.string.trash_retention_banner),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        if (trashedItems.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = "${trashedItems.size} item${if (trashedItems.size == 1) "" else "s"} • ${VaultFormatters.formatSize(totalTrashedBytes)} reclaimable",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.warning
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            if (trashedItems.isEmpty()) {
                EmptyVaultState(
                    title = stringResource(id = R.string.trash_empty_title),
                    subtitle = stringResource(id = R.string.trash_empty_subtitle),
                    modifier = Modifier.weight(1f)
                )
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(bottom = 28.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    itemsIndexed(trashedItems, key = { _, it -> it.id }) { index, item ->
                        StaggeredEntrance(index = index) {
                            GlassCard(modifier = Modifier.fillMaxWidth()) {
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
                                            Spacer(modifier = Modifier.height(3.dp))
                                            Text(
                                                text = if (item.isFolder) {
                                                    "Folder • Restores with nested files"
                                                } else {
                                                    "${VaultFormatters.formatSize(item.sizeBytes)} • ${item.b2VersionsCount} B2 version${if (item.b2VersionsCount > 1) "s" else ""}"
                                                },
                                                style = MaterialTheme.typography.bodySmall,
                                                color = colors.mutedText
                                            )
                                        }
                                        val urgent = item.trashedDaysLeft <= 5
                                        Surface(
                                            shape = CircleShape,
                                            color = (if (urgent) colors.danger else colors.warning).copy(alpha = 0.16f)
                                        ) {
                                            Text(
                                                text = if (item.trashedDaysLeft <= 0) "Expiring now" else "${item.trashedDaysLeft}d left",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = if (urgent) colors.danger else colors.warning,
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                            )
                                        }
                                    }

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        OutlinedButton(
                                            onClick = { onRestore(item.id) },
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(48.dp)
                                        ) {
                                            Icon(Icons.Rounded.Restore, contentDescription = null, modifier = Modifier.size(18.dp))
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text("Restore")
                                        }
                                        Button(
                                            onClick = { confirmPermanentItem = item },
                                            shape = RoundedCornerShape(12.dp),
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = colors.danger.copy(alpha = 0.18f),
                                                contentColor = colors.danger
                                            ),
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(48.dp)
                                        ) {
                                            Icon(Icons.Outlined.DeleteForever, contentDescription = null, modifier = Modifier.size(18.dp))
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text("Delete Forever")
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

    if (confirmEmptyTrash) {
        AlertDialog(
            onDismissRequest = { confirmEmptyTrash = false },
            title = { Text("Empty Trash permanently?") },
            text = {
                Text("This permanently deletes all ${trashedItems.size} items and purges every historical file version from Backblaze B2. This cannot be undone.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        onEmptyTrash()
                        confirmEmptyTrash = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = colors.danger, contentColor = Color.White)
                ) {
                    Text("Empty Trash")
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmEmptyTrash = false }) { Text("Cancel") }
            }
        )
    }

    confirmPermanentItem?.let { target ->
        AlertDialog(
            onDismissRequest = { confirmPermanentItem = null },
            title = { Text("Delete permanently?") },
            text = {
                Text("\"${target.name}\" and all ${target.b2VersionsCount} stored B2 version(s) will be permanently removed.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteForever(target.id)
                        confirmPermanentItem = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = colors.danger, contentColor = Color.White)
                ) {
                    Text("Delete Forever")
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmPermanentItem = null }) { Text("Cancel") }
            }
        )
    }
}
