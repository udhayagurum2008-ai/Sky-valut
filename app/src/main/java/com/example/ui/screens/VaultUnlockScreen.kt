package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.crypto.VaultCryptoEngine
import com.example.ui.components.GlassCard
import com.example.ui.components.SkyVaultBrandEmblem
import com.example.ui.components.VaultAtmosphereBackground
import com.example.ui.theme.SkyVaultTheme
import com.example.ui.theme.VaultCyan
import com.example.ui.theme.VaultGold
import com.example.ui.theme.VaultIndigo
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Mandatory Zero-Knowledge Setup & Unlock gate.
 * - First launch: creates Master Password (PBKDF2 210k) + displays one-time 24-char Recovery Key.
 * - Subsequent launches: unlocks via Master Password, hardware BiometricPrompt, or Recovery Key reset.
 */
@Composable
fun VaultUnlockScreen(
    isVaultConfigured: Boolean,
    isBiometricEnabled: Boolean,
    keyFingerprint: String?,
    lockoutSecondsProvider: () -> Long,
    onSetupVault: suspend (password: String) -> Result<String>,
    onConfirmSetupDone: () -> Unit,
    onUnlockPassword: suspend (password: String) -> Result<Unit>,
    onUnlockRecoveryAndReset: suspend (recoveryKey: String, newPassword: String) -> Result<Unit>,
    onTriggerBiometric: () -> Unit,
    pendingRecoveryKey: String? = null
) {
    val colors = SkyVaultTheme.colors
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()

    var password by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var recoveryKeyInput by remember { mutableStateOf("") }
    var inRecoveryMode by remember { mutableStateOf(false) }
    var generatedRecoveryKey by remember(pendingRecoveryKey) { mutableStateOf(pendingRecoveryKey) }
    var savedKeyChecked by remember { mutableStateOf(false) }
    var copiedNotice by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var isWorking by remember { mutableStateOf(false) }
    var lockoutRemaining by remember { mutableLongStateOf(lockoutSecondsProvider()) }

    LaunchedEffect(Unit) {
        if (isVaultConfigured && isBiometricEnabled && lockoutSecondsProvider() == 0L) {
            onTriggerBiometric()
        }
    }

    LaunchedEffect(lockoutRemaining) {
        if (lockoutRemaining > 0L) {
            delay(1000L)
            lockoutRemaining = lockoutSecondsProvider()
        }
    }

    fun copyRecoveryKeySecurely(text: String) {
        val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager ?: return
        val clip = android.content.ClipData.newPlainText("SkyVault Recovery Key", text)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            clip.description.extras = android.os.PersistableBundle().apply {
                putBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE, true)
            }
        }
        cm.setPrimaryClip(clip)
        copiedNotice = true
    }

    val pwStrength = remember(password) { computeStrengthScore(password) }

    VaultAtmosphereBackground {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 22.dp, vertical = 24.dp)
                .testTag("vault_unlock_screen"),
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 440.dp)
                    .fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                SkyVaultBrandEmblem(
                    modifier = Modifier.size(86.dp),
                    cornerRadius = 24.dp
                )
                Spacer(modifier = Modifier.height(18.dp))
                Text(
                    text = when {
                        generatedRecoveryKey != null -> "Save Your Recovery Key"
                        !isVaultConfigured -> "Create Zero-Knowledge Vault"
                        inRecoveryMode -> "Recover Vault Access"
                        else -> "Unlock SkyVault"
                    },
                    style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onBackground,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = when {
                        generatedRecoveryKey != null -> "Write this down offline. If you forget your password, this is the ONLY way to decrypt your files."
                        !isVaultConfigured -> "Your files, thumbnails & names are encrypted on your phone with AES-256-GCM before upload. Zero providers can read them."
                        inRecoveryMode -> "Enter your 24-character Recovery Key to set a new Master Password without losing any files."
                        else -> "Keys stay strictly in memory while unlocked and are wiped on lock."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.mutedText,
                    textAlign = TextAlign.Center
                )

                if (!keyFingerprint.isNullOrBlank() && isVaultConfigured && generatedRecoveryKey == null) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Surface(
                        shape = CircleShape,
                        color = Color(0x22E5C17B),
                        border = BorderStroke(1.dp, VaultGold.copy(alpha = 0.45f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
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
                                text = "Key ID: $keyFingerprint",
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                color = VaultGold
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(22.dp))

                GlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    cornerRadius = 22.dp,
                    accentBorder = Color(0x33FFFFFF)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        if (generatedRecoveryKey != null) {
                            // Step 2 of setup: Display Recovery Key once
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = Color(0xFF060A16),
                                border = BorderStroke(1.dp, VaultGold.copy(alpha = 0.6f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(16.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Text(
                                        text = generatedRecoveryKey.orEmpty(),
                                        style = MaterialTheme.typography.titleMedium.copy(
                                            fontFamily = FontFamily.Monospace,
                                            fontWeight = FontWeight.Bold,
                                            letterSpacing = 1.sp
                                        ),
                                        color = VaultGold,
                                        textAlign = TextAlign.Center
                                    )
                                    OutlinedButton(
                                        onClick = { copyRecoveryKeySecurely(generatedRecoveryKey.orEmpty()) },
                                        shape = RoundedCornerShape(10.dp),
                                        border = BorderStroke(1.dp, VaultGold.copy(alpha = 0.5f))
                                    ) {
                                        Icon(
                                            imageVector = if (copiedNotice) Icons.Rounded.CheckCircle else Icons.Rounded.ContentCopy,
                                            contentDescription = null,
                                            tint = VaultGold,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = if (copiedNotice) "Copied — save offline!" else "Copy Recovery Key",
                                            color = VaultGold
                                        )
                                    }
                                }
                            }

                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = colors.warning.copy(alpha = 0.14f),
                                border = BorderStroke(1.dp, colors.warning.copy(alpha = 0.4f))
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.Top
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.WarningAmber,
                                        contentDescription = null,
                                        tint = colors.warning,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "Because SkyVault is zero-knowledge, nobody — not Oracle, Backblaze, Cloudflare, or SkyVault — can recover your files if you lose both keys.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { savedKeyChecked = !savedKeyChecked },
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = savedKeyChecked,
                                    onCheckedChange = { savedKeyChecked = it },
                                    colors = CheckboxDefaults.colors(checkedColor = VaultCyan)
                                )
                                Text(
                                    text = "I have saved my Recovery Key somewhere safe.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }

                            Button(
                                onClick = onConfirmSetupDone,
                                enabled = savedKeyChecked,
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = VaultIndigo),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(52.dp)
                                    .testTag("vault_setup_confirm_btn")
                            ) {
                                Icon(Icons.Rounded.LockOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Enter My Encrypted Vault", color = Color.White)
                            }
                        } else if (!isVaultConfigured) {
                            // Step 1 of setup: Create Master Password
                            OutlinedTextField(
                                value = password,
                                onValueChange = {
                                    password = it
                                    errorText = null
                                },
                                label = { Text("Vault Master Password") },
                                placeholder = { Text("At least 8 chars + number/symbol") },
                                leadingIcon = { Icon(Icons.Rounded.Lock, contentDescription = null, tint = VaultCyan) },
                                trailingIcon = {
                                    IconButton(onClick = { showPassword = !showPassword }) {
                                        Icon(
                                            if (showPassword) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                            contentDescription = "Toggle password"
                                        )
                                    }
                                },
                                enabled = !isWorking,
                                visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("vault_setup_password_input")
                            )

                            if (password.isNotEmpty()) {
                                val (strengthLabel, strengthColor) = when {
                                    pwStrength < 0.45f -> "Weak" to colors.danger
                                    pwStrength < 0.78f -> "Strong" to colors.warning
                                    else -> "Ultra Strong" to colors.success
                                }
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    LinearProgressIndicator(
                                        progress = { pwStrength },
                                        color = strengthColor,
                                        trackColor = colors.subtleDivider,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(5.dp)
                                            .clip(CircleShape)
                                    )
                                    Text(
                                        text = "Encryption strength: $strengthLabel",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = strengthColor
                                    )
                                }
                            }

                            OutlinedTextField(
                                value = confirmPassword,
                                onValueChange = {
                                    confirmPassword = it
                                    errorText = null
                                },
                                label = { Text("Confirm Master Password") },
                                leadingIcon = { Icon(Icons.Rounded.Key, contentDescription = null, tint = VaultIndigo) },
                                enabled = !isWorking,
                                visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("vault_setup_confirm_password_input")
                            )

                            errorText?.let { msg ->
                                Text(msg, style = MaterialTheme.typography.bodySmall, color = colors.danger)
                            }

                            Button(
                                onClick = {
                                    val err = VaultCryptoEngine.validatePasswordStrength(password)
                                    when {
                                        err != null -> errorText = err
                                        password != confirmPassword -> errorText = "Passwords do not match."
                                        else -> {
                                            isWorking = true
                                            errorText = null
                                            val pwCopy = password
                                            scope.launch {
                                                val res = onSetupVault(pwCopy)
                                                isWorking = false
                                                res.onSuccess { recKey ->
                                                    generatedRecoveryKey = recKey
                                                    password = ""
                                                    confirmPassword = ""
                                                }.onFailure { e ->
                                                    errorText = e.message ?: "Setup failed."
                                                }
                                            }
                                        }
                                    }
                                },
                                enabled = !isWorking,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(52.dp)
                                    .background(Brush.linearGradient(listOf(VaultIndigo, VaultCyan)), RoundedCornerShape(14.dp))
                                    .testTag("vault_create_btn"),
                                colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent)
                            ) {
                                if (isWorking) {
                                    androidx.compose.material3.CircularProgressIndicator(
                                        color = Color.White,
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("Deriving 256-bit Keys…", color = Color.White, fontWeight = FontWeight.SemiBold)
                                } else {
                                    Icon(Icons.Rounded.Shield, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("Generate Vault Keys", color = Color.White, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        } else if (inRecoveryMode) {
                            OutlinedTextField(
                                value = recoveryKeyInput,
                                onValueChange = {
                                    recoveryKeyInput = it.uppercase()
                                    errorText = null
                                },
                                label = { Text("24-Character Recovery Key") },
                                placeholder = { Text("XXXX-XXXX-XXXX-XXXX-XXXX-XXXX") },
                                leadingIcon = { Icon(Icons.Rounded.Key, contentDescription = null, tint = VaultGold) },
                                enabled = !isWorking,
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = password,
                                onValueChange = {
                                    password = it
                                    errorText = null
                                },
                                label = { Text("New Master Password") },
                                leadingIcon = { Icon(Icons.Rounded.Lock, contentDescription = null, tint = VaultCyan) },
                                trailingIcon = {
                                    IconButton(onClick = { showPassword = !showPassword }) {
                                        Icon(
                                            if (showPassword) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                            contentDescription = "Toggle password"
                                        )
                                    }
                                },
                                enabled = !isWorking,
                                visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = confirmPassword,
                                onValueChange = {
                                    confirmPassword = it
                                    errorText = null
                                },
                                label = { Text("Confirm New Password") },
                                leadingIcon = { Icon(Icons.Rounded.Key, contentDescription = null, tint = VaultIndigo) },
                                enabled = !isWorking,
                                visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth()
                            )
                            errorText?.let { msg ->
                                Text(msg, style = MaterialTheme.typography.bodySmall, color = colors.danger)
                            }
                            if (lockoutRemaining > 0L) {
                                Text(
                                    "Locked out due to repeated attempts. Wait ${lockoutRemaining}s.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.warning
                                )
                            }
                            Button(
                                onClick = {
                                    val pwErr = VaultCryptoEngine.validatePasswordStrength(password)
                                    if (pwErr != null) {
                                        errorText = pwErr
                                        return@Button
                                    }
                                    if (password != confirmPassword) {
                                        errorText = "New passwords do not match."
                                        return@Button
                                    }
                                    isWorking = true
                                    errorText = null
                                    val recCopy = recoveryKeyInput
                                    val pwCopy = password
                                    scope.launch {
                                        val res = onUnlockRecoveryAndReset(recCopy, pwCopy)
                                        isWorking = false
                                        res.onSuccess {
                                            password = ""
                                            confirmPassword = ""
                                            recoveryKeyInput = ""
                                        }.onFailure { e ->
                                            errorText = e.message ?: "Recovery failed."
                                            lockoutRemaining = lockoutSecondsProvider()
                                        }
                                    }
                                },
                                enabled = lockoutRemaining == 0L && !isWorking,
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = VaultIndigo),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(50.dp)
                            ) {
                                if (isWorking) {
                                    androidx.compose.material3.CircularProgressIndicator(
                                        color = Color.White,
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("Verifying Key…", color = Color.White)
                                } else {
                                    Text("Reset Password & Unlock", color = Color.White)
                                }
                            }
                            TextButton(
                                onClick = {
                                    inRecoveryMode = false
                                    confirmPassword = ""
                                    errorText = null
                                },
                                enabled = !isWorking,
                                modifier = Modifier.align(Alignment.CenterHorizontally)
                            ) {
                                Text("Back to Master Password")
                            }
                        } else {
                            // Standard Unlock
                            OutlinedTextField(
                                value = password,
                                onValueChange = {
                                    password = it
                                    errorText = null
                                },
                                label = { Text("Master Password") },
                                leadingIcon = { Icon(Icons.Rounded.Lock, contentDescription = null, tint = VaultCyan) },
                                trailingIcon = {
                                    IconButton(onClick = { showPassword = !showPassword }) {
                                        Icon(
                                            if (showPassword) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                            contentDescription = "Toggle password"
                                        )
                                    }
                                },
                                enabled = !isWorking,
                                visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("vault_unlock_password_input")
                            )

                            if (lockoutRemaining > 0L) {
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = colors.warning.copy(alpha = 0.14f),
                                    border = BorderStroke(1.dp, colors.warning.copy(alpha = 0.45f))
                                ) {
                                    Text(
                                        text = "Too many failed attempts. Try again in ${lockoutRemaining}s.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.warning,
                                        modifier = Modifier.padding(10.dp)
                                    )
                                }
                            }

                            errorText?.let { msg ->
                                Text(msg, style = MaterialTheme.typography.bodySmall, color = colors.danger)
                            }

                            Button(
                                onClick = {
                                    isWorking = true
                                    errorText = null
                                    val pwCopy = password
                                    scope.launch {
                                        val res = onUnlockPassword(pwCopy)
                                        isWorking = false
                                        res.onSuccess { password = "" }
                                            .onFailure { e ->
                                                errorText = e.message ?: "Incorrect password."
                                                lockoutRemaining = lockoutSecondsProvider()
                                            }
                                    }
                                },
                                enabled = lockoutRemaining == 0L && password.isNotEmpty() && !isWorking,
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = VaultIndigo),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(52.dp)
                                    .testTag("vault_unlock_btn")
                            ) {
                                if (isWorking) {
                                    androidx.compose.material3.CircularProgressIndicator(
                                        color = Color.White,
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("Decrypting Keys…", color = Color.White)
                                } else {
                                    Icon(Icons.Rounded.LockOpen, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("Unlock Vault", color = Color.White)
                                }
                            }

                            if (isBiometricEnabled) {
                                OutlinedButton(
                                    onClick = onTriggerBiometric,
                                    enabled = lockoutRemaining == 0L && !isWorking,
                                    shape = RoundedCornerShape(14.dp),
                                    border = BorderStroke(1.dp, VaultCyan.copy(alpha = 0.5f)),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                ) {
                                    Icon(Icons.Rounded.Fingerprint, contentDescription = null, tint = VaultCyan, modifier = Modifier.size(20.dp))
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("Unlock with Fingerprint / Face", color = VaultCyan)
                                }
                            }

                            TextButton(
                                onClick = {
                                    inRecoveryMode = true
                                    confirmPassword = ""
                                    errorText = null
                                },
                                enabled = !isWorking,
                                modifier = Modifier.align(Alignment.CenterHorizontally)
                            ) {
                                Text("Forgot password? Use Recovery Key", color = VaultGold)
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun computeStrengthScore(pw: String): Float {
    var score = 0f
    if (pw.length >= 8) score += 0.28f
    if (pw.length >= 12) score += 0.18f
    if (pw.any { it.isUpperCase() } && pw.any { it.isLowerCase() }) score += 0.18f
    if (pw.any { it.isDigit() }) score += 0.18f
    if (pw.any { !it.isLetterOrDigit() }) score += 0.18f
    return score.coerceIn(0f, 1f)
}
