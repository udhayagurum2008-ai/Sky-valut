package com.example.ui.screens

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.FileFilter
import com.example.model.StorageSummary
import com.example.model.VaultFormatters
import com.example.model.VaultItem
import com.example.ui.components.EmptyVaultState
import com.example.ui.components.FileThumbnailBox
import com.example.ui.components.GlassCard
import com.example.ui.components.ShimmerBox
import com.example.ui.components.SkyVaultLogoCanvas
import com.example.ui.components.StaggeredEntrance
import com.example.ui.components.fileTypeColor
import com.example.ui.theme.SkyVaultTheme
import com.example.ui.theme.VaultCyan
import com.example.ui.theme.VaultIndigo
import com.example.viewmodel.SkyVaultUiState

@Composable
fun HomeScreen(
    state: SkyVaultUiState,
    onCategoryClick: (FileFilter) -> Unit,
    onFileClick: (VaultItem, List<VaultItem>) -> Unit,
    onToggleFavourite: (String) -> Unit,
    onOpenTrash: () -> Unit,
    onOpenAllFiles: () -> Unit,
    onRefresh: () -> Unit,
    onOpenUpload: () -> Unit = {},
    onOpenSmartInsights: () -> Unit = {},
    onOpenSecurityCenter: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val colors = SkyVaultTheme.colors
    val summary = state.storageSummary
    val recent = state.recentFiles
    val favourites = state.favouriteItems

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .widthIn(max = 680.dp)
                .fillMaxSize()
                .testTag("home_screen"),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 104.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            // Header
            item(key = "home_header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        com.example.ui.components.SkyVaultBrandEmblem(
                            modifier = Modifier.size(40.dp),
                            cornerRadius = 12.dp
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                text = stringResource(id = R.string.app_name),
                                style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onBackground
                            )
                            Text(
                                text = "Zero-Knowledge • AES-256-GCM",
                                style = MaterialTheme.typography.labelSmall,
                                color = com.example.ui.theme.VaultGold
                            )
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = onOpenSecurityCenter,
                            modifier = Modifier.testTag("home_shield_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.VerifiedUser,
                                contentDescription = "Security Center",
                                tint = com.example.ui.theme.VaultGold
                            )
                        }

                        IconButton(
                            onClick = onRefresh,
                            modifier = Modifier.testTag("home_refresh_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "Sync vault",
                                tint = colors.mutedText
                            )
                        }

                        IconButton(
                            onClick = onOpenTrash,
                            modifier = Modifier.testTag("home_trash_button")
                        ) {
                            BadgedBox(
                                badge = {
                                    if (state.trashedItems.isNotEmpty()) {
                                        Badge(
                                            containerColor = colors.danger,
                                            contentColor = Color.White
                                        ) {
                                            Text(text = state.trashedItems.size.toString())
                                        }
                                    }
                                }
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.DeleteOutline,
                                    contentDescription = "Open Trash",
                                    tint = MaterialTheme.colorScheme.onBackground
                                )
                            }
                        }
                    }
                }
            }

            if (state.isLoadingSkeleton) {
                item(key = "home_skeleton") {
                    HomeSkeletonContent()
                }
            } else {
                val syncError = state.syncError
                if (syncError != null) {
                    item(key = "sync_error_banner") {
                        GlassCard(
                            modifier = Modifier.fillMaxWidth(),
                            accentBorder = colors.danger.copy(alpha = 0.55f)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = syncError,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.danger,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(onClick = onRefresh) {
                                    Text(text = "Retry")
                                }
                            }
                        }
                    }
                }

                // Storage Ring Hero Card
                item(key = "storage_ring_card") {
                    StaggeredEntrance(index = 0) {
                        StorageRingCard(summary = summary)
                    }
                }

                // Smart Auto-Organizer Quick Hub Card
                item(key = "smart_organizer_card") {
                    val unorganized = state.unorganizedFilesCount
                    val dupes = state.insightReport.duplicates.size
                    GlassCard(
                        modifier = Modifier.fillMaxWidth(),
                        cornerRadius = 18.dp,
                        accentBorder = com.example.ui.theme.VaultGold.copy(alpha = 0.42f),
                        onClick = onOpenSmartInsights
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(42.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(com.example.ui.theme.VaultGold.copy(alpha = 0.16f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.AutoAwesome,
                                    contentDescription = null,
                                    tint = com.example.ui.theme.VaultGold,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Smart Auto-Organizer",
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = when {
                                        unorganized > 0 -> "$unorganized uncategorized • Tap to sort neatly"
                                        dupes > 0 -> "$dupes duplicate group${if (dupes == 1) "" else "s"} found • Save free space"
                                        else -> "Everything sorted cleanly on-device"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.mutedText
                                )
                            }
                            Surface(
                                shape = CircleShape,
                                color = com.example.ui.theme.VaultGold.copy(alpha = 0.16f)
                            ) {
                                Text(
                                    text = "Open",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = com.example.ui.theme.VaultGold,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                                )
                            }
                        }
                    }
                }

                // Categories 2x2 Grid
                item(key = "categories_header") {
                    Text(
                        text = stringResource(id = R.string.home_categories_title),
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                }

                item(key = "categories_grid") {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            val safeLimit = summary.limitBytes.toFloat()
                            fun catFraction(bytes: Long): Float =
                                if (bytes <= 0L || safeLimit <= 0f) 0f else (bytes.toFloat() / safeLimit).coerceIn(0.04f, 1f)
                            StaggeredEntrance(index = 1, modifier = Modifier.weight(1f)) {
                                CategoryGlassCard(
                                    title = stringResource(id = R.string.cat_photos),
                                    count = summary.photosCount,
                                    sizeText = VaultFormatters.formatSize(summary.photosBytes),
                                    accent = colors.photoAccent,
                                    icon = Icons.Rounded.Image,
                                    fraction = catFraction(summary.photosBytes),
                                    onClick = { onCategoryClick(FileFilter.PHOTOS) },
                                    modifier = Modifier.testTag("category_card_photos")
                                )
                            }
                            StaggeredEntrance(index = 2, modifier = Modifier.weight(1f)) {
                                CategoryGlassCard(
                                    title = stringResource(id = R.string.cat_videos),
                                    count = summary.videosCount,
                                    sizeText = VaultFormatters.formatSize(summary.videosBytes),
                                    accent = colors.videoAccent,
                                    icon = Icons.Rounded.Videocam,
                                    fraction = catFraction(summary.videosBytes),
                                    onClick = { onCategoryClick(FileFilter.VIDEOS) },
                                    modifier = Modifier.testTag("category_card_videos")
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            val safeLimit = summary.limitBytes.toFloat()
                            fun catFraction(bytes: Long): Float =
                                if (bytes <= 0L || safeLimit <= 0f) 0f else (bytes.toFloat() / safeLimit).coerceIn(0.04f, 1f)
                            StaggeredEntrance(index = 3, modifier = Modifier.weight(1f)) {
                                CategoryGlassCard(
                                    title = stringResource(id = R.string.cat_documents),
                                    count = summary.documentsCount,
                                    sizeText = VaultFormatters.formatSize(summary.documentsBytes),
                                    accent = colors.documentAccent,
                                    icon = Icons.Rounded.Description,
                                    fraction = catFraction(summary.documentsBytes),
                                    onClick = { onCategoryClick(FileFilter.DOCUMENTS) },
                                    modifier = Modifier.testTag("category_card_documents")
                                )
                            }
                            StaggeredEntrance(index = 4, modifier = Modifier.weight(1f)) {
                                CategoryGlassCard(
                                    title = stringResource(id = R.string.cat_audio),
                                    count = summary.audioCount,
                                    sizeText = VaultFormatters.formatSize(summary.audioBytes),
                                    accent = colors.audioAccent,
                                    icon = Icons.Rounded.AudioFile,
                                    fraction = catFraction(summary.audioBytes),
                                    onClick = { onCategoryClick(FileFilter.AUDIO) },
                                    modifier = Modifier.testTag("category_card_audio")
                                )
                            }
                        }
                    }
                }

                // Favourites Carousel
                if (favourites.isNotEmpty()) {
                    item(key = "fav_header") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = stringResource(id = R.string.home_favourites_title),
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onBackground
                            )
                            TextButton(onClick = { onCategoryClick(FileFilter.FAVOURITES) }) {
                                Text(text = stringResource(id = R.string.home_see_all))
                            }
                        }
                    }

                    item(key = "fav_strip") {
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            contentPadding = PaddingValues(end = 8.dp)
                        ) {
                            items(favourites, key = { "fav_${it.id}" }) { item ->
                                FavouriteMiniCard(
                                    item = item,
                                    showThumbnail = state.dataSaverThumbnails,
                                    onClick = { onFileClick(item, favourites) }
                                )
                            }
                        }
                    }
                }

                // Recent Files
                item(key = "recent_header") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = stringResource(id = R.string.home_recent_title),
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        TextButton(onClick = onOpenAllFiles) {
                            Text(text = stringResource(id = R.string.home_see_all))
                        }
                    }
                }

                if (recent.isEmpty()) {
                    item(key = "recent_empty") {
                        EmptyVaultState(
                            title = "Your encrypted vault is ready",
                            subtitle = "Upload photos, videos, documents, or audio — SkyVault encrypts and organizes everything neatly on-device.",
                            actionLabel = "Encrypt & Upload",
                            onAction = onOpenUpload
                        )
                    }
                } else {
                    itemsIndexed(recent, key = { _, item -> "recent_${item.id}" }) { index, item ->
                        StaggeredEntrance(index = index + 2) {
                            RecentFileRowCard(
                                item = item,
                                showThumbnail = state.dataSaverThumbnails,
                                onClick = { onFileClick(item, recent) },
                                onToggleFavourite = { onToggleFavourite(item.id) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StorageRingCard(summary: StorageSummary) {
    val colors = SkyVaultTheme.colors
    val reduceMotion = SkyVaultTheme.reduceMotion
    var animateIn by remember { mutableStateOf(reduceMotion) }

    LaunchedEffect(reduceMotion) {
        animateIn = true
    }

    val sweepFactor by animateFloatAsState(
        targetValue = if (animateIn) 1f else 0f,
        animationSpec = tween(durationMillis = if (reduceMotion) 0 else 950, easing = FastOutSlowInEasing),
        label = "storage_ring_sweep"
    )

    val percentInt = (summary.usedFraction * 100f).toInt()
    val trackColor = if (colors.isDark) Color(0x26FFFFFF) else Color(0xFFE2E8F0)

    GlassCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("storage_ring_card"),
        cornerRadius = 20.dp
    ) {
        Column(modifier = Modifier.padding(20.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text(
                        text = stringResource(id = R.string.home_storage_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "${VaultFormatters.formatSize(summary.remainingBytes)} safe free left",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.mutedText
                    )
                }
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.3f))
                ) {
                    Text(
                        text = "$percentInt% used",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                Box(
                    modifier = Modifier.size(144.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val strokePx = 15.dp.toPx()
                        val inset = strokePx / 2f
                        val arcSize = Size(size.width - strokePx, size.height - strokePx)
                        val topLeft = Offset(inset, inset)

                        // Background ring track
                        drawArc(
                            color = trackColor,
                            startAngle = -90f,
                            sweepAngle = 360f,
                            useCenter = false,
                            topLeft = topLeft,
                            size = arcSize,
                            style = Stroke(width = strokePx, cap = StrokeCap.Round)
                        )

                        val segments = listOf(
                            summary.photosBytes to colors.photoAccent,
                            summary.videosBytes to colors.videoAccent,
                            summary.documentsBytes to colors.documentAccent,
                            summary.audioBytes to colors.audioAccent,
                            summary.otherBytes to colors.archiveAccent
                        ).filter { it.first > 0L }

                        var currentAngle = -90f
                        val totalAngleBudget = 360f * summary.usedFraction * sweepFactor

                        segments.forEach { (bytes, segColor) ->
                            val ratio = if (summary.usedBytes > 0L) bytes.toFloat() / summary.usedBytes.toFloat() else 0f
                            val segSweep = (totalAngleBudget * ratio).coerceAtLeast(0f)
                            if (segSweep > 1.5f) {
                                drawArc(
                                    color = segColor,
                                    startAngle = currentAngle,
                                    sweepAngle = (segSweep - 3f).coerceAtLeast(1.5f),
                                    useCenter = false,
                                    topLeft = topLeft,
                                    size = arcSize,
                                    style = Stroke(width = strokePx, cap = StrokeCap.Round)
                                )
                            }
                            currentAngle += segSweep
                        }
                    }

                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = "${VaultFormatters.formatGbNumber(summary.usedBytes)} GB",
                            style = MaterialTheme.typography.titleLarge.copy(
                                fontWeight = FontWeight.Bold,
                                fontFeatureSettings = "tnum"
                            ),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "of ${VaultFormatters.formatGbNumber(summary.limitBytes)} GB",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.mutedText
                        )
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    StorageLegendRow("Photos", VaultFormatters.formatSize(summary.photosBytes), colors.photoAccent)
                    StorageLegendRow("Videos", VaultFormatters.formatSize(summary.videosBytes), colors.videoAccent)
                    StorageLegendRow("Documents", VaultFormatters.formatSize(summary.documentsBytes), colors.documentAccent)
                    StorageLegendRow("Audio", VaultFormatters.formatSize(summary.audioBytes), colors.audioAccent)
                }
            }
        }
    }
}

@Composable
private fun StorageLegendRow(label: String, sizeLabel: String, dotColor: Color) {
    val colors = SkyVaultTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(9.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = colors.mutedText
            )
        }
        Text(
            text = sizeLabel,
            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
private fun CategoryGlassCard(
    title: String,
    count: Int,
    sizeText: String,
    accent: Color,
    icon: ImageVector,
    fraction: Float,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = SkyVaultTheme.colors

    GlassCard(
        modifier = modifier.fillMaxWidth(),
        onClick = onClick
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(accent.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = title,
                        tint = accent,
                        modifier = Modifier.size(22.dp)
                    )
                }
                Text(
                    text = "$count files",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.mutedText
                )
            }
            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = sizeText,
                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                color = colors.mutedText
            )
            Spacer(modifier = Modifier.height(10.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.16f))
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(fraction)
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(accent)
                )
            }
        }
    }
}

