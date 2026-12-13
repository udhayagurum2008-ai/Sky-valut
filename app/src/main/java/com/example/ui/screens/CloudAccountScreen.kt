package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.B2ConnectionStatus
import com.example.data.B2ConnectionTestResult
import com.example.data.B2Credentials
import com.example.ui.components.GlassCard
import com.example.ui.theme.SkyVaultTheme
import com.example.ui.theme.VaultCyan
import com.example.ui.theme.VaultIndigo

@Composable
fun CloudAccountScreen(
    initialCredentials: B2Credentials?,
    connectionTestResult: B2ConnectionTestResult?,
    isTestingConnection: Boolean,
    onBack: () -> Unit,
    onTestConnection: (B2Credentials) -> Unit,
    onSaveCredentials: (B2Credentials) -> Unit,
    onClearCredentials: () -> Unit
) {
    BackHandler { onBack() }

    val colors = SkyVaultTheme.colors

    var keyId by remember(initialCredentials) { mutableStateOf(initialCredentials?.keyId.orEmpty()) }
    var appKey by remember(initialCredentials) { mutableStateOf(initialCredentials?.appKey.orEmpty()) }
    var bucketName by remember(initialCredentials) { mutableStateOf(initialCredentials?.bucketName.orEmpty()) }
    var endpointUrl by remember(initialCredentials) {
        mutableStateOf(initialCredentials?.endpointUrl.orEmpty())
    }
    var showAppKey by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }

    val draftCredentials = B2Credentials(
        keyId = keyId,
        appKey = appKey,
        bucketName = bucketName,
        endpointUrl = endpointUrl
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
            item(key = "cloud_account_header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("cloud_account_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back",
                            tint = MaterialTheme.colorScheme.onBackground
                        )
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(id = R.string.settings_cloud_account_title),
                            style = MaterialTheme.typography.headlineSmall,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            text = "Backblaze B2 (S3-Compatible API)",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.mutedText
                        )
                    }
                }
            }

            item(key = "cloud_account_security_banner") {
                GlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    accentBorder = VaultCyan.copy(alpha = 0.4f)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Lock,
                            contentDescription = null,
                            tint = VaultCyan,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = "Credentials are encrypted on-device with Android Keystore (AES-256-GCM) and excluded from cloud backups. Files stream directly between your device and Backblaze B2.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }

            item(key = "cloud_account_form") {
                GlassCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 20.dp) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        OutlinedTextField(
                            value = keyId,
                            onValueChange = { keyId = it },
                            label = { Text(stringResource(id = R.string.cloud_account_key_id)) },
                            placeholder = { Text("004xxxxxxxxxxxxxxx0000000001") },
                            leadingIcon = {
                                Icon(Icons.Rounded.Key, contentDescription = null, tint = VaultCyan)
                            },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("cloud_account_key_id_input")
                        )

                        OutlinedTextField(
                            value = appKey,
                            onValueChange = { appKey = it },
                            label = { Text(stringResource(id = R.string.cloud_account_app_key)) },
                            placeholder = { Text("K004xxxxxxxxxxxxxxxxxxxxxxxxxxx") },
                            leadingIcon = {
                                Icon(Icons.Rounded.Lock, contentDescription = null, tint = VaultIndigo)
                            },
                            trailingIcon = {
                                IconButton(
                                    onClick = { showAppKey = !showAppKey },
                                    modifier = Modifier.testTag("cloud_account_toggle_app_key_visibility")
                                ) {
                                    Icon(
                                        imageVector = if (showAppKey) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                        contentDescription = if (showAppKey) "Hide Application Key" else "Show Application Key"
                                    )
                                }
                            },
                            visualTransformation = if (showAppKey) {
                                VisualTransformation.None
                            } else {
                                PasswordVisualTransformation()
                            },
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
                            label = { Text(stringResource(id = R.string.cloud_account_bucket)) },
                            placeholder = { Text("my-private-skyvault") },
                            leadingIcon = {
                                Icon(Icons.Rounded.Storage, contentDescription = null, tint = VaultCyan)
                            },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("cloud_account_bucket_input")
                        )

                        OutlinedTextField(
                            value = endpointUrl,
                            onValueChange = { endpointUrl = it },
                            label = { Text(stringResource(id = R.string.cloud_account_endpoint)) },
                            placeholder = { Text("https://s3.us-west-004.backblazeb2.com") },
                            supportingText = {
                                val region = draftCredentials.region
                                Text("Example: https://s3.us-west-004.backblazeb2.com • Region: $region")
                            },
                            leadingIcon = {
                                Icon(Icons.Rounded.Link, contentDescription = null, tint = VaultIndigo)
                            },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("cloud_account_endpoint_input")
                        )

                        // Connection status feedback card
                        if (isTestingConnection || connectionTestResult != null) {
                            val status = if (isTestingConnection) {
                                B2ConnectionStatus.TESTING
                            } else {
                                connectionTestResult?.status ?: B2ConnectionStatus.IDLE
                            }
                            val statusColor = when (status) {
                                B2ConnectionStatus.CONNECTED -> colors.success
                                B2ConnectionStatus.TESTING -> VaultCyan
                                B2ConnectionStatus.INVALID_CREDENTIALS,
                                B2ConnectionStatus.BUCKET_NOT_FOUND,
                                B2ConnectionStatus.NETWORK_ERROR -> colors.danger
                                B2ConnectionStatus.IDLE -> colors.mutedText
                            }
                            val statusTitle = when (status) {
                                B2ConnectionStatus.CONNECTED -> "Connected"
                                B2ConnectionStatus.TESTING -> "Testing connection…"
                                B2ConnectionStatus.INVALID_CREDENTIALS -> "Invalid credentials / permissions"
                                B2ConnectionStatus.BUCKET_NOT_FOUND -> "Bucket not found"
                                B2ConnectionStatus.NETWORK_ERROR -> "Network / endpoint error"
                                B2ConnectionStatus.IDLE -> ""
                            }

                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = statusColor.copy(alpha = 0.14f),
                                border = BorderStroke(1.dp, statusColor.copy(alpha = 0.4f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("cloud_account_status_card")
                            ) {
                                Row(
                                    modifier = Modifier.padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    if (isTestingConnection) {
                                        CircularProgressIndicator(
                                            color = VaultCyan,
                                            strokeWidth = 2.5.dp,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    } else {
                                        Icon(
                                            imageVector = if (status == B2ConnectionStatus.CONNECTED) {
                                                Icons.Rounded.CheckCircle
                                            } else {
                                                Icons.Rounded.ErrorOutline
                                            },
                                            contentDescription = null,
                                            tint = statusColor,
                                            modifier = Modifier.size(22.dp)
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = statusTitle,
                                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                            color = statusColor
                                        )
                                        if (!isTestingConnection && !connectionTestResult?.message.isNullOrBlank()) {
                                            Spacer(modifier = Modifier.height(2.dp))
                                            Text(
                                                text = connectionTestResult?.message.orEmpty(),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = { onTestConnection(draftCredentials) },
                                enabled = !isTestingConnection,
                                shape = RoundedCornerShape(14.dp),
                                border = BorderStroke(1.dp, VaultCyan.copy(alpha = 0.6f)),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(50.dp)
                                    .testTag("cloud_account_test_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.NetworkCheck,
                                    contentDescription = null,
                                    tint = VaultCyan,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = stringResource(id = R.string.cloud_account_test_btn),
                                    color = VaultCyan
                                )
                            }

                            Button(
                                onClick = { onSaveCredentials(draftCredentials) },
                                enabled = !isTestingConnection,
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = VaultIndigo),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(50.dp)
                                    .testTag("cloud_account_save_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.CloudDone,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = stringResource(id = R.string.cloud_account_save_btn),
                                    color = Color.White
                                )
                            }
                        }
                    }
                }
            }

            if (initialCredentials != null) {
                item(key = "cloud_account_clear") {
                    OutlinedButton(
                        onClick = { confirmClear = true },
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, colors.danger.copy(alpha = 0.55f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                            .testTag("cloud_account_clear_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = null,
                            tint = colors.danger,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(id = R.string.cloud_account_clear_btn),
                            color = colors.danger
                        )
                    }
                }
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Remove Backblaze B2 credentials?") },
            text = {
                Text("This clears your encrypted Backblaze B2 keys from this device. Files already stored in your Backblaze B2 bucket will not be deleted.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmClear = false
                        keyId = ""
                        appKey = ""
                        bucketName = ""
                        endpointUrl = ""
                        onClearCredentials()
                    }
                ) {
                    Text("Remove", color = colors.danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}
