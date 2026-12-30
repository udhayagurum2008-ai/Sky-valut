package com.example.ui.screens

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Color as AndroidColor
import android.graphics.pdf.PdfRenderer
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.widget.Toast
import android.widget.VideoView
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.ZoomIn
import androidx.compose.material.icons.rounded.ZoomOut
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import coil.compose.AsyncImage
import com.example.model.ShareExpiryOption
import com.example.model.VaultFileType
import com.example.model.VaultFormatters
import com.example.model.VaultItem
import com.example.ui.components.GlassCard
import com.example.ui.theme.SkyVaultTheme
import com.example.ui.theme.VaultCyan
import com.example.ui.theme.VaultIndigo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.sin

@Composable
fun PreviewScreen(
    files: List<VaultItem>,
    initialIndex: Int,
    resolvePreviewUrl: suspend (VaultItem) -> Result<String>,
    resolvePreviewCacheFile: suspend (VaultItem) -> Result<File>,
    onClose: () -> Unit,
    onToggleFavourite: (String) -> Unit,
    onShare: (String, ShareExpiryOption) -> Unit,
    onDownload: (VaultItem) -> Unit,
    onDelete: (String) -> Unit
) {
    BackHandler { onClose() }

    if (files.isEmpty()) {
        onClose()
        return
    }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val safeInitial = initialIndex.coerceIn(0, files.lastIndex)
    val pagerState = rememberPagerState(initialPage = safeInitial, pageCount = { files.size })
    val activeFile = files[pagerState.currentPage.coerceIn(0, files.lastIndex)]
    var isCurrentPhotoZoomed by remember { mutableStateOf(false) }
    var confirmDeleteItem by remember { mutableStateOf<VaultItem?>(null) }

    fun exportDecryptedCopy(target: VaultItem, onReady: (android.net.Uri) -> Unit) {
        scope.launch {
            resolvePreviewCacheFile(target)
                .onSuccess { decryptedFile ->
                    val exportDir = File(context.cacheDir, "shared_exports").apply { mkdirs() }
                    val safeName = target.name
                        .replace(Regex("[\\\\/:*?\"<>|]"), "_")
                        .trimStart('.')
                        .take(120)
                        .ifBlank { "vault_file" }
                    val exportFile = File(exportDir, safeName)
                    val canonicalDir = exportDir.canonicalFile
                    val canonicalFile = exportFile.canonicalFile
                    val prefix = canonicalDir.path.trimEnd(File.separatorChar) + File.separatorChar
                    if (!canonicalFile.path.startsWith(prefix)) {
                        Toast.makeText(context, "Invalid export filename", Toast.LENGTH_SHORT).show()
                        return@onSuccess
                    }
                    withContext(Dispatchers.IO) {
                        decryptedFile.copyTo(exportFile, overwrite = true)
                    }
                    val contentUri = androidx.core.content.FileProvider.getUriForFile(
                        context,
                        "${context.packageName}.fileprovider",
                        exportFile
                    )
                    onReady(contentUri)
                }
                .onFailure { err ->
                    Toast.makeText(context, err.message ?: "Unable to decrypt file", Toast.LENGTH_SHORT).show()
                }
        }
    }

    fun launchOpenWith(target: VaultItem) {
        exportDecryptedCopy(target) { contentUri ->
            val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(contentUri, target.mimeType.ifBlank { "*/*" })
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(viewIntent, "Open decrypted copy with")
            runCatching { context.startActivity(chooser) }
                .onFailure {
                    Toast.makeText(context, "No app found to open ${target.name}", Toast.LENGTH_SHORT).show()
                }
        }
    }

    fun launchShareDecrypted(target: VaultItem) {
        exportDecryptedCopy(target) { contentUri ->
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = target.mimeType.ifBlank { "application/octet-stream" }
                putExtra(Intent.EXTRA_STREAM, contentUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(shareIntent, "Share decrypted copy of ${target.name}")
            runCatching { context.startActivity(chooser) }
                .onFailure {
                    Toast.makeText(context, "No app available to share ${target.name}", Toast.LENGTH_SHORT).show()
                }
        }
    }

    LaunchedEffect(pagerState.currentPage) {
        isCurrentPhotoZoomed = false
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF060914))
            .testTag("preview_screen")
    ) {
        // Horizontal Swipeable Media Pager (disables horizontal paging only while zoomed into a photo)
        HorizontalPager(
            state = pagerState,
            userScrollEnabled = !isCurrentPhotoZoomed,
            modifier = Modifier.fillMaxSize()
        ) { page ->
            val item = files[page]
            val isCurrentPage = page == pagerState.currentPage
            when (item.type) {
                VaultFileType.PHOTO -> PhotoPreviewPane(
                    item = item,
                    resolvePreviewUrl = resolvePreviewUrl,
                    onZoomChanged = { zoomed ->
                        if (isCurrentPage) isCurrentPhotoZoomed = zoomed
                    }
                )
                VaultFileType.VIDEO -> VideoPreviewPane(
                    item = item,
                    isCurrentPage = isCurrentPage,
                    resolvePreviewUrl = resolvePreviewUrl,
                    onOpenWith = { launchOpenWith(item) },
                    onDownload = { onDownload(item) }
                )
                VaultFileType.AUDIO -> AudioPreviewPane(
                    item = item,
                    isCurrentPage = isCurrentPage,
                    resolvePreviewUrl = resolvePreviewUrl,
                    onDownload = { onDownload(item) }
                )
                VaultFileType.DOCUMENT, VaultFileType.ARCHIVE, VaultFileType.FOLDER -> DocumentPreviewPane(
                    item = item,
                    resolvePreviewCacheFile = resolvePreviewCacheFile,
                    onDownload = { onDownload(item) }
                )
            }
        }

        // Top Overlay Chrome
        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        listOf(Color(0xD9060914), Color(0x66060914), Color.Transparent)
                    )
                )
                .statusBarsPadding()
                .padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onClose,
                modifier = Modifier.testTag("preview_back_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "Back",
                    tint = Color.White
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = activeFile.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${VaultFormatters.formatSize(activeFile.sizeBytes)} • ${pagerState.currentPage + 1} of ${files.size}",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFF94A3B8)
                )
            }
            IconButton(onClick = { onToggleFavourite(activeFile.id) }) {
                Icon(
                    imageVector = if (activeFile.isFavourite) Icons.Rounded.Star else Icons.Outlined.StarBorder,
                    contentDescription = "Toggle Favourite",
                    tint = if (activeFile.isFavourite) Color(0xFFFBBF24) else Color.White
                )
            }
        }

        // Bottom Overlay Action Bar + Swipe Dots
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Transparent, Color(0x99060914), Color(0xE6060914))
                    )
                )
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (files.size > 1) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val dotCount = files.size.coerceAtMost(12)
                    for (idx in 0 until dotCount) {
                        val isCurrent = idx == pagerState.currentPage.coerceAtMost(dotCount - 1)
                        Box(
                            modifier = Modifier
                                .height(6.dp)
                                .width(if (isCurrent) 22.dp else 6.dp)
                                .clip(CircleShape)
                                .background(if (isCurrent) VaultCyan else Color(0x4DFFFFFF))
                        )
                    }
                }
            }

            Surface(
                shape = RoundedCornerShape(18.dp),
                color = Color(0xCC131B32),
                border = BorderStroke(1.dp, Color(0x26FFFFFF))
            ) {
                Row(
                    modifier = Modifier
                        .widthIn(max = 360.dp)
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = { launchOpenWith(activeFile) },
                        modifier = Modifier.testTag("preview_open_with_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                            contentDescription = "Open with external app",
                            tint = VaultCyan
                        )
                    }
                    IconButton(onClick = { onDownload(activeFile) }) {
                        Icon(Icons.Outlined.Download, contentDescription = "Download file", tint = Color.White)
                    }
                    IconButton(
                        onClick = { launchShareDecrypted(activeFile) },
                        modifier = Modifier.testTag("preview_share_decrypted_button")
                    ) {
                        Icon(Icons.Outlined.Share, contentDescription = "Share decrypted copy", tint = VaultCyan)
                    }
                    IconButton(
                        onClick = { confirmDeleteItem = activeFile },
                        modifier = Modifier.testTag("preview_delete_button")
                    ) {
                        Icon(Icons.Outlined.Delete, contentDescription = "Move to Trash", tint = Color(0xFFF87171))
                    }
                }
            }
        }
    }

    confirmDeleteItem?.let { target ->
        AlertDialog(
            onDismissRequest = { confirmDeleteItem = null },
            title = { Text("Move to Trash?") },
            text = {
                Text("\"${target.name}\" will be moved to Trash. You can restore it within 30 days or permanently erase it from ${target.cloudProvider.shortName}.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDeleteItem = null
                        onDelete(target.id)
                        onClose()
                    }
                ) {
                    Text("Move to Trash", color = Color(0xFFF87171))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDeleteItem = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun PhotoPreviewPane(
    item: VaultItem,
    resolvePreviewUrl: suspend (VaultItem) -> Result<String>,
    onZoomChanged: (Boolean) -> Unit
) {
    var scale by remember(item.id) { mutableFloatStateOf(1f) }
    var offset by remember(item.id) { mutableStateOf(Offset.Zero) }
    var resolvedModel by remember(item.id) { mutableStateOf<String?>(item.localUri) }
    var isLoading by remember(item.id) { mutableStateOf(item.localUri == null && item.thumbnailRes == null) }
    var errorMessage by remember(item.id) { mutableStateOf<String?>(null) }
    var retryKey by remember(item.id) { mutableIntStateOf(0) }

    LaunchedEffect(item.id, retryKey) {
        if (!item.b2ObjectKey.isNullOrBlank() || resolvedModel == null) {
            isLoading = resolvedModel == null
            errorMessage = null
            resolvePreviewUrl(item)
                .onSuccess { url ->
                    resolvedModel = url
                    isLoading = false
                }
                .onFailure { err ->
                    isLoading = false
                    if (resolvedModel == null && item.thumbnailRes == null) {
                        errorMessage = err.message ?: "Unable to load photo preview"
                    }
                }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(item.id) {
                detectTapGestures(
                    onDoubleTap = {
                        if (scale > 1.2f) {
                            scale = 1f
                            offset = Offset.Zero
                            onZoomChanged(false)
                        } else {
                            scale = 2.4f
                            onZoomChanged(true)
                        }
                    }
                )
            }
            .then(
                if (scale > 1.02f) {
                    Modifier.pointerInput(item.id) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            val nextScale = (scale * zoom).coerceIn(1f, 4f)
                            scale = nextScale
                            offset = if (nextScale > 1.02f) {
                                Offset(offset.x + pan.x, offset.y + pan.y)
                            } else {
                                Offset.Zero
                            }
                            onZoomChanged(nextScale > 1.02f)
                        }
                    }
                } else Modifier
            ),
        contentAlignment = Alignment.Center
    ) {
        val imageModifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationX = offset.x
                translationY = offset.y
            }

        when {
            resolvedModel != null -> {
                AsyncImage(
                    model = resolvedModel,
                    contentDescription = item.name,
                    contentScale = ContentScale.Fit,
                    modifier = imageModifier
                )
            }
            item.thumbnailRes != null -> {
                Image(
                    painter = painterResource(id = item.thumbnailRes),
                    contentDescription = item.name,
                    contentScale = ContentScale.Fit,
                    modifier = imageModifier
                )
            }
            isLoading -> {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = VaultCyan)
                    Spacer(modifier = Modifier.height(12.dp))
                    Text("Loading full-resolution image…", color = Color(0xFF94A3B8), style = MaterialTheme.typography.bodySmall)
                }
            }
            else -> {
                PreviewUnavailableCard(
                    message = errorMessage ?: "Photo preview unavailable",
                    onRetry = { retryKey++ }
                )
            }
        }
    }
}

