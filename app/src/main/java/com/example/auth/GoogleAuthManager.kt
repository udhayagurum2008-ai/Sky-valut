package com.example.auth

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialCustomException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.GetCredentialInterruptedException
import androidx.credentials.exceptions.GetCredentialProviderConfigurationException
import androidx.credentials.exceptions.GetCredentialUnsupportedException
import androidx.credentials.exceptions.NoCredentialException
import com.example.R
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.Companion.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
import com.google.android.libraries.identity.googleid.GoogleIdTokenParsingException
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.auth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

private const val AUTH_TAG = "SkyVaultAuth"

private tailrec fun Context?.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

fun FirebaseAuth.authStateFlow(): Flow<FirebaseUser?> = callbackFlow {
    val listener = FirebaseAuth.AuthStateListener { firebaseAuth ->
        trySend(firebaseAuth.currentUser)
    }
    addAuthStateListener(listener)
    awaitClose { removeAuthStateListener(listener) }
}

data class GoogleSignInError(
    val title: String,
    val message: String,
    val isDeveloperConfigError: Boolean = false
)

object GoogleAuthManager {

    /**
     * Resolves the Firebase Web Client ID (OAuth client_type: 3) dynamically so builds without
     * google-services.json still compile and run cleanly in Zero-Knowledge Standalone Vault mode.
     */
    fun isFirebaseConfigured(context: Context): Boolean = runCatching {
        com.google.firebase.FirebaseApp.getApps(context).isNotEmpty()
    }.getOrDefault(false)

    private fun resolveWebClientId(context: Context): Result<String> {
        val resId = context.resources.getIdentifier("default_web_client_id", "string", context.packageName)
        if (resId == 0) {
            return Result.failure(
                IllegalStateException(
                    "Firebase OAuth is not configured in this build. Use Zero-Knowledge Vault unlock directly."
                )
            )
        }
        val id = runCatching { context.getString(resId).trim() }.getOrNull()
        if (id.isNullOrBlank()) {
            return Result.failure(
                IllegalStateException(
                    "Firebase Web Client ID (default_web_client_id) is missing. Check app/google-services.json."
                )
            )
        }
        return Result.success(id)
    }

    /**
     * Verifies Google Play Services availability before invoking Credential Manager.
     */
    private fun checkPlayServices(context: Context): GoogleSignInError? {
        val availability = GoogleApiAvailability.getInstance()
        val status = availability.isGooglePlayServicesAvailable(context)
        if (status == ConnectionResult.SUCCESS) return null
        val reason = availability.getErrorString(status)
        val detail = when (status) {
            ConnectionResult.SERVICE_MISSING ->
                "Google Play Services is not installed on this device. Install or enable Google Play Services to sign in."
            ConnectionResult.SERVICE_VERSION_UPDATE_REQUIRED ->
                "Google Play Services needs to be updated before signing in with Google."
            ConnectionResult.SERVICE_DISABLED ->
                "Google Play Services is disabled on this device. Enable it in Android Settings → Apps."
            else ->
                "Google Play Services is unavailable ($reason). Please update Google Play Services and try again."
        }
        return GoogleSignInError(
            title = "Google Play Services required",
            message = detail,
            isDeveloperConfigError = false
        )
    }

