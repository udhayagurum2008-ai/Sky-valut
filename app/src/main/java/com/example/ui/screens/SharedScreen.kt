package com.example.ui.screens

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.model.ShareExpiryOption
import com.example.model.VaultItem
import com.example.ui.components.GlassCard
import com.example.ui.theme.SkyVaultTheme
import com.example.ui.theme.VaultCyan
import com.example.ui.theme.VaultGold
import com.example.ui.theme.VaultIndigo

/**
 * Privacy & Controlled Sharing tab.
 * Under SkyVault's strict Zero-Knowledge mandate, NO public unencrypted bucket links are created.
 * External sharing is allowed only by explicitly decrypting a single copy to share via Android's sheet.
 */
@Composable
fun SharedScreen(
    sharedItems: List<VaultItem>,
    showThumbnails: Boolean,
    keyFingerprint: String?,
    encryptedFileCount: Int,
    connectedProviderCount: Int,
    onToggleEnabled: (String, Boolean) -> Unit,
    onChangeExpiry: (String, ShareExpiryOption) -> Unit,
    onRevoke: (String) -> Unit,
    onCopyLink: (String) -> Unit,
    onPreviewItem: (VaultItem) -> Unit,
    onGoToFiles: () -> Unit,
    onOpenSecurityCenter: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val colors = SkyVaultTheme.colors

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .widthIn(max = 680.dp)
                .fillMaxSize()
                .padding(horizontal = 16.dp)
                .testTag("shared_screen"),
            contentPadding = PaddingValues(top = 12.dp, bottom = 104.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item(key = "privacy_header") {
                Column {
                    Text(
                        text = "Privacy Shield",
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Zero outside access enforced — public cloud URLs are disabled.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.mutedText
                    )
                }
            }

            item(key = "privacy_status_hero") {
                GlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    cornerRadius = 22.dp,
                    accentBorder = VaultGold.copy(alpha = 0.5f)
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(52.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(VaultGold.copy(alpha = 0.16f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Rounded.Shield, contentDescription = null, tint = VaultGold, modifier = Modifier.size(30.dp))
                            }
                            Spacer(modifier = Modifier.width(14.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Sealed Zero-Knowledge Vault",
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "$encryptedFileCount file${if (encryptedFileCount == 1) "" else "s"} encrypted • $connectedProviderCount cloud bucket${if (connectedProviderCount == 1) "" else "s"} connected",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.mutedText
                                )
                            }
                        }

                        keyFingerprint?.let { fp ->
                            Surface(
                                shape = CircleShape,
                                color = Color(0x22E5C17B),
                                border = BorderStroke(1.dp, VaultGold.copy(alpha = 0.4f))
                            ) {
                                Text(
                                    text = "AES-256-GCM Key ID: $fp",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                    color = VaultGold,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                                )
                            }
                        }

                        Button(
                            onClick = onOpenSecurityCenter,
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = VaultIndigo),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                        ) {
                            Icon(Icons.Rounded.Security, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Manage Security & Lock Controls", color = Color.White)
                        }
                    }
                }
            }

            item(key = "privacy_comparison") {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = "What Cloud Companies Can See",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        AccessBlockRow(Icons.Rounded.Block, "Oracle, Backblaze & Cloudflare", "Blocked from reading photos, videos, PDFs, or filenames — only unreadable UUID.enc blobs exist.", colors.success)
                        AccessBlockRow(Icons.Rounded.CloudOff, "Public Share Links", "Strictly disabled. Nobody on the internet can open a file using a URL.", colors.success)
                        AccessBlockRow(Icons.Rounded.Lock, "Encrypted Local Metadata", "Real filenames, folders, and categories stay encrypted inside index_v2.enc.", colors.success)
                        AccessBlockRow(Icons.Rounded.CheckCircle, "Controlled Local Export", "To share one file, open it and tap Download or Share — decrypted on-device only for that action.", VaultCyan)
                    }
                }
            }

            item(key = "privacy_browse_cta") {
                OutlinedButton(
                    onClick = onGoToFiles,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, VaultCyan.copy(alpha = 0.55f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                ) {
                    Text("Browse Encrypted Vault Files", color = VaultCyan)
                }
            }
        }
    }
}

@Composable
private fun AccessBlockRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    tint: Color
) {
    Row(verticalAlignment = Alignment.Top) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp).padding(top = 2.dp))
        Spacer(modifier = Modifier.width(10.dp))
        Column {
            Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = SkyVaultTheme.colors.mutedText)
        }
    }
}
