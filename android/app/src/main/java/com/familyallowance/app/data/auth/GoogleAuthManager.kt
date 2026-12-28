package com.familyallowance.app.data.auth

import android.accounts.Account
import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import com.familyallowance.app.BuildConfig
import com.familyallowance.app.domain.model.SheetException
import com.google.android.gms.auth.GoogleAuthUtil
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

data class SignedInUser(
    val email: String,
    val displayName: String,
)

sealed interface SheetsAuthResult {
    data class Authorized(val accessToken: String) : SheetsAuthResult
    data class NeedsConsent(val pendingIntent: PendingIntent) : SheetsAuthResult
}

interface AccessTokenProvider {
    suspend fun getAccessToken(accountEmail: String): String
    suspend fun invalidateToken(token: String)
}

class GoogleAuthManager(
    private val context: Context,
) : AccessTokenProvider {

    companion object {
        private const val TAG = "GoogleAuthManager"
        const val SHEETS_SCOPE = "https://www.googleapis.com/auth/spreadsheets"
    }

    private val credentialManager by lazy { CredentialManager.create(context) }

    suspend fun signInWithGoogle(activity: Activity): SignedInUser {
        val webClientId = BuildConfig.GOOGLE_WEB_CLIENT_ID.trim()
        if (webClientId.isEmpty()) {
            throw SheetException.Validation(
                "GOOGLE_WEB_CLIENT_ID is not configured. See docs/SETUP.md."
            )
        }

        val googleOption = GetSignInWithGoogleOption.Builder(webClientId)
            .build()

        val request = GetCredentialRequest.Builder()
            .addCredentialOption(googleOption)
            .build()

        val result = try {
            credentialManager.getCredential(activity, request)
        } catch (e: GetCredentialCancellationException) {
            throw SheetException.Unauthenticated("Sign-in cancelled", e)
        } catch (e: GetCredentialException) {
            throw SheetException.Unauthenticated(e.message ?: "Google Sign-In failed", e)
        }

        val credential = result.credential
        if (credential is CustomCredential &&
            credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
        ) {
            val idTokenCred = GoogleIdTokenCredential.createFrom(credential.data)
            val email = idTokenCred.id.trim().lowercase()
            if (email.isEmpty()) {
                throw SheetException.Unauthenticated("Google account did not return an email address")
            }
            val displayName = idTokenCred.displayName?.takeIf { it.isNotBlank() } ?: email.substringBefore("@")
            return SignedInUser(email = email, displayName = displayName)
        }

        throw SheetException.Unauthenticated("Unexpected credential type returned")
    }

    suspend fun authorizeSheets(accountEmail: String): SheetsAuthResult {
        val request = AuthorizationRequest.builder()
            .setRequestedScopes(listOf(Scope(SHEETS_SCOPE)))
            .setAccount(Account(accountEmail, "com.google"))
            .build()

        val authResult = Identity.getAuthorizationClient(context)
            .authorize(request)
            .await()

        if (authResult.hasResolution()) {
            val pendingIntent = authResult.pendingIntent
                ?: throw SheetException.Unauthenticated("Authorization consent required but PendingIntent missing")
            return SheetsAuthResult.NeedsConsent(pendingIntent)
        }

        if (SHEETS_SCOPE !in authResult.grantedScopes) {
            authResult.accessToken?.let { invalidateToken(it) }
            throw SheetException.Forbidden(
                "Google Sheets permission was not granted. Check the Google Sheets permission box during sign-in (or revoke Family Allowance at myaccount.google.com/permissions and retry)."
            )
        }

        val token = authResult.accessToken
            ?: throw SheetException.Unauthenticated("No Sheets access token returned")
        return SheetsAuthResult.Authorized(token)
    }

    override suspend fun getAccessToken(accountEmail: String): String {
        return when (val res = authorizeSheets(accountEmail)) {
            is SheetsAuthResult.Authorized -> res.accessToken
            is SheetsAuthResult.NeedsConsent ->
                throw SheetException.Unauthenticated("Sheets consent required")
        }
    }

    override suspend fun invalidateToken(token: String) {
        if (token.isBlank()) return
        withContext(Dispatchers.IO) {
            runCatching {
                GoogleAuthUtil.clearToken(context, token)
            }.onFailure {
                Log.w(TAG, "Failed to clear cached token", it)
            }
        }
    }

    suspend fun signOut() {
        runCatching {
            credentialManager.clearCredentialState(ClearCredentialStateRequest())
        }.onFailure {
            Log.w(TAG, "Failed to clear credential state", it)
        }
    }
}