    /**
     * Silent auto sign-in on startup using GetGoogleIdOption (one credential option per request).
     */
    fun attemptAutoSignIn(
        context: Context,
        credentialManager: CredentialManager,
        scope: CoroutineScope,
        onAuthSuccess: () -> Unit,
        onUnauthenticated: () -> Unit
    ) {
        if (!isFirebaseConfigured(context)) {
            onUnauthenticated()
            return
        }
        if (Firebase.auth.currentUser != null) {
            onAuthSuccess()
            return
        }
        if (checkPlayServices(context) != null) {
            onUnauthenticated()
            return
        }
        val activity = context.findActivity() ?: run {
            onUnauthenticated()
            return
        }
        val webClientId = resolveWebClientId(context).getOrNull() ?: run {
            onUnauthenticated()
            return
        }

        val googleIdOption = GetGoogleIdOption.Builder()
            .setFilterByAuthorizedAccounts(true)
            .setServerClientId(webClientId)
            .setAutoSelectEnabled(true)
            .build()
        val request = GetCredentialRequest.Builder()
            .addCredentialOption(googleIdOption)
            .build()

        scope.launch {
            try {
                val cred = credentialManager.getCredential(activity, request).credential
                if (cred is CustomCredential && cred.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                    val token = GoogleIdTokenCredential.createFrom(cred.data).idToken
                    Firebase.auth.signInWithCredential(GoogleAuthProvider.getCredential(token, null)).await()
                    onAuthSuccess()
                } else {
                    onUnauthenticated()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.d(AUTH_TAG, "Silent auto sign-in skipped: ${e.javaClass.simpleName}: ${e.message}")
                onUnauthenticated()
            }
        }
    }

    /**
     * Interactive Google Sign-In via Jetpack Credential Manager using Firebase Web Client ID
     * (R.string.default_web_client_id, OAuth client_type: 3).
     *
     * Tries GetSignInWithGoogleOption first (standard Google button flow); if a device/emulator
     * throws NoCredentialException, falls back once to GetGoogleIdOption(filterByAuthorizedAccounts = false).
     * Gracefully classifies cancellation, missing Play Services, and DEVELOPER_ERROR (SHA-1 mismatch).
     */
    fun signInWithGoogle(
        context: Context,
        credentialManager: CredentialManager,
        scope: CoroutineScope,
        onAuthSuccess: () -> Unit,
        onAuthError: (GoogleSignInError) -> Unit,
        onAuthCancelled: () -> Unit
    ) {
        val playServicesError = checkPlayServices(context)
        if (playServicesError != null) {
            onAuthError(playServicesError)
            return
        }

        val activity = context.findActivity() ?: run {
            onAuthError(
                GoogleSignInError(
                    title = "Unable to launch sign-in",
                    message = "Google Sign-In requires an active screen context. Please reopen the app and try again."
                )
            )
            return
        }

        val webClientId = resolveWebClientId(context).getOrElse { err ->
            onAuthError(
                GoogleSignInError(
                    title = "Firebase OAuth not configured",
                    message = err.message ?: "Missing default_web_client_id in google-services.json.",
                    isDeveloperConfigError = true
                )
            )
            return
        }

        scope.launch {
            try {
                val credential = requestGoogleCredentialWithFallback(
                    activity = activity,
                    credentialManager = credentialManager,
                    webClientId = webClientId
                )
                if (credential is CustomCredential && credential.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                    val token = GoogleIdTokenCredential.createFrom(credential.data).idToken
                    Firebase.auth.signInWithCredential(GoogleAuthProvider.getCredential(token, null)).await()
                    onAuthSuccess()
                } else {
                    onAuthError(
                        GoogleSignInError(
                            title = "Unexpected credential",
                            message = "Received an unsupported credential type (${credential.type}). Please try again."
                        )
                    )
                }
            } catch (e: GetCredentialCancellationException) {
                Log.i(AUTH_TAG, "User cancelled Google Sign-In: ${e.message}")
                onAuthCancelled()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(AUTH_TAG, "Google Sign-In failed: ${e.javaClass.simpleName}: ${e.message}", e)
                val mapped = mapSignInException(e)
                if (mapped == null) {
                    onAuthCancelled()
                } else {
                    onAuthError(mapped)
                }
            }
        }
    }

    private suspend fun requestGoogleCredentialWithFallback(
        activity: Activity,
        credentialManager: CredentialManager,
        webClientId: String
    ): androidx.credentials.Credential {
        val primaryOption = GetSignInWithGoogleOption.Builder(serverClientId = webClientId).build()
        val primaryRequest = GetCredentialRequest.Builder()
            .addCredentialOption(primaryOption)
            .build()

        return try {
            credentialManager.getCredential(activity, primaryRequest).credential
        } catch (primaryErr: NoCredentialException) {
            Log.w(AUTH_TAG, "Primary GetSignInWithGoogleOption returned NoCredentialException; trying GetGoogleIdOption fallback", primaryErr)
            val fallbackOption = GetGoogleIdOption.Builder()
                .setFilterByAuthorizedAccounts(false)
                .setServerClientId(webClientId)
                .setAutoSelectEnabled(false)
                .build()
            val fallbackRequest = GetCredentialRequest.Builder()
                .addCredentialOption(fallbackOption)
                .build()
            credentialManager.getCredential(activity, fallbackRequest).credential
        }
    }

    /**
     * Maps Credential Manager & FirebaseAuth exceptions into clear user-facing errors.
     * Returns null when the error represents user dismissal/cancellation.
     */
    private fun mapSignInException(e: Exception): GoogleSignInError? {
        val rawMsg = buildString {
            append(e.message.orEmpty())
            e.cause?.message?.let { append(" | ").append(it) }
        }
        val lower = rawMsg.lowercase()

        // Explicit cancellation codes or messages from Play Services / Credential Manager
        if (e is GetCredentialCancellationException ||
            lower.contains("cancel") ||
            lower.contains("user declined") ||
            lower.contains("activity is cancelled")
        ) {
            return null
        }

        // SHA-1 fingerprint mismatch / OAuth client misconfiguration (DEVELOPER_ERROR / 10 / 28444)
        if (lower.contains("developer_error") ||
            lower.contains("status code: 10") ||
            lower.contains("code=10") ||
            lower.contains("[10]") ||
            lower.contains("28444") ||
            lower.contains("sha-1") ||
            lower.contains("cannot find a matching credential") && lower.contains("10") ||
            lower.contains("reauth failed") && lower.contains("10") ||
            (e is FirebaseAuthException && (e.errorCode == "ERROR_INVALID_CREDENTIAL" || e.errorCode == "ERROR_OPERATION_NOT_ALLOWED"))
        ) {
            return GoogleSignInError(
                title = "Google Sign-In configuration error (DEVELOPER_ERROR)",
                message = "This APK's signing SHA-1 fingerprint is not registered in Firebase Console or Google Sign-In is disabled. Register your debug/release SHA-1 under Firebase Console → Project Settings → Your Apps → com.aistudio.skyvault.kqzmpw, download updated google-services.json, and rebuild.",
                isDeveloperConfigError = true
            )
        }

        // Missing or unsupported Credential Provider / Play Services
        if (e is GetCredentialProviderConfigurationException || e is GetCredentialUnsupportedException) {
            return GoogleSignInError(
                title = "Google Play Services unavailable",
                message = "This device does not have an active Google Credential Manager provider. Please install or update Google Play Services and try again."
            )
        }

        // No Google accounts signed in on device
        if (e is NoCredentialException) {
            return GoogleSignInError(
                title = "No Google account available",
                message = "No eligible Google account was found on this device. Add a Google account in Android Settings → Accounts, or verify your APK's SHA-1 fingerprint in Firebase Console if testing a custom build.",
                isDeveloperConfigError = true
            )
        }

        if (e is GetCredentialInterruptedException) {
            return GoogleSignInError(
                title = "Sign-in interrupted",
                message = "Google Sign-In was interrupted. Please tap Continue with Google to try again."
            )
        }

        if (e is GoogleIdTokenParsingException) {
            return GoogleSignInError(
                title = "Invalid Google ID token",
                message = "Received a malformed Google ID token. Verify that default_web_client_id matches your Firebase Web Client ID (OAuth type 3).",
                isDeveloperConfigError = true
            )
        }

        if (e is GetCredentialCustomException || e is GetCredentialException) {
            val detail = e.errorMessage?.toString()?.takeIf { it.isNotBlank() } ?: e.localizedMessage
            return GoogleSignInError(
                title = "Google Sign-In failed",
                message = detail ?: "Unable to complete Google Sign-In. Check your internet connection and Google Play Services."
            )
        }

        return GoogleSignInError(
            title = "Google Sign-In failed",
            message = e.localizedMessage ?: "Unable to sign in with Google right now. Please try again."
        )
    }

    /**
     * NonCancellable sign-out clearing Credential Manager state before Firebase signOut.
     */
    fun signOut(
        credentialManager: CredentialManager,
        scope: CoroutineScope,
        onSignOutComplete: () -> Unit = {}
    ) {
        scope.launch {
            withContext(NonCancellable) {
                try {
                    credentialManager.clearCredentialState(ClearCredentialStateRequest())
                } catch (e: Exception) {
                    Log.w(AUTH_TAG, "Failed to clear credential state: ${e.message}")
                } finally {
                    Firebase.auth.signOut()
                    onSignOutComplete()
                }
            }
        }
    }
}
