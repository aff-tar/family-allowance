package com.familyallowance.app.ui

import android.app.Activity
import android.app.PendingIntent
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.familyallowance.app.data.auth.GoogleAuthManager
import com.familyallowance.app.data.auth.SheetsAuthResult
import com.familyallowance.app.data.local.AppLanguage
import com.familyallowance.app.data.local.SessionStore
import com.familyallowance.app.data.repository.FamilyRepository
import com.familyallowance.app.data.sheet.WizardInitInput
import com.familyallowance.app.domain.model.AllowanceTransaction
import com.familyallowance.app.domain.model.ChildMember
import com.familyallowance.app.domain.model.FamilySnapshot
import com.familyallowance.app.domain.model.ParentMember
import com.familyallowance.app.domain.model.SheetException
import com.familyallowance.app.domain.model.SpendCategory
import com.familyallowance.app.domain.model.UserRole
import com.familyallowance.app.domain.usecase.FormValidator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.math.BigDecimal
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

sealed interface AppUiState {
    data object NeedsSignIn : AppUiState
    data object NeedsSheetLink : AppUiState
    data class NeedsConsent(val pendingIntent: PendingIntent, val requestId: Long) : AppUiState
    data class Loading(val message: String = "") : AppUiState
    data class NeedsInitialization(
        val spreadsheetId: String,
        val email: String,
        val displayName: String,
        val isInitializing: Boolean = false,
    ) : AppUiState
    data class AccessDenied(val email: String, val spreadsheetId: String, val details: String? = null) : AppUiState
    data class Ready(val snapshot: FamilySnapshot, val signedInEmail: String) : AppUiState
}

