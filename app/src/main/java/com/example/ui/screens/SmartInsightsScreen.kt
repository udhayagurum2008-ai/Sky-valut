package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.FolderSpecial
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.model.VaultFormatters
import com.example.model.VaultItem
import com.example.organizer.VaultInsightReport
import com.example.ui.components.GlassCard
import com.example.ui.theme.SkyVaultTheme
import com.example.ui.theme.VaultCyan
import com.example.ui.theme.VaultGold
import com.example.ui.theme.VaultIndigo

@Composable
fun SmartInsightsScreen(
    report: VaultInsightReport,
    unorganizedCount: Int,
    onBack: () -> Unit,
    onAutoOrganizeNow: () -> Unit,
    onTrashDuplicates: (Set<String>) -> Unit,
    onOpenItem: (VaultItem) -> Unit
) {
    BackHandler { onBack() }
    val colors = SkyVaultTheme.colors

    Box(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .widthIn(max = 680.dp)
                .fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item(key = "header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back",
                            tint = MaterialTheme.colorScheme.onBackground
                        )
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Smart Auto-Organizer",
                            style = MaterialTheme.typography.headlineSmall,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            text = "100% on-device sorting • Zero cloud scanning",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.mutedText
                        )
                    }
                }
            }

            item(key = "organize_cta") {
                GlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    cornerRadius = 20.dp,
                    accentBorder = VaultGold.copy(alpha = 0.45f)
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(VaultGold.copy(alpha = 0.16f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = VaultGold)
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (unorganizedCount > 0) {
                                        "$unorganizedCount file${if (unorganizedCount == 1) "" else "s"} ready to organize"
                                    } else {
                                        "Your vault is neatly organized"
                                    },
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "Sorts into IDs & Official Docs, Bills & Receipts, Scans, Work & Study, and Photos/YYYY-MM without re-uploading.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.mutedText
                                )
                            }
                        }
                        if (unorganizedCount > 0) {
                            Button(
                                onClick = onAutoOrganizeNow,
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = VaultIndigo),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                            ) {
                                Icon(Icons.Rounded.FolderSpecial, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Organize Vault Automatically", color = Color.White)
                            }
                        } else {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = colors.success, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("All files are sorted inside Smart Folders.", style = MaterialTheme.typography.labelMedium, color = colors.success)
                            }
                        }
                    }
                }
            }

            item(key = "categories_header") {
                Text(
                    text = "Smart Category Breakdown",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onBackground
                )
            }

            val sortedCats = report.categoryCounts.entries.sortedByDescending { report.categoryBytes[it.key] ?: 0L }
            if (sortedCats.isEmpty()) {
                item(key = "cats_empty") {
                    GlassCard(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = "Upload files and SkyVault will classify them neatly right here.",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.mutedText,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                }
            } else {
                items(sortedCats, key = { it.key.name }) { (cat, count) ->
                    val bytes = report.categoryBytes[cat] ?: 0L
                    GlassCard(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(cat.displayName, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
                                Text("$count encrypted file${if (count == 1) "" else "s"}", style = MaterialTheme.typography.bodySmall, color = colors.mutedText)
                            }
                            Surface(
                                shape = CircleShape,
                                color = VaultCyan.copy(alpha = 0.14f)
                            ) {
                                Text(
                                    text = VaultFormatters.formatSize(bytes),
                                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                    color = VaultCyan,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                }
            }

            item(key = "dupes_header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Duplicate Finder (SHA-256)",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    if (report.totalDuplicateBytes > 0L) {
                        Text(
                            text = "${VaultFormatters.formatSize(report.totalDuplicateBytes)} saveable",
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.warning
                        )
                    }
                }
            }

            if (report.duplicates.isEmpty()) {
                item(key = "dupes_empty") {
                    GlassCard(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = colors.success)
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                "No exact duplicate files detected — your free pool is clean!",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            } else {
                items(report.duplicates, key = { it.sha256 }) { group ->
                    val extraIds = group.items.drop(1).map { it.id }.toSet()
                    GlassCard(
                        modifier = Modifier.fillMaxWidth(),
                        accentBorder = colors.warning.copy(alpha = 0.4f)
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.ContentCopy, contentDescription = null, tint = colors.warning, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "${group.items.size} exact copies • Save ${VaultFormatters.formatSize(group.reclaimableBytes)}",
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            group.items.forEachIndexed { idx, item ->
                                Text(
                                    text = if (idx == 0) "Keep: ${item.name}" else "Duplicate: ${item.name} (${VaultFormatters.formatSize(item.sizeBytes)})",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (idx == 0) colors.success else colors.mutedText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            OutlinedButton(
                                onClick = { onTrashDuplicates(extraIds) },
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, colors.warning.copy(alpha = 0.5f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Rounded.DeleteOutline, contentDescription = null, tint = colors.warning, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Move ${extraIds.size} duplicate${if (extraIds.size == 1) "" else "s"} to Trash", color = colors.warning)
                            }
                        }
                    }
                }
            }

            if (report.largeFiles.isNotEmpty()) {
                item(key = "large_header") {
                    Text(
                        text = "Large Files (>25 MB)",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                }
                items(report.largeFiles.take(10), key = { "lg_${it.id}" }) { file ->
                    GlassCard(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { onOpenItem(file) }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Rounded.Storage, contentDescription = null, tint = VaultIndigo)
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(file.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(file.cloudProvider.shortName, style = MaterialTheme.typography.bodySmall, color = colors.mutedText)
                            }
                            Text(
                                VaultFormatters.formatSize(file.sizeBytes),
                                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                color = VaultCyan
                            )
                        }
                    }
                }
            }
        }
    }
}
