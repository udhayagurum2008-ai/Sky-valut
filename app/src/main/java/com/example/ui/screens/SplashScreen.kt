package com.example.ui.screens

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.ui.components.SkyVaultBrandEmblem
import com.example.ui.theme.SkyVaultTheme
import com.example.ui.theme.VaultCyan
import com.example.ui.theme.VaultDarkBg
import com.example.ui.theme.VaultGold
import com.example.ui.theme.VaultIndigo
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Luxury vault-door opening sequence with counter-rotating precision security rings,
 * breathing sapphire/cyan/gold aura, and custom SkyVault glass-shield emblem.
 */
@Composable
fun SplashScreen(
    onFinished: () -> Unit
) {
    val reduceMotion = SkyVaultTheme.reduceMotion
    val emblemScale = remember { Animatable(if (reduceMotion) 1f else 0.72f) }
    val ringProgress = remember { Animatable(if (reduceMotion) 1f else 0f) }
    val dialRotation = remember { Animatable(0f) }
    val textAlpha = remember { Animatable(if (reduceMotion) 1f else 0f) }

    LaunchedEffect(reduceMotion) {
        if (reduceMotion) {
            delay(500L)
            onFinished()
        } else {
            launch {
                emblemScale.animateTo(
                    targetValue = 1f,
                    animationSpec = spring(dampingRatio = 0.68f, stiffness = 240f)
                )
            }
            launch {
                dialRotation.animateTo(
                    targetValue = 120f,
                    animationSpec = tween(durationMillis = 1550, easing = FastOutSlowInEasing)
                )
            }
            ringProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 1200, easing = FastOutSlowInEasing)
            )
            textAlpha.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 360, easing = FastOutSlowInEasing)
            )
            delay(360L)
            onFinished()
        }
    }

    val auraPulse = if (reduceMotion) 1f else {
        val transition = rememberInfiniteTransition(label = "splash_aura")
        val p by transition.animateFloat(
            initialValue = 0.85f,
            targetValue = 1.08f,
            animationSpec = infiniteRepeatable(
                animation = tween(2200, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "aura_pulse"
        )
        p
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color(0xFF040610), VaultDarkBg, Color(0xFF09122B), VaultDarkBg)
                )
            )
            .testTag("splash_screen"),
        contentAlignment = Alignment.Center
    ) {
        // Ambient radial aurora glow + counter-rotating precision vault dial rings
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height * 0.44f)
            val baseRadius = size.minDimension * 0.56f * auraPulse

            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        VaultIndigo.copy(alpha = 0.36f * ringProgress.value),
                        VaultCyan.copy(alpha = 0.16f * ringProgress.value),
                        Color.Transparent
                    ),
                    center = center,
                    radius = baseRadius
                ),
                center = center,
                radius = baseRadius
            )

            // Outer gold/cyan precision vault ticks
            val outerR = 112.dp.toPx()
            rotate(degrees = dialRotation.value, pivot = center) {
                drawArc(
                    brush = Brush.sweepGradient(
                        listOf(Color.Transparent, VaultCyan.copy(alpha = 0.65f), VaultGold.copy(alpha = 0.72f), Color.Transparent),
                        center = center
                    ),
                    startAngle = -90f,
                    sweepAngle = 290f * ringProgress.value,
                    useCenter = false,
                    topLeft = Offset(center.x - outerR, center.y - outerR),
                    size = Size(outerR * 2f, outerR * 2f),
                    style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round)
                )
            }

            // Counter-rotating inner sapphire security arc
            val innerR = 96.dp.toPx()
            rotate(degrees = -dialRotation.value * 1.4f, pivot = center) {
                drawArc(
                    color = VaultIndigo.copy(alpha = 0.5f * ringProgress.value),
                    startAngle = 35f,
                    sweepAngle = 120f * ringProgress.value,
                    useCenter = false,
                    topLeft = Offset(center.x - innerR, center.y - innerR),
                    size = Size(innerR * 2f, innerR * 2f),
                    style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round)
                )
                drawArc(
                    color = VaultGold.copy(alpha = 0.45f * ringProgress.value),
                    startAngle = 215f,
                    sweepAngle = 100f * ringProgress.value,
                    useCenter = false,
                    topLeft = Offset(center.x - innerR, center.y - innerR),
                    size = Size(innerR * 2f, innerR * 2f),
                    style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round)
                )
            }
        }

        Column(
            modifier = Modifier
                .systemBarsPadding()
                .padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Box(
                modifier = Modifier
                    .size(168.dp)
                    .graphicsLayer {
                        scaleX = emblemScale.value
                        scaleY = emblemScale.value
                        alpha = ringProgress.value.coerceIn(0.15f, 1f)
                    },
                contentAlignment = Alignment.Center
            ) {
                SkyVaultBrandEmblem(
                    modifier = Modifier.size(134.dp),
                    cornerRadius = 34.dp
                )
            }

            Spacer(modifier = Modifier.height(26.dp))

            Text(
                text = stringResource(id = R.string.app_name),
                style = MaterialTheme.typography.displaySmall.copy(
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.8).sp
                ),
                color = Color.White,
                modifier = Modifier.graphicsLayer {
                    alpha = textAlpha.value
                    translationY = (1f - textAlpha.value) * 20f
                }
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = stringResource(id = R.string.splash_tagline),
                style = MaterialTheme.typography.bodyMedium,
                color = Color(0xFF94A3B8),
                modifier = Modifier.graphicsLayer { alpha = textAlpha.value }
            )
            Spacer(modifier = Modifier.height(16.dp))
            Surface(
                shape = CircleShape,
                color = Color(0x22E5C17B),
                border = BorderStroke(1.dp, VaultGold.copy(alpha = 0.45f)),
                modifier = Modifier.graphicsLayer { alpha = textAlpha.value }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Shield,
                        contentDescription = null,
                        tint = VaultGold,
                        modifier = Modifier.size(13.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "AES-256-GCM • CLIENT-SIDE KEYS ONLY",
                        style = MaterialTheme.typography.labelSmall.copy(
                            letterSpacing = 0.8.sp,
                            fontWeight = FontWeight.SemiBold
                        ),
                        color = Color(0xFFF3DEC0)
                    )
                }
            }
        }
    }
}