@Composable
private fun VideoPreviewPane(
    item: VaultItem,
    isCurrentPage: Boolean,
    resolvePreviewUrl: suspend (VaultItem) -> Result<String>,
    onOpenWith: () -> Unit,
    onDownload: () -> Unit
) {
    var streamUrl by remember(item.id) { mutableStateOf<String?>(null) }
    var isResolving by remember(item.id) { mutableStateOf(true) }
    var isBuffering by remember(item.id) { mutableStateOf(true) }
    var errorMessage by remember(item.id) { mutableStateOf<String?>(null) }
    var retryKey by remember(item.id) { mutableIntStateOf(0) }

    var videoViewRef by remember(item.id) { mutableStateOf<VideoView?>(null) }
    var mediaPlayerRef by remember(item.id) { mutableStateOf<MediaPlayer?>(null) }
    var isPlaying by remember(item.id) { mutableStateOf(false) }
    var isMuted by remember(item.id) { mutableStateOf(false) }
    var positionMs by remember(item.id) { mutableIntStateOf(0) }
    var durationMs by remember(item.id) { mutableIntStateOf(0) }

    LaunchedEffect(item.id, retryKey) {
        isResolving = true
        errorMessage = null
        resolvePreviewUrl(item)
            .onSuccess { url ->
                streamUrl = url
                isResolving = false
            }
            .onFailure { err ->
                isResolving = false
                isBuffering = false
                errorMessage = err.message ?: "Unable to stream video"
            }
    }

    LaunchedEffect(isCurrentPage) {
        if (!isCurrentPage && isPlaying) {
            runCatching { videoViewRef?.pause() }
            isPlaying = false
        }
    }

    LaunchedEffect(isPlaying, videoViewRef) {
        while (isPlaying) {
            val view = videoViewRef
            if (view != null) {
                positionMs = runCatching { view.currentPosition }.getOrDefault(positionMs)
                val dur = runCatching { view.duration }.getOrDefault(durationMs)
                if (dur > 0) durationMs = dur
            }
            delay(250L)
        }
    }

    DisposableEffect(item.id) {
        onDispose {
            runCatching { videoViewRef?.stopPlayback() }
            mediaPlayerRef = null
            videoViewRef = null
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 104.dp),
        contentAlignment = Alignment.Center
    ) {
        GlassCard(
            modifier = Modifier
                .widthIn(max = 580.dp)
                .fillMaxWidth(),
            cornerRadius = 22.dp,
            accentBorder = Color(0x33FFFFFF)
        ) {
            Column {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(272.dp)
                        .background(Color.Black),
                    contentAlignment = Alignment.Center
                ) {
                    val activeUrl = streamUrl
                    if (activeUrl != null) {
                        AndroidView(
                            factory = { ctx ->
                                VideoView(ctx).apply {
                                    setOnPreparedListener { mp ->
                                        mediaPlayerRef = mp
                                        durationMs = mp.duration.coerceAtLeast(0)
                                        isBuffering = false
                                        val vol = if (isMuted) 0f else 1f
                                        mp.setVolume(vol, vol)
                                        seekTo(1)
                                    }
                                    setOnCompletionListener {
                                        isPlaying = false
                                        positionMs = durationMs
                                    }
                                    setOnErrorListener { _, _, _ ->
                                        isBuffering = false
                                        isPlaying = false
                                        errorMessage = "Video codec or stream error. Try downloading the file."
                                        true
                                    }
                                    setVideoURI(Uri.parse(activeUrl))
                                    videoViewRef = this
                                }
                            },
                            update = { view ->
                                videoViewRef = view
                            },
                            modifier = Modifier.fillMaxSize()
                        )
                    }

                    if (isResolving || (isBuffering && errorMessage == null)) {
                        CircularProgressIndicator(color = VaultCyan)
                    } else if (errorMessage != null) {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = errorMessage ?: "Stream unavailable",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFFCBD5E1),
                                textAlign = TextAlign.Center
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(onClick = { retryKey++ }) { Text("Retry", color = VaultCyan) }
                                TextButton(onClick = onDownload) { Text("Download", color = Color.White) }
                            }
                        }
                    } else {
                        if (!isPlaying) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(Color.Black.copy(alpha = 0.25f))
                            )
                        }
                        IconButton(
                            onClick = {
                                val v = videoViewRef ?: return@IconButton
                                if (isPlaying) {
                                    v.pause()
                                    isPlaying = false
                                } else {
                                    if (durationMs > 0 && positionMs >= durationMs - 300) {
                                        v.seekTo(0)
                                    }
                                    v.start()
                                    isPlaying = true
                                }
                            },
                            modifier = Modifier
                                .size(64.dp)
                                .clip(CircleShape)
                                .background(Brush.linearGradient(listOf(VaultIndigo, VaultCyan)))
                                .testTag("preview_video_play_button")
                        ) {
                            Icon(
                                imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = if (isPlaying) "Pause video" else "Play video",
                                tint = Color.White,
                                modifier = Modifier.size(34.dp)
                            )
                        }
                    }

                    Surface(
                        shape = CircleShape,
                        color = Color(0xCC0B1020),
                        border = BorderStroke(1.dp, Color(0x4DFFFFFF)),
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(12.dp)
                    ) {
                        Text(
                            text = if (item.isZeroKnowledgeEncrypted) "Encrypted • ${item.cloudProvider.shortName}" else "Local Video",
                            style = MaterialTheme.typography.labelSmall,
                            color = VaultCyan,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }

                Column(modifier = Modifier.padding(16.dp)) {
                    val fraction = if (durationMs > 0) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f
                    Slider(
                        value = fraction,
                        onValueChange = { next ->
                            if (durationMs > 0) {
                                val target = (next * durationMs).toInt()
                                positionMs = target
                                runCatching { videoViewRef?.seekTo(target) }
                            }
                        },
                        enabled = durationMs > 0,
                        colors = SliderDefaults.colors(
                            thumbColor = VaultCyan,
                            activeTrackColor = VaultCyan,
                            inactiveTrackColor = Color(0x33FFFFFF)
                        )
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "${formatMediaTime(positionMs)} / ${if (durationMs > 0) formatMediaTime(durationMs) else (item.durationLabel ?: "--:--")}",
                            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                            color = Color(0xFFCBD5E1)
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(
                                onClick = onOpenWith,
                                modifier = Modifier.testTag("video_open_with_button")
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                                    contentDescription = null,
                                    tint = VaultCyan,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Open with", color = VaultCyan, style = MaterialTheme.typography.labelMedium)
                            }
                            IconButton(
                                onClick = {
                                    isMuted = !isMuted
                                    val vol = if (isMuted) 0f else 1f
                                    runCatching { mediaPlayerRef?.setVolume(vol, vol) }
                                }
                            ) {
                                Icon(
                                    imageVector = if (isMuted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                                    contentDescription = if (isMuted) "Unmute" else "Mute",
                                    tint = Color.White
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AudioPreviewPane(
    item: VaultItem,
    isCurrentPage: Boolean,
    resolvePreviewUrl: suspend (VaultItem) -> Result<String>,
    onDownload: () -> Unit
) {
    val context = LocalContext.current
    val reduceMotion = SkyVaultTheme.reduceMotion

    var isPreparing by remember(item.id) { mutableStateOf(true) }
    var isReady by remember(item.id) { mutableStateOf(false) }
    var isPlaying by remember(item.id) { mutableStateOf(false) }
    var positionMs by remember(item.id) { mutableIntStateOf(0) }
    var durationMs by remember(item.id) { mutableIntStateOf(0) }
    var errorMessage by remember(item.id) { mutableStateOf<String?>(null) }
    var retryKey by remember(item.id) { mutableIntStateOf(0) }
    var player by remember(item.id) { mutableStateOf<MediaPlayer?>(null) }

    LaunchedEffect(item.id, retryKey) {
        isPreparing = true
        isReady = false
        isPlaying = false
        errorMessage = null
        runCatching { player?.release() }
        player = null

        resolvePreviewUrl(item)
            .onSuccess { source ->
                val mp = MediaPlayer().apply {
                    setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build()
                    )
                    setOnPreparedListener { prepared ->
                        durationMs = prepared.duration.coerceAtLeast(0)
                        isPreparing = false
                        isReady = true
                    }
                    setOnCompletionListener {
                        isPlaying = false
                        positionMs = durationMs
                    }
                    setOnErrorListener { _, _, _ ->
                        isPreparing = false
                        isReady = false
                        isPlaying = false
                        errorMessage = "Audio format unsupported for inline stream."
                        true
                    }
                }
                try {
                    if (source.startsWith("content://") || source.startsWith("file://")) {
                        mp.setDataSource(context, Uri.parse(source))
                    } else {
                        mp.setDataSource(source)
                    }
                    mp.prepareAsync()
                    player = mp
                } catch (e: Exception) {
                    runCatching { mp.release() }
                    isPreparing = false
                    errorMessage = e.message ?: "Unable to initialize audio player"
                }
            }
            .onFailure { err ->
                isPreparing = false
                errorMessage = err.message ?: "Unable to stream audio"
            }
    }

    LaunchedEffect(isCurrentPage) {
        if (!isCurrentPage && isPlaying) {
            runCatching { player?.pause() }
            isPlaying = false
        }
    }

    LaunchedEffect(isPlaying, player) {
        while (isPlaying) {
            val mp = player
            if (mp != null) {
                positionMs = runCatching { mp.currentPosition }.getOrDefault(positionMs)
            }
            delay(250L)
        }
    }

    DisposableEffect(item.id) {
        onDispose {
            runCatching { player?.stop() }
            runCatching { player?.release() }
            player = null
        }
    }

    val wavePhase = if (reduceMotion || !isPlaying) {
        0f
    } else {
        val inf = rememberInfiniteTransition(label = "audio_wave")
        val anim by inf.animateFloat(
            initialValue = 0f,
            targetValue = 6.28318f,
            animationSpec = infiniteRepeatable(
                animation = tween(1400, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "phase"
        )
        anim
    }

    val progress = if (durationMs > 0) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f

    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp, vertical = 104.dp),
        contentAlignment = Alignment.Center
    ) {
        GlassCard(
            modifier = Modifier
                .widthIn(max = 440.dp)
                .fillMaxWidth(),
            cornerRadius = 24.dp,
            accentBorder = VaultCyan.copy(alpha = 0.4f)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .size(84.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .background(Brush.linearGradient(listOf(VaultIndigo, VaultCyan))),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AudioFile,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(42.dp)
                    )
                }

                Spacer(modifier = Modifier.height(18.dp))

                Text(
                    text = item.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "${item.mimeType} • ${if (durationMs > 0) formatMediaTime(durationMs) else (item.durationLabel ?: VaultFormatters.formatSize(item.sizeBytes))}",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFF94A3B8)
                )

                Spacer(modifier = Modifier.height(22.dp))

                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(64.dp)
                ) {
                    val bars = 26
                    val barGap = size.width / bars
                    val barWidth = barGap * 0.56f
                    val centerY = size.height / 2f
                    for (i in 0 until bars) {
                        val norm = i.toFloat() / bars.toFloat()
                        val amp = 0.25f + 0.75f * abs(sin(wavePhase + i * 0.55f))
                        val barH = size.height * amp
                        val played = norm <= progress
                        drawRoundRect(
                            color = if (played) VaultCyan else Color(0x3DFFFFFF),
                            topLeft = Offset(i * barGap + (barGap - barWidth) / 2f, centerY - barH / 2f),
                            size = Size(barWidth, barH),
                            cornerRadius = CornerRadius(6f, 6f)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                if (errorMessage != null) {
                    Text(
                        text = errorMessage!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFFCA5A5),
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { retryKey++ }) { Text("Retry", color = VaultCyan) }
                        TextButton(onClick = onDownload) { Text("Download", color = Color.White) }
                    }
                } else {
                    Slider(
                        value = progress,
                        onValueChange = { next ->
                            if (durationMs > 0) {
                                val target = (next * durationMs).toInt()
                                positionMs = target
                                runCatching { player?.seekTo(target) }
                            }
                        },
                        enabled = isReady && durationMs > 0,
                        colors = SliderDefaults.colors(
                            thumbColor = VaultCyan,
                            activeTrackColor = VaultCyan,
                            inactiveTrackColor = Color(0x33FFFFFF)
                        )
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = formatMediaTime(positionMs),
                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                            color = Color(0xFF94A3B8)
                        )
                        Text(
                            text = if (durationMs > 0) formatMediaTime(durationMs) else "--:--",
                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                            color = Color(0xFF94A3B8)
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    if (isPreparing) {
                        CircularProgressIndicator(color = VaultCyan, modifier = Modifier.size(44.dp))
                    } else {
                        IconButton(
                            onClick = {
                                val mp = player ?: return@IconButton
                                if (!isReady) return@IconButton
                                if (isPlaying) {
                                    mp.pause()
                                    isPlaying = false
                                } else {
                                    if (durationMs > 0 && positionMs >= durationMs - 300) {
                                        mp.seekTo(0)
                                    }
                                    mp.start()
                                    isPlaying = true
                                }
                            },
                            modifier = Modifier
                                .size(60.dp)
                                .clip(CircleShape)
                                .background(Brush.linearGradient(listOf(VaultIndigo, VaultCyan)))
                                .testTag("preview_audio_play_button")
                        ) {
                            Icon(
                                imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = if (isPlaying) "Pause audio" else "Play audio",
                                tint = Color.White,
                                modifier = Modifier.size(32.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DocumentPreviewPane(
    item: VaultItem,
    resolvePreviewCacheFile: suspend (VaultItem) -> Result<File>,
    onDownload: () -> Unit
) {
    val context = LocalContext.current
    val isPdf = item.mimeType.equals("application/pdf", ignoreCase = true) ||
        item.name.endsWith(".pdf", ignoreCase = true)
    val isPlainText = item.mimeType.startsWith("text/") ||
        item.mimeType == "application/json" ||
        listOf(".txt", ".md", ".json", ".csv", ".xml", ".log").any { item.name.endsWith(it, ignoreCase = true) }

    var isLoading by remember(item.id) { mutableStateOf(isPdf || isPlainText) }
    var errorMessage by remember(item.id) { mutableStateOf<String?>(null) }
    var retryKey by remember(item.id) { mutableIntStateOf(0) }

    // PDF state
    var pdfPfd by remember(item.id) { mutableStateOf<ParcelFileDescriptor?>(null) }
    var pdfRenderer by remember(item.id) { mutableStateOf<PdfRenderer?>(null) }
    var totalPages by remember(item.id) { mutableIntStateOf(0) }
    var currentPage by remember(item.id) { mutableIntStateOf(0) }
    var renderedBitmap by remember(item.id) { mutableStateOf<Bitmap?>(null) }
    var zoomedIn by remember(item.id) { mutableStateOf(false) }

    // Text state
    var textPreview by remember(item.id) { mutableStateOf<String?>(null) }

    DisposableEffect(item.id) {
        onDispose {
            renderedBitmap = null
            runCatching { pdfRenderer?.close() }
            runCatching { pdfPfd?.close() }
            pdfRenderer = null
            pdfPfd = null
        }
    }

    LaunchedEffect(item.id, retryKey) {
        if (!isPdf && !isPlainText) {
            isLoading = false
            return@LaunchedEffect
        }
        isLoading = true
        errorMessage = null
        runCatching { pdfRenderer?.close() }
        runCatching { pdfPfd?.close() }
        pdfRenderer = null
        pdfPfd = null
        renderedBitmap = null
        textPreview = null

        try {
            if (isPdf) {
                val pfd: ParcelFileDescriptor = withContext(Dispatchers.IO) {
                    if (!item.localUri.isNullOrBlank()) {
                        runCatching { context.contentResolver.openFileDescriptor(Uri.parse(item.localUri), "r") }.getOrNull()
                    } else null
                } ?: run {
                    val fileRes = resolvePreviewCacheFile(item)
                    val file = fileRes.getOrElse { throw it }
                    withContext(Dispatchers.IO) {
                        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                    }
                }

                val renderer = withContext(Dispatchers.IO) { PdfRenderer(pfd) }
                pdfPfd = pfd
                pdfRenderer = renderer
                totalPages = renderer.pageCount
                currentPage = 0
                isLoading = false
            } else if (isPlainText) {
                val text = withContext(Dispatchers.IO) {
                    val rawBytes = if (!item.localUri.isNullOrBlank()) {
                        context.contentResolver.openInputStream(Uri.parse(item.localUri))?.use { it.readNBytesCompat(65_536) }
                    } else {
                        val file = resolvePreviewCacheFile(item).getOrThrow()
                        file.inputStream().use { it.readNBytesCompat(65_536) }
                    }
                    rawBytes?.toString(Charsets.UTF_8) ?: ""
                }
                textPreview = text
                isLoading = false
            }
        } catch (e: Exception) {
            isLoading = false
            errorMessage = e.message ?: "Unable to preview document"
        }
    }

    // Render active PDF page on IO dispatcher whenever page or zoom changes
    LaunchedEffect(pdfRenderer, currentPage, zoomedIn) {
        val renderer = pdfRenderer ?: return@LaunchedEffect
        if (totalPages <= 0) return@LaunchedEffect
        val safePage = currentPage.coerceIn(0, totalPages - 1)
        val bmp = withContext(Dispatchers.IO) {
            renderer.openPage(safePage).use { page ->
                val targetWidth = if (zoomedIn) 1800 else 1120
                val scale = (targetWidth.toFloat() / page.width.coerceAtLeast(1).toFloat()).coerceIn(0.8f, 3.0f)
                val w = (page.width * scale).toInt().coerceAtLeast(1)
                val h = (page.height * scale).toInt().coerceAtLeast(1)
                val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                val canvas = AndroidCanvas(bitmap)
                canvas.drawColor(AndroidColor.WHITE)
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                bitmap
            }
        }
        renderedBitmap = bmp
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 18.dp, vertical = 96.dp),
        contentAlignment = Alignment.Center
    ) {
        when {
            isLoading -> {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = VaultCyan)
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = if (isPdf) "Rendering PDF document…" else "Loading document…",
                        color = Color(0xFF94A3B8),
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }

            isPdf && renderedBitmap != null -> {
                Column(
                    modifier = Modifier
                        .widthIn(max = 580.dp)
                        .fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = Color.White,
                        shadowElevation = 14.dp,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .then(if (zoomedIn) Modifier.horizontalScroll(rememberScrollState()) else Modifier),
                            contentAlignment = Alignment.Center
                        ) {
                            Image(
                                bitmap = renderedBitmap!!.asImageBitmap(),
                                contentDescription = "${item.name} page ${currentPage + 1}",
                                contentScale = if (zoomedIn) ContentScale.None else ContentScale.Fit,
                                modifier = if (zoomedIn) Modifier else Modifier.fillMaxSize()
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = Color(0xCC131B32),
                            border = BorderStroke(1.dp, Color(0x26FFFFFF))
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    onClick = { if (currentPage > 0) currentPage-- },
                                    enabled = currentPage > 0
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                                        contentDescription = "Previous page",
                                        tint = if (currentPage > 0) Color.White else Color(0x4DFFFFFF)
                                    )
                                }
                                Text(
                                    text = "${currentPage + 1} / $totalPages",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = Color.White,
                                    modifier = Modifier.padding(horizontal = 8.dp)
                                )
                                IconButton(
                                    onClick = { if (currentPage < totalPages - 1) currentPage++ },
                                    enabled = currentPage < totalPages - 1
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                        contentDescription = "Next page",
                                        tint = if (currentPage < totalPages - 1) Color.White else Color(0x4DFFFFFF)
                                    )
                                }
                            }
                        }

                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = Color(0xCC131B32),
                            border = BorderStroke(1.dp, Color(0x26FFFFFF))
                        ) {
                            IconButton(onClick = { zoomedIn = !zoomedIn }) {
                                Icon(
                                    imageVector = if (zoomedIn) Icons.Rounded.ZoomOut else Icons.Rounded.ZoomIn,
                                    contentDescription = if (zoomedIn) "Zoom out" else "Zoom in",
                                    tint = Color.White
                                )
                            }
                        }
                    }
                }
            }

            isPlainText && textPreview != null -> {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = Color(0xFFFDFEFF),
                    shadowElevation = 14.dp,
                    modifier = Modifier
                        .widthIn(max = 560.dp)
                        .fillMaxSize()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(22.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Rounded.Description,
                                contentDescription = null,
                                tint = VaultIndigo,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = item.mimeType,
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                color = VaultIndigo
                            )
                        }
                        Text(
                            text = textPreview!!.ifBlank { "(Empty text file)" },
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color(0xFF0F172A)
                        )
                    }
                }
            }

            else -> {
                GlassCard(
                    modifier = Modifier
                        .widthIn(max = 420.dp)
                        .fillMaxWidth(),
                    cornerRadius = 22.dp,
                    accentBorder = Color(0x33FFFFFF)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Description,
                            contentDescription = null,
                            tint = VaultCyan,
                            modifier = Modifier.size(44.dp)
                        )
                        Text(
                            text = item.name,
                            style = MaterialTheme.typography.titleMedium,
                            color = Color.White,
                            textAlign = TextAlign.Center
                        )
                        Text(
                            text = errorMessage ?: "${item.mimeType} • ${VaultFormatters.formatSize(item.sizeBytes)}\nDownload this file to open it with an external viewer.",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFF94A3B8),
                            textAlign = TextAlign.Center
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (errorMessage != null) {
                                TextButton(onClick = { retryKey++ }) {
                                    Icon(Icons.Rounded.Refresh, contentDescription = null, tint = VaultCyan, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Retry", color = VaultCyan)
                                }
                            }
                            Button(
                                onClick = onDownload,
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = VaultIndigo)
                            ) {
                                Icon(Icons.Outlined.Download, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Download File", color = Color.White)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PreviewUnavailableCard(
    message: String,
    onRetry: () -> Unit
) {
    GlassCard(
        modifier = Modifier
            .padding(24.dp)
            .widthIn(max = 380.dp)
            .fillMaxWidth(),
        cornerRadius = 20.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = Color(0xFFCBD5E1),
                textAlign = TextAlign.Center
            )
            TextButton(onClick = onRetry) {
                Icon(Icons.Rounded.Refresh, contentDescription = null, tint = VaultCyan, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Retry", color = VaultCyan)
            }
        }
    }
}

private fun formatMediaTime(ms: Int): String {
    val totalSec = (ms / 1000).coerceAtLeast(0)
    val mins = totalSec / 60
    val secs = totalSec % 60
    return String.format(Locale.US, "%02d:%02d", mins, secs)
}

private fun java.io.InputStream.readNBytesCompat(maxBytes: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buf = ByteArray(8192)
    var remaining = maxBytes
    while (remaining > 0) {
        val n = read(buf, 0, minOf(buf.size, remaining))
        if (n <= 0) break
        out.write(buf, 0, n)
        remaining -= n
    }
    return out.toByteArray()
}