@Composable
private fun FavouriteMiniCard(
    item: VaultItem,
    showThumbnail: Boolean,
    onClick: () -> Unit
) {
    val colors = SkyVaultTheme.colors
    GlassCard(
        modifier = Modifier.width(154.dp),
        onClick = onClick
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Box {
                FileThumbnailBox(
                    fileType = item.type,
                    thumbnailRes = item.thumbnailRes,
                    localUri = item.localUri,
                    remoteThumbnailUrl = item.remoteThumbnailUrl,
                    contentDescription = item.name,
                    showDataSaverThumbnail = showThumbnail,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(92.dp),
                    cornerRadius = 12.dp
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(Color(0x990B1020)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Star,
                        contentDescription = "Favourite",
                        tint = Color(0xFFFBBF24),
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = item.name,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = VaultFormatters.formatSize(item.sizeBytes),
                style = MaterialTheme.typography.labelSmall,
                color = colors.mutedText
            )
        }
    }
}

@Composable
private fun RecentFileRowCard(
    item: VaultItem,
    showThumbnail: Boolean,
    onClick: () -> Unit,
    onToggleFavourite: () -> Unit
) {
    val colors = SkyVaultTheme.colors
    val accent = fileTypeColor(item.type)

    GlassCard(
        modifier = Modifier.fillMaxWidth(),
        onClick = onClick
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FileThumbnailBox(
                fileType = item.type,
                thumbnailRes = item.thumbnailRes,
                localUri = item.localUri,
                remoteThumbnailUrl = item.remoteThumbnailUrl,
                contentDescription = item.name,
                showDataSaverThumbnail = showThumbnail,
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
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(accent)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "${VaultFormatters.formatSize(item.sizeBytes)} • ${item.modifiedLabel}",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.mutedText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            IconButton(
                onClick = onToggleFavourite,
                modifier = Modifier.size(48.dp)
            ) {
                Icon(
                    imageVector = if (item.isFavourite) Icons.Rounded.Star else Icons.Outlined.StarBorder,
                    contentDescription = if (item.isFavourite) "Remove from favourites" else "Add to favourites",
                    tint = if (item.isFavourite) Color(0xFFFBBF24) else colors.mutedText
                )
            }
        }
    }
}

@Composable
private fun HomeSkeletonContent() {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        ShimmerBox(
            modifier = Modifier
                .fillMaxWidth()
                .height(216.dp),
            cornerRadius = 20.dp
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            ShimmerBox(
                modifier = Modifier
                    .weight(1f)
                    .height(124.dp),
                cornerRadius = 16.dp
            )
            ShimmerBox(
                modifier = Modifier
                    .weight(1f)
                    .height(124.dp),
                cornerRadius = 16.dp
            )
        }
        repeat(3) {
            ShimmerBox(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(68.dp),
                cornerRadius = 16.dp
            )
        }
    }
}
