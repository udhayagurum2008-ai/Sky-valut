package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.model.VaultFileType
import com.example.ui.theme.SkyVaultTheme
import com.example.ui.theme.VaultCyan
import com.example.ui.theme.VaultIndigo
import kotlinx.coroutines.delay

@Composable
fun VaultAtmosphereBackground(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val isDark = SkyVaultTheme.colors.isDark
    val bgColor = MaterialTheme.colorScheme.background

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(bgColor)
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        VaultIndigo.copy(alpha = if (isDark) 0.22f else 0.08f),
                        Color.Transparent
                    ),
                    center = Offset(size.width * 0.15f, size.height * 0.08f),
                    radius = size.width * 0.9f
                ),
                center = Offset(size.width * 0.15f, size.height * 0.08f),
                radius = size.width * 0.9f
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        VaultCyan.copy(alpha = if (isDark) 0.16f else 0.07f),
                        Color.Transparent
                    ),
                    center = Offset(size.width * 0.88f, size.height * 0.35f),
                    radius = size.width * 0.85f
                ),
                center = Offset(size.width * 0.88f, size.height * 0.35f),
                radius = size.width * 0.85f
            )
        }
        content()
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 16.dp,
    selected: Boolean = false,
    accentBorder: Color? = null,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = SkyVaultTheme.colors
    val shape = RoundedCornerShape(cornerRadius)
    val borderColor = when {
        selected -> MaterialTheme.colorScheme.primary
        accentBorder != null -> accentBorder
        else -> colors.glassBorder
    }
    val borderWidth = if (selected) 2.dp else 1.dp

    val containerModifier = modifier
        .shadow(
            elevation = if (colors.isDark) 10.dp else 8.dp,
            shape = shape,
            ambientColor = colors.shadowTint,
            spotColor = colors.shadowTint
        )
        .clip(shape)
        .background(
            brush = Brush.linearGradient(
                colors = listOf(
                    colors.glassSurfaceStrong,
                    colors.glassSurface
                )
            )
        )
        .border(BorderStroke(borderWidth, borderColor), shape)
        .let { base ->
            if (onClick != null || onLongClick != null) {
                base.combinedClickable(
                    onClick = { onClick?.invoke() },
                    onLongClick = { onLongClick?.invoke() }
                )
            } else {
                base
            }
        }

    Column(modifier = containerModifier, content = content)
}

@Composable
fun StaggeredEntrance(
    index: Int,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val reduceMotion = SkyVaultTheme.reduceMotion
    var visible by remember { mutableStateOf(reduceMotion) }

    LaunchedEffect(reduceMotion, index) {
        if (reduceMotion) {
            visible = true
        } else {
            delay((index.coerceAtMost(8) * 35L))
            visible = true
        }
    }

    if (reduceMotion) {
        Box(modifier = modifier) { content() }
    } else {
        AnimatedVisibility(
            visible = visible,
            modifier = modifier,
            enter = fadeIn(tween(260, easing = FastOutSlowInEasing)) +
                slideInVertically(
                    animationSpec = tween(280, easing = FastOutSlowInEasing),
                    initialOffsetY = { it / 5 }
                )
        ) {
            content()
        }
    }
}

