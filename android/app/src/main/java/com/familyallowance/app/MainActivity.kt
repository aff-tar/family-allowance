package com.familyallowance.app

import android.app.Activity
import android.net.Uri
import android.os.Bundle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.familyallowance.app.data.local.AppLanguage
import com.familyallowance.app.domain.model.AllowanceTransaction
import com.familyallowance.app.domain.model.ChildMember
import com.familyallowance.app.domain.model.UserRole
import com.familyallowance.app.ui.AllowanceViewModel
import com.familyallowance.app.ui.AppUiState
import com.familyallowance.app.ui.auth.AccessDeniedScreen
import com.familyallowance.app.ui.auth.LinkOrCreateSheetScreen
import com.familyallowance.app.ui.auth.SignInScreen
import com.familyallowance.app.ui.child.ChildDetailScreen
import com.familyallowance.app.ui.dashboard.ParentDashboardScreen
import com.familyallowance.app.ui.settings.FamilySettingsScreen
import com.familyallowance.app.ui.theme.FamilyAllowanceTheme
import com.familyallowance.app.ui.transactions.AddDepositDialog
import com.familyallowance.app.ui.transactions.AddSpendDialog
import com.familyallowance.app.ui.transactions.EditTransactionDialog
import com.familyallowance.app.ui.wizard.FirstParentInitWizardScreen
import java.math.BigDecimal

class MainActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as AllowanceApplication).container

        setContent {
            FamilyAllowanceTheme {
                val vm: AllowanceViewModel = viewModel(
                    factory = AllowanceViewModel.Factory(
                        sessionStore = container.sessionStore,
                        authManager = container.authManager,
                        repository = container.repository,
                    )
                )
                AllowanceAppRoot(vm, container)
            }
        }
    }
}

