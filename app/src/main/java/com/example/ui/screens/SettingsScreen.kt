package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.BrightnessAuto
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.DataSaverOn
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.VaultCacheManager
import com.example.model.VaultFormatters
import com.example.ui.components.GlassCard
import com.example.ui.theme.SkyVaultTheme
import com.example.ui.theme.ThemeMode
import com.example.ui.theme.VaultCyan
import com.example.ui.theme.VaultIndigo
import com.example.viewmodel.SkyVaultUiState

@Composable
fun SettingsScreen(
    state: SkyVaultUiState,
    effectiveReduceMotion: Boolean,
    onSelectThemeMode: (ThemeMode) -> Unit,
    onToggleReduceMotion: (Boolean) -> Unit,
    onToggleDataSaver: (Boolean) -> Unit,
    onOpenCloudAccount: () -> Unit,
    onClearCache: () -> Unit,
    onMoveInternalFilesToCloud: () -> Unit,
    onOpenTrash: () -> Unit,
    onSignOut: () -> Unit,
    onOpenSecurityCenter: () -> Unit = {},
    onOpenSmartInsights: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val colors = SkyVaultTheme.colors
    val summary = state.storageSummary
    val migration = state.migrationProgress
    val connectedCount = state.cloudAccounts.values.count { it.enabled && it.isComplete }
    val cacheUsageFraction = (state.localCacheBytes.toFloat() / VaultCacheManager.MAX_CACHE_BYTES.toFloat())
        .coerceIn(0f, 1f)

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .widthIn(max = 680.dp)
                .fillMaxSize()
                .testTag("settings_screen"),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 104.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item(key = "settings_header") {
                Text(
                    text = stringResource(id = R.string.settings_title),
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground
                )
            }

            // Zero-Knowledge Vault Status Card
            item(key = "settings_profile") {
                GlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    cornerRadius = 20.dp,
                    accentBorder = com.example.ui.theme.VaultGold.copy(alpha = 0.45f),
                    onClick = onOpenSecurityCenter
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(18.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        com.example.ui.components.SkyVaultBrandEmblem(
                            modifier = Modifier.size(56.dp),
                            cornerRadius = 16.dp
                        )
                        Spacer(modifier = Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Zero-Knowledge Vault",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Key ID: ${state.keyFingerprint ?: "Active"} • AES-256-GCM",
                                style = MaterialTheme.typography.bodySmall,
                                color = com.example.ui.theme.VaultGold
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Surface(
                                shape = CircleShape,
                                color = colors.success.copy(alpha = 0.14f),
                                border = BorderStroke(1.dp, colors.success.copy(alpha = 0.35f))
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.VerifiedUser,
                                        contentDescription = null,
                                        tint = colors.success,
                                        modifier = Modifier.size(13.dp)
                                    )
                                    Spacer(modifier = Modifier.width(5.dp))
                                    Text(
                                        text = "${VaultFormatters.formatGbNumber(summary.usedBytes)} / ${VaultFormatters.formatGbNumber(summary.limitBytes)} GB safe pool",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.success
                                    )
                                }
                            }
                        }
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                            contentDescription = "Open Security Center",
                            tint = colors.mutedText
                        )
                    }
                }
            }

            // Smart Auto-Organizer Shortcut
            item(key = "settings_smart_organizer") {
                GlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onOpenSmartInsights
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(com.example.ui.theme.VaultGold.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Storage,
                                contentDescription = null,
                                tint = com.example.ui.theme.VaultGold,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Smart Auto-Organizer",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "${state.unorganizedFilesCount} unsorted • ${state.insightReport.duplicates.size} duplicate group(s)",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.mutedText
                            )
                        }
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                            contentDescription = "Open Smart Auto-Organizer",
                            tint = colors.mutedText
                        )
                    }
                }
            }

            // Multi-Cloud Pool (Oracle 19 GB + B2 9.5 GB + R2 9.5 GB)
            item(key = "settings_cloud_account") {
                GlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    accentBorder = if (connectedCount > 0) colors.success.copy(alpha = 0.4f) else VaultCyan.copy(alpha = 0.35f),
                    onClick = onOpenCloudAccount
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp)
                            .testTag("settings_cloud_account_row"),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(
                                    (if (connectedCount > 0) colors.success else VaultCyan).copy(alpha = 0.16f)
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CloudSync,
                                contentDescription = null,
                                tint = if (connectedCount > 0) colors.success else VaultCyan,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = stringResource(id = R.string.settings_cloud_account_title),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Surface(
                                    shape = CircleShape,
                                    color = (if (connectedCount > 0) colors.success else colors.warning).copy(alpha = 0.16f)
                                ) {
                                    Text(
                                        text = if (connectedCount > 0) "$connectedCount/3 Active" else "Local Mode",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (connectedCount > 0) colors.success else colors.warning,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(3.dp))
                            Text(
                                text = if (connectedCount > 0) {
                                    state.cloudAccounts.values.filter { it.enabled }.joinToString(" • ") { it.provider.shortName }
                                } else {
                                    stringResource(id = R.string.settings_cloud_account_subtitle)
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.mutedText
                            )
                        }
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                            contentDescription = "Open Multi-Cloud Pool settings",
                            tint = colors.mutedText
                        )
                    }
                }
            }

            // Local Cache (Strict 200 MB LRU Cap) + Clear Cache Button
            item(key = "settings_cache") {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Rounded.Storage,
                                    contentDescription = null,
                                    tint = VaultCyan,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = stringResource(id = R.string.settings_clear_cache_title),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            Text(
                                text = "${VaultFormatters.formatSize(state.localCacheBytes)} / 200 MB",
                                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                color = VaultCyan
                            )
                        }
                        LinearProgressIndicator(
                            progress = { cacheUsageFraction },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(CircleShape),
                            color = VaultCyan,
                            trackColor = VaultCyan.copy(alpha = 0.16f)
                        )
                        Text(
                            text = "Preview, PDF, and media caches automatically evict oldest files above 200 MB.",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.mutedText
                        )
                        OutlinedButton(
                            onClick = onClearCache,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, VaultCyan.copy(alpha = 0.5f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("settings_clear_cache_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CleaningServices,
                                contentDescription = null,
                                tint = VaultCyan,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "${stringResource(id = R.string.settings_clear_cache_cta)} (${VaultFormatters.formatSize(state.localCacheBytes)})",
                                color = VaultCyan
                            )
                        }
                    }
                }
            }

            // Migrate Legacy App Internal Vault Files ("Move to cloud")
            item(key = "settings_move_to_cloud") {
                val hasInternalFiles = state.internalVaultFilesCount > 0
                GlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    accentBorder = if (hasInternalFiles) VaultIndigo.copy(alpha = 0.45f) else null
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Rounded.CloudUpload,
                                    contentDescription = null,
                                    tint = VaultIndigo,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = stringResource(id = R.string.settings_move_to_cloud_title),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            Surface(
                                shape = CircleShape,
                                color = (if (hasInternalFiles) colors.warning else colors.success).copy(alpha = 0.16f)
                            ) {
                                Text(
                                    text = if (hasInternalFiles) {
                                        "${state.internalVaultFilesCount} file${if (state.internalVaultFilesCount == 1) "" else "s"} (${VaultFormatters.formatSize(state.internalVaultTotalBytes)})"
                                    } else {
                                        "All clear"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (hasInternalFiles) colors.warning else colors.success,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                                )
                            }
                        }

                        Text(
                            text = if (hasInternalFiles) {
                                "Upload your on-device encrypted blobs to your multi-cloud pool (Oracle / B2 / R2). Every blob is HEAD-verified before removing the local copy. Gallery, DCIM, and Downloads are never touched."
                            } else {
                                "All encrypted files are synced in your multi-cloud pool. New uploads encrypt locally before routing automatically."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.mutedText
                        )

                        if (migration.isRunning) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = "Uploading ${migration.completedFiles + 1}/${migration.totalFiles}: ${migration.currentFileName}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = VaultCyan
                                )
                                LinearProgressIndicator(
                                    progress = { migration.currentFileProgress },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(6.dp)
                                        .clip(CircleShape),
                                    color = VaultIndigo,
                                    trackColor = VaultIndigo.copy(alpha = 0.2f)
                                )
                            }
                        } else if (!migration.lastSummary.isNullOrBlank()) {
                            Text(
                                text = migration.lastSummary,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (migration.failedCount > 0) colors.warning else colors.success
                            )
                        }

                        if (hasInternalFiles) {
                            Button(
                                onClick = onMoveInternalFilesToCloud,
                                enabled = !migration.isRunning && state.isB2Connected,
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = VaultIndigo),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("settings_move_to_cloud_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.CloudUpload,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = if (!state.isB2Connected) {
                                        "Connect Oracle / B2 / R2 first"
                                    } else if (migration.isRunning) {
                                        "Uploading encrypted blobs…"
                                    } else {
                                        "${stringResource(id = R.string.settings_move_to_cloud_cta)} (${state.internalVaultFilesCount})"
                                    },
                                    color = Color.White
                                )
                            }
                        }
                    }
                }
            }

            // Appearance Theme Selector
            item(key = "settings_appearance") {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = stringResource(id = R.string.settings_appearance),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            ThemeModeOptionChip(
                                label = "Dark",
                                icon = Icons.Rounded.DarkMode,
                                selected = state.themeMode == ThemeMode.DARK,
                                onClick = { onSelectThemeMode(ThemeMode.DARK) },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("theme_mode_dark")
                            )
                            ThemeModeOptionChip(
                                label = "Light",
                                icon = Icons.Rounded.LightMode,
                                selected = state.themeMode == ThemeMode.LIGHT,
                                onClick = { onSelectThemeMode(ThemeMode.LIGHT) },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("theme_mode_light")
                            )
                            ThemeModeOptionChip(
                                label = "System",
                                icon = Icons.Rounded.BrightnessAuto,
                                selected = state.themeMode == ThemeMode.SYSTEM,
                                onClick = { onSelectThemeMode(ThemeMode.SYSTEM) },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("theme_mode_system")
                            )
                        }
                    }
                }
            }

            // Accessibility & Bandwidth
            item(key = "settings_preferences") {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        SettingsToggleRow(
                            icon = Icons.Rounded.AccessibilityNew,
                            title = stringResource(id = R.string.settings_reduce_motion),
                            subtitle = stringResource(id = R.string.settings_reduce_motion_desc),
                            checked = effectiveReduceMotion,
                            onCheckedChange = onToggleReduceMotion,
                            switchTag = "reduce_motion_switch"
                        )
                        HorizontalDivider(color = colors.subtleDivider, modifier = Modifier.padding(horizontal = 16.dp))
                        SettingsToggleRow(
                            icon = Icons.Rounded.DataSaverOn,
                            title = stringResource(id = R.string.settings_data_saver),
                            subtitle = stringResource(id = R.string.settings_data_saver_desc),
                            checked = state.dataSaverThumbnails,
                            onCheckedChange = onToggleDataSaver,
                            switchTag = "data_saver_switch"
                        )
                    }
                }
            }

            // Vault & Trash
            item(key = "settings_vault") {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(onClick = onOpenTrash)
                                .padding(horizontal = 16.dp, vertical = 14.dp)
                                .testTag("settings_open_trash"),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.DeleteOutline,
                                contentDescription = null,
                                tint = colors.danger,
                                modifier = Modifier.size(22.dp)
                            )
                            Spacer(modifier = Modifier.width(14.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(id = R.string.trash_title),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "${state.trashedItems.size} item${if (state.trashedItems.size == 1) "" else "s"} • Auto-emptied after 30 days",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.mutedText
                                )
                            }
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                contentDescription = null,
                                tint = colors.mutedText
                            )
                        }

                        HorizontalDivider(color = colors.subtleDivider, modifier = Modifier.padding(horizontal = 16.dp))

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(onClick = onOpenSecurityCenter)
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Security,
                                contentDescription = null,
                                tint = com.example.ui.theme.VaultGold,
                                modifier = Modifier.size(22.dp)
                            )
                            Spacer(modifier = Modifier.width(14.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Zero-Knowledge Security Center",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "AES-256-GCM chunks • Opaque UUID blobs • FLAG_SECURE • Auto-lock",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.mutedText
                                )
                            }
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                contentDescription = null,
                                tint = colors.mutedText
                            )
                        }

                        HorizontalDivider(color = colors.subtleDivider, modifier = Modifier.padding(horizontal = 16.dp))

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CloudDone,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(22.dp)
                            )
                            Spacer(modifier = Modifier.width(14.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Safe Free Pool Quota",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "${VaultFormatters.formatGbNumber(summary.usedBytes)} GB used of ${VaultFormatters.formatGbNumber(summary.limitBytes)} GB safe cap",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.mutedText
                                )
                            }
                        }
                    }
                }
            }

            // Lock Vault
            item(key = "settings_sign_out") {
                OutlinedButton(
                    onClick = onSignOut,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, colors.danger.copy(alpha = 0.55f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .testTag("settings_sign_out_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.Logout,
                        contentDescription = null,
                        tint = colors.danger,
                        modifier = Modifier.size(19.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(id = R.string.settings_sign_out),
                        color = colors.danger,
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }
        }
    }
}

@Composable
private fun ThemeModeOptionChip(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = SkyVaultTheme.colors
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f) else Color.Transparent,
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) MaterialTheme.colorScheme.primary else colors.glassBorder
        ),
        modifier = modifier
            .height(56.dp)
            .clickable(onClick = onClick)
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (selected) MaterialTheme.colorScheme.primary else colors.mutedText,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = if (selected) MaterialTheme.colorScheme.primary else colors.mutedText
            )
        }
    }
}

@Composable
private fun SettingsToggleRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    switchTag: String
) {
    val colors = SkyVaultTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(22.dp)
        )
        Spacer(modifier = Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = colors.mutedText
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = MaterialTheme.colorScheme.primary
            ),
            modifier = Modifier.testTag(switchTag)
        )
    }
}
