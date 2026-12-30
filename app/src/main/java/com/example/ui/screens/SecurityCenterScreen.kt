package com.example.ui.screens

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.ScreenshotMonitor
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.security.AutoLockTimeout
import com.example.ui.components.GlassCard
import com.example.ui.theme.SkyVaultTheme
import com.example.ui.theme.VaultCyan
import com.example.ui.theme.VaultGold
import com.example.ui.theme.VaultIndigo
import kotlinx.coroutines.launch

@Composable
fun SecurityCenterScreen(
    keyFingerprint: String?,
    isBiometricEnabled: Boolean,
    isFlagSecureEnabled: Boolean,
    isAutoOrganizeEnabled: Boolean,
    autoLockTimeout: AutoLockTimeout,
    onBack: () -> Unit,
    onToggleBiometric: (Boolean) -> Unit,
    onToggleFlagSecure: (Boolean) -> Unit,
    onToggleAutoOrganize: (Boolean) -> Unit,
    onSelectAutoLockTimeout: (AutoLockTimeout) -> Unit,
    onChangePassword: suspend (current: String, next: String) -> Result<Unit>,
    onLockNow: () -> Unit
) {
    BackHandler { onBack() }
    val colors = SkyVaultTheme.colors
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var showChangePassword by remember { mutableStateOf(false) }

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
            item(key = "sec_header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back",
                            tint = MaterialTheme.colorScheme.onBackground
                        )
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Column {
                        Text(
                            text = "Zero-Knowledge Security",
                            style = MaterialTheme.typography.headlineSmall,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            text = "No cloud provider can decrypt your vault",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.mutedText
                        )
                    }
                }
            }

            item(key = "sec_proof") {
                GlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    cornerRadius = 20.dp,
                    accentBorder = VaultGold.copy(alpha = 0.5f)
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(Icons.Rounded.Shield, contentDescription = null, tint = VaultGold, modifier = Modifier.size(28.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Client-Side AES-256-GCM Active", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                                Text(
                                    "Key Fingerprint: ${keyFingerprint ?: "—"}",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                    color = VaultGold
                                )
                            }
                        }
                        HorizontalDivider(color = colors.subtleDivider)
                        SecurityGuaranteeRow("Files encrypted in 4 MB AEAD chunks before upload")
                        SecurityGuaranteeRow("Filenames, folders & thumbnails encrypted locally")
                        SecurityGuaranteeRow("Buckets store only random UUID.enc blobs")
                        SecurityGuaranteeRow("Public share links disabled — zero outside access")
                        SecurityGuaranteeRow("Decrypted previews wiped immediately on lock")
                    }
                }
            }

            item(key = "sec_controls") {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        SecToggleItem(
                            icon = Icons.Rounded.Fingerprint,
                            title = "Fingerprint / Face Unlock",
                            subtitle = "Hardware-backed Android Keystore wrapper for faster unlock",
                            checked = isBiometricEnabled,
                            onCheckedChange = onToggleBiometric
                        )
                        HorizontalDivider(color = colors.subtleDivider, modifier = Modifier.padding(horizontal = 16.dp))
                        SecToggleItem(
                            icon = Icons.Rounded.ScreenshotMonitor,
                            title = "Block Screenshots & Recording",
                            subtitle = "Enables Android FLAG_SECURE & hides app preview in Recents",
                            checked = isFlagSecureEnabled,
                            onCheckedChange = onToggleFlagSecure
                        )
                        HorizontalDivider(color = colors.subtleDivider, modifier = Modifier.padding(horizontal = 16.dp))
                        SecToggleItem(
                            icon = Icons.Rounded.AutoAwesome,
                            title = "Auto-Organize New Uploads",
                            subtitle = "Sorts IDs, receipts, scans, media & docs neatly on-device",
                            checked = isAutoOrganizeEnabled,
                            onCheckedChange = onToggleAutoOrganize
                        )
                    }
                }
            }

            item(key = "sec_autolock") {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text("Auto-Lock Timing", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                        Text(
                            "Clears keys from RAM and wipes decrypted preview caches whenever SkyVault locks.",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.mutedText
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            AutoLockTimeout.entries.forEach { option ->
                                val selected = option == autoLockTimeout
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (selected) VaultCyan.copy(alpha = 0.14f) else Color.Transparent,
                                    border = BorderStroke(
                                        if (selected) 1.5.dp else 1.dp,
                                        if (selected) VaultCyan else colors.glassBorder
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onSelectAutoLockTimeout(option) }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(option.label, style = MaterialTheme.typography.titleSmall)
                                        if (selected) {
                                            Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = VaultCyan, modifier = Modifier.size(18.dp))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            item(key = "sec_actions") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(
                        onClick = { showChangePassword = true },
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, VaultIndigo.copy(alpha = 0.6f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                    ) {
                        Icon(Icons.Rounded.Key, contentDescription = null, tint = VaultIndigo, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Change Master Password (Zero Re-upload)", color = MaterialTheme.colorScheme.onSurface)
                    }
                    Button(
                        onClick = onLockNow,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = colors.danger),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                    ) {
                        Icon(Icons.Rounded.Lock, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Lock Vault & Wipe Temp Cache", color = Color.White)
                    }
                }
            }

            item(key = "sec_honest_note") {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Icon(Icons.Rounded.VisibilityOff, contentDescription = null, tint = colors.mutedText, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            "Honest note: Oracle, Backblaze & Cloudflare cannot read your file contents or filenames, though they can still see rough encrypted blob sizes, total bytes stored, upload times, and your IP address.",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.mutedText
                        )
                    }
                }
            }
        }
    }

    if (showChangePassword) {
        var currentPw by remember { mutableStateOf("") }
        var newPw by remember { mutableStateOf("") }
        var confirmPw by remember { mutableStateOf("") }
        var err by remember { mutableStateOf<String?>(null) }
        var isUpdating by remember { mutableStateOf(false) }

        AlertDialog(
            onDismissRequest = { if (!isUpdating) showChangePassword = false },
            title = { Text("Change Master Password") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Re-wraps your encryption key immediately without re-uploading any cloud files.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.mutedText
                    )
                    OutlinedTextField(
                        value = currentPw,
                        onValueChange = { currentPw = it; err = null },
                        label = { Text("Current Password") },
                        enabled = !isUpdating,
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = newPw,
                        onValueChange = { newPw = it; err = null },
                        label = { Text("New Password") },
                        enabled = !isUpdating,
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = confirmPw,
                        onValueChange = { confirmPw = it; err = null },
                        label = { Text("Confirm New Password") },
                        enabled = !isUpdating,
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true
                    )
                    err?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = colors.danger) }
                }
            },
            confirmButton = {
                Button(
                    enabled = !isUpdating,
                    onClick = {
                        if (newPw != confirmPw) {
                            err = "New passwords do not match."
                            return@Button
                        }
                        isUpdating = true
                        err = null
                        val curCopy = currentPw
                        val nextCopy = newPw
                        scope.launch {
                            val res = onChangePassword(curCopy, nextCopy)
                            isUpdating = false
                            res.onSuccess { showChangePassword = false }
                                .onFailure { e -> err = e.message ?: "Failed to update password." }
                        }
                    }
                ) {
                    if (isUpdating) {
                        androidx.compose.material3.CircularProgressIndicator(
                            color = Color.White,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Updating…")
                    } else {
                        Text("Update")
                    }
                }
            },
            dismissButton = {
                TextButton(enabled = !isUpdating, onClick = { showChangePassword = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun SecurityGuaranteeRow(label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = SkyVaultTheme.colors.success, modifier = Modifier.size(16.dp))
        Spacer(modifier = Modifier.width(8.dp))
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun SecToggleItem(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val colors = SkyVaultTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = VaultCyan, modifier = Modifier.size(22.dp))
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold))
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = colors.mutedText)
        }
        Spacer(modifier = Modifier.width(8.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = VaultCyan)
        )
    }
}