@Composable
fun SkyVaultLogoCanvas(
    progress: Float,
    modifier: Modifier = Modifier,
    strokeWidthDp: Dp = 4.dp
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val strokePx = strokeWidthDp.toPx()

        val cloudPath = Path().apply {
            // Smooth geometric cloud silhouette centered in the canvas
            moveTo(w * 0.25f, h * 0.72f)
            lineTo(w * 0.76f, h * 0.72f)
            cubicTo(
                w * 0.90f, h * 0.72f,
                w * 0.94f, h * 0.50f,
                w * 0.79f, h * 0.45f
            )
            cubicTo(
                w * 0.79f, h * 0.22f,
                w * 0.48f, h * 0.14f,
                w * 0.37f, h * 0.33f
            )
            cubicTo(
                w * 0.22f, h * 0.29f,
                w * 0.08f, h * 0.43f,
                w * 0.12f, h * 0.58f
            )
            cubicTo(
                w * 0.14f, h * 0.67f,
                w * 0.19f, h * 0.72f,
                w * 0.25f, h * 0.72f
            )
            close()
        }

        val vaultShieldPath = Path().apply {
            // Inner padlock / vault emblem
            moveTo(w * 0.43f, h * 0.49f)
            lineTo(w * 0.43f, h * 0.43f)
            cubicTo(
                w * 0.43f, h * 0.35f,
                w * 0.57f, h * 0.35f,
                w * 0.57f, h * 0.43f
            )
            lineTo(w * 0.57f, h * 0.49f)
            moveTo(w * 0.39f, h * 0.49f)
            lineTo(w * 0.61f, h * 0.49f)
            lineTo(w * 0.61f, h * 0.64f)
            lineTo(w * 0.39f, h * 0.64f)
            close()
        }

        val brush = Brush.linearGradient(
            colors = listOf(VaultIndigo, VaultCyan),
            start = Offset(0f, h),
            end = Offset(w, 0f)
        )

        val clamped = progress.coerceIn(0f, 1f)
        val cloudPhase = (clamped / 0.72f).coerceIn(0f, 1f)
        val lockPhase = ((clamped - 0.58f) / 0.42f).coerceIn(0f, 1f)
        val fillAlpha = ((clamped - 0.75f) / 0.25f).coerceIn(0f, 1f) * 0.18f

        if (fillAlpha > 0f) {
            drawPath(
                path = cloudPath,
                brush = Brush.linearGradient(
                    colors = listOf(
                        VaultIndigo.copy(alpha = fillAlpha),
                        VaultCyan.copy(alpha = fillAlpha)
                    )
                )
            )
        }

        val measureCloud = PathMeasure().apply { setPath(cloudPath, false) }
        val drawnCloud = Path()
        measureCloud.getSegment(0f, measureCloud.length * cloudPhase, drawnCloud, true)
        drawPath(
            path = drawnCloud,
            brush = brush,
            style = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )

        if (lockPhase > 0f) {
            val measureLock = PathMeasure().apply { setPath(vaultShieldPath, false) }
            val drawnLock = Path()
            measureLock.getSegment(0f, measureLock.length * lockPhase, drawnLock, true)
            drawPath(
                path = drawnLock,
                brush = Brush.linearGradient(listOf(VaultCyan, Color.White)),
                style = Stroke(width = strokePx * 0.72f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
        }
    }
}

@Composable
fun SuccessTickBadge(
    modifier: Modifier = Modifier,
    size: Dp = 28.dp
) {
    val reduceMotion = SkyVaultTheme.reduceMotion
    val successColor = SkyVaultTheme.colors.success
    var started by remember { mutableStateOf(reduceMotion) }

    LaunchedEffect(reduceMotion) {
        started = true
    }

    val drawProgress by animateFloatAsState(
        targetValue = if (started) 1f else 0f,
        animationSpec = tween(durationMillis = if (reduceMotion) 0 else 420, easing = FastOutSlowInEasing),
        label = "success_tick"
    )

    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(successColor.copy(alpha = 0.16f)),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(size * 0.56f)) {
            val checkPath = Path().apply {
                moveTo(this@Canvas.size.width * 0.12f, this@Canvas.size.height * 0.54f)
                lineTo(this@Canvas.size.width * 0.40f, this@Canvas.size.height * 0.80f)
                lineTo(this@Canvas.size.width * 0.88f, this@Canvas.size.height * 0.22f)
            }
            val pm = PathMeasure().apply { setPath(checkPath, false) }
            val partial = Path()
            pm.getSegment(0f, pm.length * drawProgress, partial, true)
            drawPath(
                path = partial,
                color = successColor,
                style = Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
        }
    }
}

@Composable
fun ShimmerBox(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 12.dp
) {
    val colors = SkyVaultTheme.colors
    val reduceMotion = SkyVaultTheme.reduceMotion

    val brush = if (reduceMotion) {
        Brush.linearGradient(listOf(colors.shimmerBase, colors.shimmerBase))
    } else {
        val transition = rememberInfiniteTransition(label = "shimmer")
        val offset by transition.animateFloat(
            initialValue = -300f,
            targetValue = 900f,
            animationSpec = infiniteRepeatable(
                animation = tween(1100, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "shimmer_x"
        )
        Brush.linearGradient(
            colors = listOf(colors.shimmerBase, colors.shimmerHighlight, colors.shimmerBase),
            start = Offset(offset, 0f),
            end = Offset(offset + 280f, 180f)
        )
    }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(cornerRadius))
            .background(brush)
    )
}