class AllowanceViewModel(
    private val sessionStore: SessionStore,
    private val authManager: GoogleAuthManager,
    private val repository: FamilyRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow<AppUiState>(AppUiState.Loading())
    val uiState: StateFlow<AppUiState> = _uiState.asStateFlow()

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

    private val _snackbarMessage = MutableStateFlow<String?>(null)
    val snackbarMessage: StateFlow<String?> = _snackbarMessage.asStateFlow()

    private val sessionGeneration = AtomicInteger(0)
    private val consentRequestCounter = AtomicLong(0L)
    private val mutationMutex = Mutex()
    private var activeLoadJob: Job? = null
    private var pendingCreateSheetAfterConsent = false

    val language: StateFlow<AppLanguage> = sessionStore.languageFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppLanguage.SYSTEM)

    val showArchived: StateFlow<Boolean> = sessionStore.showArchivedFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    init {
        bootstrap()
    }

    fun consumeSnackbar() {
        _snackbarMessage.value = null
    }

    fun bootstrap() {
        cancelActiveSessionWork()
        val session = sessionStore.getSession()
        if (session.email.isBlank()) {
            _uiState.value = AppUiState.NeedsSignIn
            return
        }
        if (session.spreadsheetId.isBlank()) {
            _uiState.value = AppUiState.NeedsSheetLink
            return
        }
        authorizeAndLoad(session.email, session.displayName, session.spreadsheetId)
    }

    fun signIn(activity: Activity) {
        viewModelScope.launch {
            _uiState.value = AppUiState.Loading()
            try {
                val user = authManager.signInWithGoogle(activity)
                sessionStore.saveUser(user.email, user.displayName)
                val sheetId = sessionStore.getSession().spreadsheetId
                if (sheetId.isBlank()) {
                    _uiState.value = AppUiState.NeedsSheetLink
                } else {
                    authorizeAndLoad(user.email, user.displayName, sheetId)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (err: Exception) {
                _uiState.value = AppUiState.NeedsSignIn
                _snackbarMessage.value = err.message ?: "Sign-in failed"
            }
        }
    }

    fun onConsentResult(granted: Boolean) {
        val session = sessionStore.getSession()
        if (!granted) {
            pendingCreateSheetAfterConsent = false
            _uiState.value = if (session.email.isNotBlank() && session.spreadsheetId.isBlank()) {
                AppUiState.NeedsSheetLink
            } else {
                AppUiState.NeedsSignIn
            }
            _snackbarMessage.value = "Google Sheets permission is required"
            return
        }
        if (pendingCreateSheetAfterConsent) {
            pendingCreateSheetAfterConsent = false
            createNewFamilySheet()
        } else if (session.spreadsheetId.isBlank()) {
            _uiState.value = AppUiState.NeedsSheetLink
        } else {
            authorizeAndLoad(session.email, session.displayName, session.spreadsheetId)
        }
    }

    fun linkExistingSheet(rawInput: String) {
        val sheetId = FormValidator.extractSpreadsheetId(rawInput)
        if (sheetId == null) {
            _snackbarMessage.value = "Invalid Google Sheets URL or Spreadsheet ID"
            return
        }
        val session = sessionStore.getSession()
        sessionStore.saveSpreadsheetId(sheetId)
        authorizeAndLoad(session.email, session.displayName, sheetId)
    }

    fun createNewFamilySheet() {
        val session = sessionStore.getSession()
        if (session.email.isBlank()) {
            _uiState.value = AppUiState.NeedsSignIn
            return
        }
        val gen = cancelActiveSessionWork()
        activeLoadJob = viewModelScope.launch {
            _uiState.value = AppUiState.Loading()
            try {
                when (val auth = authManager.authorizeSheets(session.email)) {
                    is SheetsAuthResult.NeedsConsent -> {
                        if (gen == sessionGeneration.get()) {
                            pendingCreateSheetAfterConsent = true
                            _uiState.value = AppUiState.NeedsConsent(
                                pendingIntent = auth.pendingIntent,
                                requestId = consentRequestCounter.incrementAndGet(),
                            )
                        }
                    }
                    is SheetsAuthResult.Authorized -> {
                        pendingCreateSheetAfterConsent = false
                        val sheetId = repository.createNewSpreadsheet()
                        if (gen != sessionGeneration.get()) return@launch
                        sessionStore.saveSpreadsheetId(sheetId)
                        _uiState.value = AppUiState.NeedsInitialization(
                            spreadsheetId = sheetId,
                            email = session.email,
                            displayName = session.displayName,
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (gen == sessionGeneration.get()) {
                    pendingCreateSheetAfterConsent = false
                    _uiState.value = AppUiState.NeedsSheetLink
                    _snackbarMessage.value = e.message ?: "Failed to create Google Sheet"
                }
            }
        }
    }

    private fun cancelActiveSessionWork(): Int {
        activeLoadJob?.cancel()
        activeLoadJob = null
        _isRefreshing.value = false
        return sessionGeneration.incrementAndGet()
    }

    fun completeInitialization(input: WizardInitInput) {
        val session = sessionStore.getSession()
        val sheetId = session.spreadsheetId
        if (session.email.isBlank() || sheetId.isBlank()) return
        val gen = cancelActiveSessionWork()
        activeLoadJob = viewModelScope.launch {
            _uiState.value = AppUiState.NeedsInitialization(
                spreadsheetId = sheetId,
                email = session.email,
                displayName = session.displayName,
                isInitializing = true,
            )
            try {
                repository.initializeSpreadsheet(sheetId, session.email, input)
                if (gen != sessionGeneration.get()) return@launch
                loadSnapshotInternal(gen, session.email, session.displayName, sheetId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: SheetException.Unauthenticated) {
                if (gen != sessionGeneration.get()) return@launch
                _uiState.value = AppUiState.NeedsSignIn
                _snackbarMessage.value = e.message
            } catch (e: SheetException.Forbidden) {
                if (gen != sessionGeneration.get()) return@launch
                _uiState.value = AppUiState.AccessDenied(spreadsheetId = sheetId, email = session.email, details = e.message)
            } catch (e: Exception) {
                if (gen != sessionGeneration.get()) return@launch
                _uiState.value = AppUiState.NeedsInitialization(
                    spreadsheetId = sheetId,
                    email = session.email,
                    displayName = session.displayName,
                    isInitializing = false,
                )
                _snackbarMessage.value = e.message ?: "Initialization failed"
            }
        }
    }

    fun refresh() {
        val session = sessionStore.getSession()
        if (session.email.isBlank() || session.spreadsheetId.isBlank()) return
        val gen = sessionGeneration.get()
        viewModelScope.launch {
            mutationMutex.withLock {
                if (gen != sessionGeneration.get()) return@withLock
                _isRefreshing.value = true
                try {
                    loadSnapshotInternal(gen, session.email, session.displayName, session.spreadsheetId, keepCurrentOnError = true)
                } finally {
                    if (gen == sessionGeneration.get()) _isRefreshing.value = false
                }
            }
        }
    }

    private fun authorizeAndLoad(email: String, displayName: String, spreadsheetId: String) {
        val gen = cancelActiveSessionWork()
        activeLoadJob = viewModelScope.launch {
            _uiState.value = AppUiState.Loading()
            try {
                when (val auth = authManager.authorizeSheets(email)) {
                    is SheetsAuthResult.NeedsConsent -> {
                        if (gen == sessionGeneration.get()) {
                            _uiState.value = AppUiState.NeedsConsent(
                                pendingIntent = auth.pendingIntent,
                                requestId = consentRequestCounter.incrementAndGet(),
                            )
                        }
                    }
                    is SheetsAuthResult.Authorized -> loadSnapshotInternal(gen, email, displayName, spreadsheetId)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: SheetException.Forbidden) {
                if (gen == sessionGeneration.get()) {
                    _uiState.value = AppUiState.AccessDenied(
                        email = email,
                        spreadsheetId = spreadsheetId,
                        details = e.message,
                    )
                }
            } catch (e: Exception) {
                if (gen == sessionGeneration.get()) {
                    _snackbarMessage.value = e.message ?: "Authorization failed"
                    _uiState.value = AppUiState.AccessDenied(
                        email = email,
                        spreadsheetId = spreadsheetId,
                        details = e.message,
                    )
                }
            }
        }
    }

    private suspend fun loadSnapshotInternal(
        gen: Int,
        email: String,
        displayName: String,
        spreadsheetId: String,
        keepCurrentOnError: Boolean = false,
    ) {
        try {
            val snapshot = repository.loadFamilySnapshot(spreadsheetId, email)
            if (gen != sessionGeneration.get()) return
            if (snapshot.role is UserRole.Unauthorized) {
                _uiState.value = AppUiState.AccessDenied(email = email, spreadsheetId = spreadsheetId)
            } else {
                _uiState.value = AppUiState.Ready(snapshot = snapshot, signedInEmail = email)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: SheetException.UninitializedSheet) {
            if (gen != sessionGeneration.get()) return
            _uiState.value = AppUiState.NeedsInitialization(spreadsheetId, email, displayName)
        } catch (e: SheetException.Forbidden) {
            if (gen != sessionGeneration.get()) return
            _uiState.value = AppUiState.AccessDenied(email = email, spreadsheetId = spreadsheetId, details = e.message)
        } catch (e: SheetException.Unauthenticated) {
            if (gen != sessionGeneration.get()) return
            _uiState.value = AppUiState.NeedsSignIn
            _snackbarMessage.value = e.message
        } catch (e: Exception) {
            if (gen != sessionGeneration.get()) return
            _snackbarMessage.value = e.message ?: "Failed to load family data"
            if (!keepCurrentOnError) {
                _uiState.value = AppUiState.AccessDenied(email = email, spreadsheetId = spreadsheetId, details = e.message)
            }
        }
    }

    fun changeLinkedSheet() {
        pendingCreateSheetAfterConsent = false
        cancelActiveSessionWork()
        sessionStore.clearSpreadsheetId()
        _uiState.value = AppUiState.NeedsSheetLink
    }

    fun signOut() {
        pendingCreateSheetAfterConsent = false
        cancelActiveSessionWork()
        viewModelScope.launch {
            authManager.signOut()
            sessionStore.clearAllSession()
            _uiState.value = AppUiState.NeedsSignIn
        }
    }

    fun setLanguage(lang: AppLanguage) {
        viewModelScope.launch {
            sessionStore.setLanguage(lang)
            val locales = when (lang) {
                AppLanguage.SYSTEM -> LocaleListCompat.getEmptyLocaleList()
                AppLanguage.ENGLISH -> LocaleListCompat.forLanguageTags("en")
                AppLanguage.HEBREW -> LocaleListCompat.forLanguageTags("iw")
            }
            AppCompatDelegate.setApplicationLocales(locales)
        }
    }

    fun setShowArchived(show: Boolean) {
        viewModelScope.launch {
            sessionStore.setShowArchived(show)
        }
    }

    fun reportMessage(message: String) {
        _snackbarMessage.value = message
    }

    private fun runMutation(action: suspend (FamilySnapshot, String) -> Unit) {
        if (_uiState.value !is AppUiState.Ready) return
        val gen = sessionGeneration.get()
        val displayName = sessionStore.getSession().displayName
        viewModelScope.launch {
            mutationMutex.withLock {
                val ready = _uiState.value as? AppUiState.Ready ?: return@withLock
                if (gen != sessionGeneration.get()) return@withLock
                _isRefreshing.value = true
                try {
                    action(ready.snapshot, ready.signedInEmail)
                    if (gen != sessionGeneration.get()) return@withLock
                    loadSnapshotInternal(gen, ready.signedInEmail, displayName, ready.snapshot.spreadsheetId, keepCurrentOnError = true)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: SheetException.Unauthenticated) {
                    if (gen != sessionGeneration.get()) return@withLock
                    _uiState.value = AppUiState.NeedsSignIn
                    _snackbarMessage.value = e.message
                } catch (e: SheetException.ConcurrencyConflict) {
                    if (gen != sessionGeneration.get()) return@withLock
                    _snackbarMessage.value = e.message ?: "Updated concurrently; refreshed."
                    loadSnapshotInternal(gen, ready.signedInEmail, displayName, ready.snapshot.spreadsheetId, keepCurrentOnError = true)
                } catch (e: Exception) {
                    if (gen != sessionGeneration.get()) return@withLock
                    _snackbarMessage.value = e.message ?: "Operation failed"
                } finally {
                    if (gen == sessionGeneration.get()) _isRefreshing.value = false
                }
            }
        }
    }

    fun addDeposit(childId: String, amount: BigDecimal, description: String) =
        runMutation { snap, email -> repository.addDeposit(snap, email, childId, amount, description) }

    fun addSpend(childId: String, amount: BigDecimal, categoryCode: String, description: String) =
        runMutation { snap, email -> repository.addSpend(snap, email, childId, amount, categoryCode, description) }

    fun updateTransaction(
        original: AllowanceTransaction,
        newAmount: BigDecimal,
        newCategoryCode: String,
        newDescription: String,
        newTimestampIso: String,
    ) = runMutation { snap, email ->
        repository.updateTransaction(snap, email, original, newAmount, newCategoryCode, newDescription, newTimestampIso)
    }

    fun softDeleteTransaction(original: AllowanceTransaction) =
        runMutation { snap, email -> repository.softDeleteTransaction(snap, email, original) }

    fun addParent(name: String, emailAddr: String) =
        runMutation { snap, _ -> repository.addParent(snap, name, emailAddr) }

    fun deactivateParent(target: ParentMember) =
        runMutation { snap, _ -> repository.deactivateParent(snap, target) }

    fun addChild(
        name: String,
        emailAddr: String,
        weeklyAmount: BigDecimal,
        weeklyDay: Int,
        weeklyEnabled: Boolean,
        avatarBase64: String? = null,
    ) = runMutation { snap, actor ->
        repository.addChild(snap, actor, name, emailAddr, weeklyAmount, weeklyDay, weeklyEnabled, avatarBase64)
    }

    fun updateChild(
        original: ChildMember,
        name: String,
        emailAddr: String,
        weeklyAmount: BigDecimal,
        weeklyDay: Int,
        weeklyEnabled: Boolean,
    ) = runMutation { snap, _ ->
        repository.updateChild(snap, original, name, emailAddr, weeklyAmount, weeklyDay, weeklyEnabled)
    }

    fun setChildArchived(original: ChildMember, archived: Boolean) =
        runMutation { snap, _ -> repository.setChildArchived(snap, original, archived) }

    fun updateChildAvatar(child: ChildMember, avatarBase64: String) =
        runMutation { snap, actor -> repository.updateChildAvatar(snap, actor, child, avatarBase64) }

    fun addCategory(labelEn: String, labelHe: String) =
        runMutation { snap, _ -> repository.addCategory(snap, labelEn, labelHe) }

    fun updateCategory(
        original: SpendCategory,
        labelEn: String,
        labelHe: String,
        isActive: Boolean,
        sortOrder: Int,
    ) = runMutation { snap, _ ->
        repository.updateCategory(snap, original, labelEn, labelHe, isActive, sortOrder)
    }

    fun swapCategoryOrder(first: SpendCategory, second: SpendCategory) =
        runMutation { snap, _ -> repository.swapCategoryOrder(snap, first, second) }

    fun updateCurrency(code: String, symbol: String) =
        runMutation { snap, actor -> repository.updateCurrency(snap, actor, code, symbol) }

    class Factory(
        private val sessionStore: SessionStore,
        private val authManager: GoogleAuthManager,
        private val repository: FamilyRepository,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            AllowanceViewModel(sessionStore, authManager, repository) as T
    }
}
