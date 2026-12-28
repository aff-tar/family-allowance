package com.familyallowance.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextInput
import com.familyallowance.app.domain.model.AllowanceTransaction
import com.familyallowance.app.domain.model.ChildMember
import com.familyallowance.app.domain.model.ChildStatus
import com.familyallowance.app.domain.model.FamilySettings
import com.familyallowance.app.domain.model.FamilySnapshot
import com.familyallowance.app.domain.model.SpendCategory
import com.familyallowance.app.domain.model.TransactionType
import com.familyallowance.app.domain.model.UserRole
import com.familyallowance.app.ui.child.ChildDetailScreen
import com.familyallowance.app.ui.dashboard.ParentDashboardScreen
import com.familyallowance.app.ui.theme.FamilyAllowanceTheme
import com.familyallowance.app.ui.transactions.AddSpendDialog
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.math.BigDecimal

@RunWith(RobolectricTestRunner::class)
class ComposeUiSmokeTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val child1 = ChildMember(
        childId = "c1",
        name = "Child 1",
        email = "child1@example.com",
        weeklyAmount = BigDecimal("50.00"),
        weeklyDay = 7,
        weeklyEnabled = true,
        hasAvatar = false,
        status = ChildStatus.ACTIVE,
        createdAt = "",
        updatedAt = "",
    )

    @Test
    fun childReadOnlyViewShowsBalanceAndHidesParentWriteButtons() {
        val snapshot = FamilySnapshot(
            spreadsheetId = "sheet1",
            settings = FamilySettings(currencyCode = "ILS", currencySymbol = "₪", initialized = true),
            parents = emptyList(),
            children = listOf(child1),
            avatarsByChildId = emptyMap(),
            categories = listOf(
                SpendCategory("cat1", "cash", "Cash", "מזומן", true, 1, ""),
            ),
            transactions = listOf(
                AllowanceTransaction(
                    txId = "t1",
                    timestampIso = "2026-12-27T00:00:00+02:00",
                    monthKey = "2026-12",
                    childId = "c1",
                    type = TransactionType.AUTO_WEEKLY,
                    amount = BigDecimal("50.00"),
                    signedAmount = BigDecimal("50.00"),
                    categoryCode = "",
                    description = "Weekly",
                    actorEmail = "system@weekly-trigger",
                    idempotencyKey = "AUTO_WEEKLY:c1:2026-W52",
                    isDeleted = false,
                    updatedAt = "",
                    updatedBy = "",
                )
            ),
            balancesByChildId = mapOf("c1" to BigDecimal("50.00")),
            role = UserRole.Child("c1"),
        )

        composeRule.setContent {
            FamilyAllowanceTheme {
                ChildDetailScreen(
                    snapshot = snapshot,
                    child = child1,
                    isParent = false,
                    isRefreshing = false,
                    onRefresh = {},
                )
            }
        }

        composeRule.onAllNodesWithText("Child 1")[0].assertIsDisplayed()
        composeRule.onNodeWithText("\u2066₪50.00\u2069").assertIsDisplayed()
        composeRule.onNodeWithText("Deposit").assertDoesNotExist()
        composeRule.onNodeWithText("Spend").assertDoesNotExist()
    }

    @Test
    fun spendDialogShowsNegativeBalanceWarningWhenSpendExceedsBalance() {
        composeRule.setContent {
            FamilyAllowanceTheme {
                AddSpendDialog(
                    child = child1,
                    currentBalance = BigDecimal("10.00"),
                    currencySymbol = "₪",
                    categories = listOf(SpendCategory("cat1", "cash", "Cash", "מזומן", true, 1, "")),
                    onDismiss = {},
                    onSave = { _, _, _ -> },
                )
            }
        }

        composeRule.onNodeWithText("Amount").performTextInput("22.50")
        composeRule.onNodeWithText(
            "Heads up: this spend will bring Child 1's balance to \u2066-₪12.50\u2069 (negative)."
        ).assertIsDisplayed()
    }

    @Test
    fun parentDashboardHidesFamilyTotalAndShowsAllChildrenWithActions() {
        val child2 = child1.copy(childId = "c2", name = "Child 2", email = "child2@example.com")
        val snapshot = FamilySnapshot(
            spreadsheetId = "sheet1",
            settings = FamilySettings(currencyCode = "ILS", currencySymbol = "₪", initialized = true),
            parents = emptyList(),
            children = listOf(child1, child2),
            avatarsByChildId = emptyMap(),
            categories = emptyList(),
            transactions = emptyList(),
            balancesByChildId = mapOf("c1" to BigDecimal("226.60"), "c2" to BigDecimal("365.66")),
            role = UserRole.Parent,
        )

        composeRule.setContent {
            FamilyAllowanceTheme {
                ParentDashboardScreen(
                    snapshot = snapshot,
                    showArchived = false,
                    isRefreshing = false,
                    onRefresh = {},
                    onToggleShowArchived = {},
                    onOpenChild = {},
                    onQuickDeposit = {},
                    onQuickSpend = {},
                    onOpenSettings = {},
                )
            }
        }

        composeRule.onNodeWithText("Total Family Balance").assertDoesNotExist()
        composeRule.onNodeWithText("Child 1").assertIsDisplayed()
        composeRule.onNodeWithText("Child 2").assertIsDisplayed()
        composeRule.onAllNodesWithText("Deposit")[0].assertIsDisplayed()
        composeRule.onAllNodesWithText("Spend")[0].assertIsDisplayed()
    }
}