@Composable
fun SkyVaultBrandEmblem(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 24.dp
) {
    val shape = RoundedCornerShape(cornerRadius)
    Box(
        modifier = modifier
            .shadow(16.dp, shape, ambientColor = VaultIndigo, spotColor = VaultCyan)
            .clip(shape)
            .border(
                BorderStroke(
                    1.2.dp,
                    Brush.linearGradient(
                        listOf(
                            Color(0x8822D3EE),
                            Color(0x666E77FF),
                            Color(0x66E5C17B)
                        )
                    )
                ),
                shape
            )
            .background(Color(0xFF050814)),
        contentAlignment = Alignment.Center
    ) {
        Image(
            painter = painterResource(id = R.drawable.ic_skyvault_logo),
            contentDescription = "SkyVault Logo",
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )
    }
}

@Composable
fun EmptyVaultState(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null
) {
    val colors = SkyVaultTheme.colors

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = Color(0xFF070B18),
            border = BorderStroke(1.dp, colors.glassBorder),
            shadowElevation = 14.dp,
            modifier = Modifier.size(172.dp)
        ) {
            Image(
                painter = painterResource(id = R.drawable.img_empty_vault),
                contentDescription = title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
        Spacer(modifier = Modifier.height(20.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.mutedText,
            textAlign = TextAlign.Center
        )
        if (actionLabel != null && onAction != null) {
            Spacer(modifier = Modifier.height(20.dp))
            Button(
                onClick = onAction,
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
            ) {
                Text(text = actionLabel, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

@Composable
fun fileTypeColor(type: VaultFileType): Color {
    val c = SkyVaultTheme.colors
    return when (type) {
        VaultFileType.PHOTO -> c.photoAccent
        VaultFileType.VIDEO -> c.videoAccent
        VaultFileType.DOCUMENT -> c.documentAccent
        VaultFileType.AUDIO -> c.audioAccent
        VaultFileType.FOLDER -> c.folderAccent
        VaultFileType.ARCHIVE -> c.archiveAccent
    }
}

@Composable
fun FileThumbnailBox(
    fileType: VaultFileType,
    thumbnailRes: Int?,
    localUri: String?,
    contentDescription: String,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 12.dp,
    showDataSaverThumbnail: Boolean = true,
    remoteThumbnailUrl: String? = null
) {
    val accent = fileTypeColor(fileType)
    val shape = RoundedCornerShape(cornerRadius)
    val imageModel = when {
        !showDataSaverThumbnail -> null
        !remoteThumbnailUrl.isNullOrBlank() -> remoteThumbnailUrl
        !localUri.isNullOrBlank() && (fileType == VaultFileType.PHOTO || fileType == VaultFileType.VIDEO) -> localUri
        else -> null
    }

    Box(
        modifier = modifier
            .clip(shape)
            .background(accent.copy(alpha = 0.14f))
            .border(1.dp, accent.copy(alpha = 0.25f), shape),
        contentAlignment = Alignment.Center
    ) {
        when {
            imageModel != null -> {
                AsyncImage(
                    model = imageModel,
                    contentDescription = contentDescription,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
            showDataSaverThumbnail && thumbnailRes != null -> {
                Image(
                    painter = painterResource(id = thumbnailRes),
                    contentDescription = contentDescription,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
            else -> {
                val icon = when (fileType) {
                    VaultFileType.PHOTO -> Icons.Rounded.Image
                    VaultFileType.VIDEO -> Icons.Rounded.Videocam
                    VaultFileType.DOCUMENT -> Icons.Rounded.Description
                    VaultFileType.AUDIO -> Icons.Rounded.AudioFile
                    VaultFileType.FOLDER -> Icons.Rounded.Folder
                    VaultFileType.ARCHIVE -> Icons.Rounded.FolderZip
                }
                Icon(
                    imageVector = icon,
                    contentDescription = contentDescription,
                    tint = accent,
                    modifier = Modifier.size(26.dp)
                )
            }
        }

        if (fileType == VaultFileType.VIDEO && (thumbnailRes != null || imageModel != null)) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.28f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.PlayCircle,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.92f),
                    modifier = Modifier.size(28.dp)
                )
            }
        }
    }
}
