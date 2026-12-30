package com.example.ui.screens

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.StorageSummary
import com.example.model.UploadStatus
import com.example.model.UploadTransfer
import com.example.model.VaultFormatters
import com.example.ui.components.GlassCard
import com.example.ui.components.SuccessTickBadge
import com.example.ui.components.fileTypeColor
import com.example.ui.theme.SkyVaultTheme
import com.example.ui.theme.VaultCyan
import com.example.ui.theme.VaultIndigo

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UploadBottomSheet(
    transfers: List<UploadTransfer>,
    storageSummary: StorageSummary,
    isB2ServerConnected: Boolean,
    onDismiss: () -> Unit,
    onEnqueuePickedFile: (fileName: String, mimeType: String, sizeBytes: Long, localUri: String?) -> Unit,
    onPause: (String) -> Unit,
    onResumeOrRetry: (String) -> Unit,
    onCancel: (String) -> Unit,
    onBeforeSystemPicker: () -> Unit = {}
) {
    val context = LocalContext.current
    val colors = SkyVaultTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 15)
    ) { uris ->
        uris.forEach { uri ->
            val meta = resolveUriMetadata(context, uri)
            onEnqueuePickedFile(meta.name, meta.mimeType, meta.sizeBytes, uri.toString())
        }
    }

    val documentPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        uris.forEach { uri ->
            val meta = resolveUriMetadata(context, uri)
            onEnqueuePickedFile(meta.name, meta.mimeType, meta.sizeBytes, uri.toString())
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        modifier = Modifier.testTag("upload_bottom_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(id = R.string.upload_sheet_title),
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "${VaultFormatters.formatGbNumber(storageSummary.usedBytes)} / ${VaultFormatters.formatGbNumber(storageSummary.limitBytes)} GB safe pool • AES-256-GCM",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.mutedText
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = "Close upload sheet")
                }
            }

            // Live Zero-Knowledge & Multi-Cloud Pool Status Banner
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = if (isB2ServerConnected) colors.success.copy(alpha = 0.14f) else VaultCyan.copy(alpha = 0.12f),
                border = BorderStroke(
                    1.dp,
                    if (isB2ServerConnected) colors.success.copy(alpha = 0.35f) else VaultCyan.copy(alpha = 0.38f)
                )
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = if (isB2ServerConnected) Icons.Rounded.CloudDone else Icons.Rounded.Info,
                        contentDescription = null,
                        tint = if (isB2ServerConnected) colors.success else VaultCyan,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = if (isB2ServerConnected) {
                            "Files are encrypted locally (AES-256-GCM) & auto-organized before routing to your multi-cloud pool."
                        } else {
                            "Encrypted locally on-device (AES-256-GCM). Connect Oracle / B2 / R2 in Settings anytime to sync to cloud."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                UploadSourceTile(
                    icon = Icons.Rounded.PhotoLibrary,
                    label = stringResource(id = R.string.upload_pick_photos),
                    accent = colors.photoAccent,
                    onClick = {
                        onBeforeSystemPicker()
                        photoPickerLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                        )
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("upload_pick_photos_button")
                )
                UploadSourceTile(
                    icon = Icons.AutoMirrored.Rounded.InsertDriveFile,
                    label = stringResource(id = R.string.upload_pick_files),
                    accent = VaultIndigo,
                    onClick = {
                        onBeforeSystemPicker()
                        documentPickerLauncher.launch(arrayOf("*/*"))
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("upload_pick_files_button")
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(id = R.string.upload_queue_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "${transfers.size} transfer${if (transfers.size == 1) "" else "s"}",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.mutedText
                )
            }

            if (transfers.isEmpty()) {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CloudUpload,
                            contentDescription = null,
                            tint = colors.mutedText
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = "Select photos, videos, audio, or PDFs to upload",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.mutedText
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(transfers, key = { it.id }) { tx ->
                        TransferRowCard(
                            transfer = tx,
                            onPause = { onPause(tx.id) },
                            onResumeOrRetry = { onResumeOrRetry(tx.id) },
                            onCancel = { onCancel(tx.id) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun UploadSourceTile(
    icon: ImageVector,
    label: String,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    GlassCard(
        modifier = modifier,
        cornerRadius = 16.dp,
        accentBorder = accent.copy(alpha = 0.35f),
        onClick = onClick
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 16.dp, horizontal = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(accent.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = accent,
                    modifier = Modifier.size(24.dp)
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun TransferRowCard(
    transfer: UploadTransfer,
    onPause: () -> Unit,
    onResumeOrRetry: () -> Unit,
    onCancel: () -> Unit
) {
    val colors = SkyVaultTheme.colors
    val reduceMotion = SkyVaultTheme.reduceMotion
    val accent = fileTypeColor(transfer.fileType)
    val animatedProgress by animateFloatAsState(
        targetValue = transfer.progress,
        animationSpec = tween(durationMillis = if (reduceMotion) 0 else 280),
        label = "upload_progress"
    )

    GlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 16.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = transfer.fileName,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (transfer.isMultipart) {
                            Spacer(modifier = Modifier.width(6.dp))
                            Surface(
                                shape = CircleShape,
                                color = VaultCyan.copy(alpha = 0.16f),
                                border = BorderStroke(1.dp, VaultCyan.copy(alpha = 0.35f))
                            ) {
                                Text(
                                    text = "Part ${transfer.currentPart}/${transfer.totalParts}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = VaultCyan,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(3.dp))

                    val subtitle = when (transfer.status) {
                        UploadStatus.UPLOADING -> {
                            val pct = (transfer.progress * 100).toInt()
                            val providerSuffix = if (transfer.targetProviderLabel.isNotBlank()) " • ${transfer.targetProviderLabel}" else ""
                            val speedSuffix = if (transfer.speedBytesPerSec > 0L) " • ${VaultFormatters.formatSpeed(transfer.speedBytesPerSec)}" else ""
                            "${transfer.phaseLabel} $pct%$providerSuffix$speedSuffix"
                        }
                        UploadStatus.PAUSED -> "Paused • ${VaultFormatters.formatSize(transfer.uploadedBytes)} of ${VaultFormatters.formatSize(transfer.totalBytes)}"
                        UploadStatus.FAILED -> transfer.errorMessage ?: "Upload failed • Tap retry"
                        UploadStatus.COMPLETED -> "Encrypted & verified • ${VaultFormatters.formatSize(transfer.totalBytes)}${if (transfer.targetProviderLabel.isNotBlank()) " (${transfer.targetProviderLabel})" else ""}"
                    }
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                        color = if (transfer.status == UploadStatus.FAILED) colors.danger else colors.mutedText
                    )
                }

                Spacer(modifier = Modifier.width(8.dp))

                when (transfer.status) {
                    UploadStatus.COMPLETED -> {
                        SuccessTickBadge(size = 32.dp)
                    }
                    UploadStatus.UPLOADING -> {
                        IconButton(onClick = onPause, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.Rounded.Pause, contentDescription = "Pause upload")
                        }
                        IconButton(onClick = onCancel, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.Rounded.Close, contentDescription = "Cancel upload", tint = colors.mutedText)
                        }
                    }
                    UploadStatus.PAUSED -> {
                        IconButton(onClick = onResumeOrRetry, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = "Resume upload", tint = MaterialTheme.colorScheme.primary)
                        }
                        IconButton(onClick = onCancel, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.Rounded.Close, contentDescription = "Cancel upload", tint = colors.mutedText)
                        }
                    }
                    UploadStatus.FAILED -> {
                        IconButton(onClick = onResumeOrRetry, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.Rounded.Refresh, contentDescription = "Retry upload", tint = colors.warning)
                        }
                        IconButton(onClick = onCancel, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.Rounded.Close, contentDescription = "Remove upload", tint = colors.mutedText)
                        }
                    }
                }
            }

            if (transfer.status != UploadStatus.COMPLETED) {
                LinearProgressIndicator(
                    progress = { animatedProgress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(CircleShape),
                    color = if (transfer.status == UploadStatus.PAUSED) colors.warning else accent,
                    trackColor = accent.copy(alpha = 0.16f)
                )
            }
        }
    }
}

private data class PickedFileMeta(val name: String, val mimeType: String, val sizeBytes: Long)

private fun resolveUriMetadata(context: Context, uri: Uri): PickedFileMeta {
    var displayName = "Vault_Upload_${System.currentTimeMillis() % 10000}"
    var size = 0L
    val mimeType = context.contentResolver.getType(uri) ?: "application/octet-stream"
    runCatching {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameIndex >= 0 && !cursor.isNull(nameIndex)) {
                    cursor.getString(nameIndex)?.takeIf { it.isNotBlank() }?.let { displayName = it }
                }
                if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) {
                    val s = cursor.getLong(sizeIndex)
                    if (s >= 0L) size = s
                }
            }
        }
    }
    return PickedFileMeta(displayName, mimeType, size)
}