@Composable
private fun AllowanceAppRoot(
    vm: AllowanceViewModel,
    container: AppContainer,
) {
    val uiState by vm.uiState.collectAsStateWithLifecycle()
    val isRefreshing by vm.isRefreshing.collectAsStateWithLifecycle()
    val snackbarMessage by vm.snackbarMessage.collectAsStateWithLifecycle()
    val language by vm.language.collectAsStateWithLifecycle()
    val showArchived by vm.showArchived.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(snackbarMessage) {
        val msg = snackbarMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            vm.consumeSnackbar()
        }
    }

    val consentLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { res ->
        vm.onConsentResult(res.resultCode == Activity.RESULT_OK)
    }

    var launchedConsentRequestId by rememberSaveable { mutableLongStateOf(-1L) }
    LaunchedEffect(uiState) {
        val state = uiState
        if (state is AppUiState.NeedsConsent) {
            if (launchedConsentRequestId != state.requestId) {
                launchedConsentRequestId = state.requestId
                runCatching {
                    consentLauncher.launch(IntentSenderRequest.Builder(state.pendingIntent.intentSender).build())
                }.onFailure {
                    launchedConsentRequestId = -1L
                    vm.onConsentResult(false)
                }
            }
        } else {
            launchedConsentRequestId = -1L
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
    ) { outerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(outerPadding)
                .consumeWindowInsets(outerPadding),
        ) {
            when (val state = uiState) {
                is AppUiState.Loading, is AppUiState.NeedsConsent -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }

                is AppUiState.NeedsSignIn -> {
                    SignInScreen(onSignInClick = { activity -> vm.signIn(activity) })
                }

                is AppUiState.NeedsSheetLink -> {
                    LinkOrCreateSheetScreen(
                        signedInEmail = container.sessionStore.getSession().email,
                        onCreateNewSheet = { vm.createNewFamilySheet() },
                        onLinkSheet = { vm.linkExistingSheet(it) },
                        onSignOut = { vm.signOut() },
                        onMessage = { vm.reportMessage(it) },
                    )
                }

                is AppUiState.NeedsInitialization -> {
                    FirstParentInitWizardScreen(
                        spreadsheetId = state.spreadsheetId,
                        signedInEmail = state.email,
                        signedInName = state.displayName,
                        isInitializing = state.isInitializing,
                        onInitialize = { vm.completeInitialization(it) },
                        onChangeSheet = { vm.changeLinkedSheet() },
                        onSignOut = { vm.signOut() },
                        onMessage = { vm.reportMessage(it) },
                    )
                }

                is AppUiState.AccessDenied -> {
                    AccessDeniedScreen(
                        email = state.email,
                        details = state.details,
                        onRetry = { vm.bootstrap() },
                        onChangeSheet = { vm.changeLinkedSheet() },
                        onSignOut = { vm.signOut() },
                    )
                }

                is AppUiState.Ready -> {
                    val snapshot = state.snapshot
                    when (val role = snapshot.role) {
                        is UserRole.Child -> {
                            // Strictly isolated Child UI: no parent routes, no sibling switcher, no write actions
                            val child = snapshot.children.firstOrNull { it.childId == role.childId }
                            if (child != null) {
                                val activeLang = LocalConfiguration.current.locales[0]?.language.orEmpty()
                                ChildDetailScreen(
                                    snapshot = snapshot,
                                    child = child,
                                    isParent = false,
                                    isRefreshing = isRefreshing,
                                    onRefresh = { vm.refresh() },
                                    onToggleLanguage = {
                                        val isCurrentlyHebrew = activeLang == "iw" || activeLang == "he"
                                        val next = if (isCurrentlyHebrew) AppLanguage.ENGLISH else AppLanguage.HEBREW
                                        vm.setLanguage(next)
                                    },
                                    onSignOut = { vm.signOut() },
                                )
                            } else {
                                AccessDeniedScreen(
                                    email = state.signedInEmail,
                                    details = null,
                                    onRetry = { vm.refresh() },
                                    onChangeSheet = { vm.changeLinkedSheet() },
                                    onSignOut = { vm.signOut() },
                                )
                            }
                        }

                        is UserRole.Parent -> {
                            ParentNavGraph(
                                vm = vm,
                                state = state,
                                showArchived = showArchived,
                                isRefreshing = isRefreshing,
                                language = language,
                            )
                        }

                        is UserRole.Unauthorized -> {
                            AccessDeniedScreen(
                                email = state.signedInEmail,
                                details = null,
                                onRetry = { vm.refresh() },
                                onChangeSheet = { vm.changeLinkedSheet() },
                                onSignOut = { vm.signOut() },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ParentNavGraph(
    vm: AllowanceViewModel,
    state: AppUiState.Ready,
    showArchived: Boolean,
    isRefreshing: Boolean,
    language: AppLanguage,
) {
    val navController = rememberNavController()
    val snapshot = state.snapshot

    var depositTarget by remember { mutableStateOf<ChildMember?>(null) }
    var spendTarget by remember { mutableStateOf<ChildMember?>(null) }
    var editTxTarget by remember { mutableStateOf<AllowanceTransaction?>(null) }

    NavHost(navController = navController, startDestination = "dashboard") {
        composable("dashboard") {
            ParentDashboardScreen(
                snapshot = snapshot,
                showArchived = showArchived,
                isRefreshing = isRefreshing,
                onRefresh = { vm.refresh() },
                onToggleShowArchived = { vm.setShowArchived(it) },
                onOpenChild = { child -> navController.navigate("child/${Uri.encode(child.childId)}") },
                onQuickDeposit = { child -> depositTarget = child },
                onQuickSpend = { child -> spendTarget = child },
                onOpenSettings = { navController.navigate("settings") },
            )
        }

        composable("child/{childId}") { backStackEntry ->
            val childId = Uri.decode(backStackEntry.arguments?.getString("childId").orEmpty())
            val child = snapshot.children.firstOrNull { it.childId == childId }
            if (child != null) {
                ChildDetailScreen(
                    snapshot = snapshot,
                    child = child,
                    isParent = true,
                    isRefreshing = isRefreshing,
                    onRefresh = { vm.refresh() },
                    onBack = { navController.popBackStack() },
                    onQuickDeposit = { depositTarget = child },
                    onQuickSpend = { spendTarget = child },
                    onEditTransaction = { tx -> editTxTarget = tx },
                )
            } else {
                LaunchedEffect(childId) {
                    navController.popBackStack()
                }
            }
        }

        composable("settings") {
            FamilySettingsScreen(
                snapshot = snapshot,
                currentLanguage = language,
                onBack = { navController.popBackStack() },
                onAddParent = { name, email -> vm.addParent(name, email) },
                onDeactivateParent = { vm.deactivateParent(it) },
                onAddChild = { n, e, amt, d, en -> vm.addChild(n, e, amt, d, en) },
                onUpdateChild = { orig, n, e, amt, d, en -> vm.updateChild(orig, n, e, amt, d, en) },
                onSetChildArchived = { orig, arch -> vm.setChildArchived(orig, arch) },
                onUpdateChildAvatar = { child, b64 -> vm.updateChildAvatar(child, b64) },
                onAddCategory = { en, he -> vm.addCategory(en, he) },
                onUpdateCategory = { orig, en, he, act, sort -> vm.updateCategory(orig, en, he, act, sort) },
                onSwapCategoryOrder = { first, second -> vm.swapCategoryOrder(first, second) },
                onUpdateCurrency = { code, sym -> vm.updateCurrency(code, sym) },
                onChangeLanguage = { vm.setLanguage(it) },
                onChangeSheet = { vm.changeLinkedSheet() },
                onSignOut = { vm.signOut() },
                onMessage = { vm.reportMessage(it) },
            )
        }
    }

    depositTarget?.let { child ->
        AddDepositDialog(
            child = child,
            onDismiss = { depositTarget = null },
            onSave = { amount, desc ->
                depositTarget = null
                vm.addDeposit(child.childId, amount, desc)
            },
        )
    }

    spendTarget?.let { child ->
        val balance = snapshot.balancesByChildId[child.childId] ?: BigDecimal.ZERO
        AddSpendDialog(
            child = child,
            currentBalance = balance,
            currencySymbol = snapshot.settings.currencySymbol,
            categories = snapshot.categories,
            onDismiss = { spendTarget = null },
            onSave = { amount, catCode, desc ->
                spendTarget = null
                vm.addSpend(child.childId, amount, catCode, desc)
            },
        )
    }

    editTxTarget?.let { tx ->
        EditTransactionDialog(
            transaction = tx,
            categories = snapshot.categories,
            onDismiss = { editTxTarget = null },
            onSave = { amt, cat, desc, ts ->
                editTxTarget = null
                vm.updateTransaction(tx, amt, cat, desc, ts)
            },
            onSoftDelete = {
                editTxTarget = null
                vm.softDeleteTransaction(tx)
            },
        )
    }
}
