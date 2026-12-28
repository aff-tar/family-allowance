package com.familyallowance.app.data.local

import android.content.Context
import android.content.SharedPreferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.uiPrefsDataStore by preferencesDataStore(name = "allowance_ui_prefs")

data class StoredSession(
    val email: String = "",
    val displayName: String = "",
    val spreadsheetId: String = "",
)

enum class AppLanguage(val tag: String) {
    SYSTEM("system"),
    ENGLISH("en"),
    HEBREW("iw");

    companion object {
        fun fromTag(raw: String?): AppLanguage =
            entries.firstOrNull { it.tag == raw } ?: SYSTEM
    }
}

class SessionStore(private val context: Context) {

    companion object {
        private const val SECURE_PREFS_NAME = "allowance_secure_session"
        private const val KEY_EMAIL = "signed_in_email"
        private const val KEY_DISPLAY_NAME = "signed_in_display_name"
        private const val KEY_SPREADSHEET_ID = "linked_spreadsheet_id"

        private val PREF_LANGUAGE = stringPreferencesKey("app_language")
        private val PREF_SHOW_ARCHIVED = booleanPreferencesKey("show_archived_children")
    }

    private val securePrefs: SharedPreferences by lazy {
        runCatching {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                context,
                SECURE_PREFS_NAME,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
            )
        }.getOrElse {
            // Use a distinct filename so transient Keystore errors never mix plaintext into the encrypted XML file
            context.getSharedPreferences("${SECURE_PREFS_NAME}_fallback", Context.MODE_PRIVATE)
        }
    }

    fun getSession(): StoredSession = StoredSession(
        email = securePrefs.getString(KEY_EMAIL, "").orEmpty(),
        displayName = securePrefs.getString(KEY_DISPLAY_NAME, "").orEmpty(),
        spreadsheetId = securePrefs.getString(KEY_SPREADSHEET_ID, "").orEmpty(),
    )

    fun saveUser(email: String, displayName: String) {
        securePrefs.edit()
            .putString(KEY_EMAIL, email.trim().lowercase())
            .putString(KEY_DISPLAY_NAME, displayName.trim())
            .apply()
    }

    fun saveSpreadsheetId(spreadsheetId: String) {
        securePrefs.edit()
            .putString(KEY_SPREADSHEET_ID, spreadsheetId.trim())
            .apply()
    }

    fun clearSpreadsheetId() {
        securePrefs.edit()
            .remove(KEY_SPREADSHEET_ID)
            .apply()
    }

    fun clearAllSession() {
        securePrefs.edit().clear().apply()
    }

    val languageFlow: Flow<AppLanguage> = context.uiPrefsDataStore.data.map { prefs ->
        AppLanguage.fromTag(prefs[PREF_LANGUAGE])
    }

    val showArchivedFlow: Flow<Boolean> = context.uiPrefsDataStore.data.map { prefs ->
        prefs[PREF_SHOW_ARCHIVED] ?: false
    }

    suspend fun setLanguage(language: AppLanguage) {
        context.uiPrefsDataStore.edit { it[PREF_LANGUAGE] = language.tag }
    }

    suspend fun setShowArchived(show: Boolean) {
        context.uiPrefsDataStore.edit { it[PREF_SHOW_ARCHIVED] = show }
    }
}
