package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.data.B2ConnectionStatus
import com.example.data.B2ConnectionTestResult
import com.example.data.CloudAccountConfig
import com.example.data.CloudProvider
import com.example.data.ProviderPoolStatus
import com.example.model.VaultFormatters
import com.example.ui.components.GlassCard
import com.example.ui.theme.SkyVaultTheme
import com.example.ui.theme.VaultCyan
import com.example.ui.theme.VaultGold
import com.example.ui.theme.VaultIndigo

@Composable
fun CloudAccountScreen(
    cloudAccounts: Map<CloudProvider, CloudAccountConfig>,
    poolStatuses: List<ProviderPoolStatus>,
    connectionTestResult: B2ConnectionTestResult?,
    isTestingConnection: Boolean,
    testingProvider: CloudProvider? = null,
    onBack: () -> Unit,
    onTestConnection: (CloudAccountConfig) -> Unit,
    onSaveAccount: (CloudAccountConfig) -> Unit,
    onToggleProviderEnabled: (CloudProvider, Boolean) -> Unit,
    onRemoveProvider: (CloudProvider) -> Unit
) {
    BackHandler { onBack() }
    val colors = SkyVaultTheme.colors

    var selectedProvider by remember { mutableStateOf(CloudProvider.ORACLE_OCI) }
    val existing = cloudAccounts[selectedProvider]
    val activeTestResult = poolStatuses.firstOrNull { it.provider == selectedProvider }
        ?.takeIf { it.lastTestStatus != B2ConnectionStatus.IDLE || !it.lastTestMessage.isNullOrBlank() }
        ?.let { B2ConnectionTestResult(it.lastTestStatus, it.lastTestMessage.orEmpty()) }
        ?: connectionTestResult?.takeIf { testingProvider == selectedProvider }

    var keyId by remember(selectedProvider, existing?.keyId) { mutableStateOf(existing?.keyId.orEmpty()) }
    var secretKey by remember(selectedProvider, existing?.secretKey) { mutableStateOf(existing?.secretKey.orEmpty()) }
    var bucketName by remember(selectedProvider, existing?.bucketName) { mutableStateOf(existing?.bucketName.orEmpty()) }
    var endpointUrl by remember(selectedProvider, existing?.endpointUrl) { mutableStateOf(existing?.endpointUrl.orEmpty()) }
    var regionOverride by remember(selectedProvider, existing?.regionOverride) { mutableStateOf(existing?.regionOverride.orEmpty()) }
    var showSecret by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf(false) }

    val totalUsed = poolStatuses.sumOf { it.usedBytes }
    val totalSafe = poolStatuses.filter { it.isConfigured && it.isEnabled }.sumOf { it.safeCapBytes }
        .takeIf { it > 0L } ?: CloudProvider.TOTAL_SAFE_FREE_POOL_BYTES
    val poolFraction = (totalUsed.toFloat() / totalSafe.toFloat()).coerceIn(0f, 1f)

    val draftConfig = CloudAccountConfig(
        provider = selectedProvider,
        keyId = keyId,
        secretKey = secretKey,
        bucketName = bucketName,
        endpointUrl = endpointUrl,
        regionOverride = regionOverride,
        safeCapBytes = selectedProvider.safeCapBytes,
        enabled = existing?.enabled ?: true
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .testTag("cloud_account_screen"),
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
                    IconButton(onClick = onBack, modifier = Modifier.testTag("cloud_account_back_button")) {
                        Icon(
                            Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back",
                            tint = MaterialTheme.colorScheme.onBackground
                        )
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Multi-Cloud Free Pool",
                            style = MaterialTheme.typography.headlineSmall,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            text = "Direct phone-to-S3 • Encrypted before leaving device",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.mutedText
                        )
                    }
                }
            }

            // Combined 38 GB Safe Free Pool Gauge
            item(key = "pool_overview") {
                GlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    cornerRadius = 20.dp,
                    accentBorder = VaultCyan.copy(alpha = 0.4f)
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Combined Safe Pool", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "${VaultFormatters.formatSize(totalUsed)} / ${VaultFormatters.formatGbNumber(totalSafe)} GB",
                                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                color = VaultCyan
                            )
                        }
                        LinearProgressIndicator(
                            progress = { poolFraction },
                            color = VaultCyan,
                            trackColor = VaultCyan.copy(alpha = 0.16f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(7.dp)
                                .clip(CircleShape)
                        )
                        Text(
                            "Combines Oracle Cloud (20 GB free, 19 GB safe cap) + Backblaze B2 (10 GB free, 9.5 GB cap) + Cloudflare R2 (10 GB free, 9.5 GB cap). Uploads auto-route to the bucket with the most safe headroom.",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.mutedText
                        )
                        poolStatuses.forEach { st ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(if (st.isConfigured && st.isEnabled) colors.success else colors.mutedText.copy(alpha = 0.5f))
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        "${st.provider.shortName} (${VaultFormatters.formatGbNumber(st.safeCapBytes)} GB cap)",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                                Text(
                                    if (st.isConfigured) "${VaultFormatters.formatSize(st.usedBytes)} • ${st.fileCount} files" else "Not connected",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (st.isConfigured) colors.success else colors.mutedText
                                )
                            }
                        }
                    }
                }
            }

            // Provider Selector Chips
            item(key = "provider_tabs") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    CloudProvider.remoteProviders.forEach { provider ->
                        val isSel = provider == selectedProvider
                        val configured = cloudAccounts.containsKey(provider)
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = if (isSel) VaultIndigo.copy(alpha = 0.22f) else colors.glassSurface,
                            border = BorderStroke(
                                width = if (isSel) 1.5.dp else 1.dp,
                                color = if (isSel) VaultCyan else colors.glassBorder
                            ),
                            modifier = Modifier.clickable(enabled = !isTestingConnection) { selectedProvider = provider }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = if (configured) Icons.Rounded.CheckCircle else Icons.Rounded.Public,
                                    contentDescription = null,
                                    tint = if (configured) colors.success else if (isSel) VaultCyan else colors.mutedText,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "${provider.shortName} • ${VaultFormatters.formatGbNumber(provider.safeCapBytes)}G",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (isSel) Color.White else MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            }

            // Selected Provider Honest Setup Note & Form
            item(key = "provider_form") {
                GlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 20.dp) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = selectedProvider.displayName,
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                                )
                                Text(
                                    text = selectedProvider.signupNote,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.mutedText
                                )
                            }
                            if (existing != null) {
                                Switch(
                                    checked = existing.enabled,
                                    onCheckedChange = { onToggleProviderEnabled(selectedProvider, it) },
                                    colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = colors.success)
                                )
                            }
                        }

                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = Color(0x1AE5C17B),
                            border = BorderStroke(1.dp, VaultGold.copy(alpha = 0.4f))
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Rounded.Lock, contentDescription = null, tint = VaultGold, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    "Zero-knowledge: ${selectedProvider.shortName} receives ONLY encrypted UUID.enc blobs. Keys are saved in Android Keystore (AES-256-GCM).",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }

                        OutlinedTextField(
                            value = keyId,
                            onValueChange = { keyId = it },
                            label = { Text("Access Key / Key ID") },
                            leadingIcon = { Icon(Icons.Rounded.Key, contentDescription = null, tint = VaultCyan) },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("cloud_account_key_id_input")
                        )

                        OutlinedTextField(
                            value = secretKey,
                            onValueChange = { secretKey = it },
                            label = { Text("Secret Key / Application Key") },
                            leadingIcon = { Icon(Icons.Rounded.Lock, contentDescription = null, tint = VaultIndigo) },
                            trailingIcon = {
                                IconButton(onClick = { showSecret = !showSecret }) {
                                    Icon(
                                        if (showSecret) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                        contentDescription = "Toggle key visibility"
                                    )
                                }
                            },
                            visualTransformation = if (showSecret) VisualTransformation.None else PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("cloud_account_app_key_input")
                        )

                        OutlinedTextField(
                            value = bucketName,
                            onValueChange = { bucketName = it },
                            label = { Text("Private Bucket Name") },
                            leadingIcon = { Icon(Icons.Rounded.Storage, contentDescription = null, tint = VaultCyan) },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("cloud_account_bucket_input")
                        )

                        OutlinedTextField(
                            value = endpointUrl,
                            onValueChange = { endpointUrl = it },
                            label = { Text("HTTPS S3 Endpoint URL") },
                            placeholder = { Text(selectedProvider.endpointHint) },
                            supportingText = {
                                Text("Auto region: ${draftConfig.resolvedRegion} • HTTPS required")
                            },
                            leadingIcon = { Icon(Icons.Rounded.Link, contentDescription = null, tint = VaultIndigo) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("cloud_account_endpoint_input")
                        )

                        OutlinedTextField(
                            value = regionOverride,
                            onValueChange = { regionOverride = it },
                            label = { Text("Region Override (optional)") },
                            placeholder = { Text(selectedProvider.defaultRegion) },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        )

                        if (isTestingConnection || activeTestResult != null) {
                            val status = if (isTestingConnection) B2ConnectionStatus.TESTING else (activeTestResult?.status ?: B2ConnectionStatus.IDLE)
                            val sColor = when (status) {
                                B2ConnectionStatus.CONNECTED -> colors.success
                                B2ConnectionStatus.TESTING -> VaultCyan
                                B2ConnectionStatus.IDLE -> colors.mutedText
                                else -> colors.danger
                            }
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = sColor.copy(alpha = 0.14f),
                                border = BorderStroke(1.dp, sColor.copy(alpha = 0.4f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    if (isTestingConnection) {
                                        CircularProgressIndicator(color = VaultCyan, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                                    } else {
                                        Icon(
                                            if (status == B2ConnectionStatus.CONNECTED) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                                            contentDescription = null,
                                            tint = sColor
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Text(
                                        text = if (isTestingConnection) "Testing ${(testingProvider ?: selectedProvider).shortName}…" else activeTestResult?.message.orEmpty(),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = { onTestConnection(draftConfig) },
                                enabled = !isTestingConnection,
                                shape = RoundedCornerShape(14.dp),
                                border = BorderStroke(1.dp, VaultCyan.copy(alpha = 0.6f)),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(50.dp)
                            ) {
                                Icon(Icons.Rounded.NetworkCheck, contentDescription = null, tint = VaultCyan, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Test", color = VaultCyan)
                            }
                            Button(
                                onClick = { onSaveAccount(draftConfig) },
                                enabled = !isTestingConnection,
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = VaultIndigo),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(50.dp)
                            ) {
                                Icon(Icons.Rounded.CloudDone, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Save & Encrypt", color = Color.White)
                            }
                        }
                    }
                }
            }

            if (existing != null) {
                item(key = "remove_provider") {
                    OutlinedButton(
                        onClick = { confirmRemove = true },
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, colors.danger.copy(alpha = 0.55f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                    ) {
                        Icon(Icons.Rounded.DeleteOutline, contentDescription = null, tint = colors.danger, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Remove ${selectedProvider.shortName} Keys", color = colors.danger)
                    }
                }
            }
        }
    }

    if (confirmRemove) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text("Remove ${selectedProvider.shortName} credentials?") },
            text = {
                Text("Clears the encrypted API keys from this phone. Encrypted blobs inside your ${selectedProvider.shortName} bucket are not deleted.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmRemove = false
                        onRemoveProvider(selectedProvider)
                    }
                ) {
                    Text("Remove", color = colors.danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmRemove = false }) { Text("Cancel") }
            }
        )
    }
}
