package com.familyallowance.app

import com.familyallowance.app.data.local.AiAssistantPromptBuilder
import com.familyallowance.app.domain.model.ChildMember
import com.familyallowance.app.domain.model.ChildStatus
import com.familyallowance.app.domain.model.FamilySettings
import com.familyallowance.app.domain.model.FamilySnapshot
import com.familyallowance.app.domain.model.SpendCategory
import com.familyallowance.app.domain.model.UserRole
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

class AiAssistantPromptBuilderTest {

    @Test
    fun buildsPromptWithSheetIdActiveChildrenAndActiveCategoriesOnly() {
        val snapshot = FamilySnapshot(
            spreadsheetId = "1BxiMVs0XRA5nFMdKvBdBZjgmUUqptlbs74OgvE2upms",
            settings = FamilySettings(
                currencyCode = "ILS",
                currencySymbol = "₪",
                timezone = "Asia/Jerusalem",
                initialized = true,
            ),
            parents = emptyList(),
            children = listOf(
                ChildMember("c_active", "Child One", "c1@example.com", BigDecimal("40"), 7, true, false, ChildStatus.ACTIVE, "", ""),
                ChildMember("c_arch", "Archived Kid", "c2@example.com", BigDecimal("30"), 7, false, false, ChildStatus.ARCHIVED, "", ""),
            ),
            avatarsByChildId = emptyMap(),
            categories = listOf(
                SpendCategory("cat1", "cash", "Cash", "מזומן", isActive = true, sortOrder = 1, updatedAt = ""),
                SpendCategory("cat2", "old_cat", "Old Category", "ישן", isActive = false, sortOrder = 2, updatedAt = ""),
            ),
            transactions = emptyList(),
            balancesByChildId = emptyMap(),
            role = UserRole.Parent,
        )

        val prompt = AiAssistantPromptBuilder.buildPrompt(snapshot)
        assertTrue(prompt.contains("1BxiMVs0XRA5nFMdKvBdBZjgmUUqptlbs74OgvE2upms"))
        assertTrue(prompt.contains("Child One -> c_active"))
        assertFalse(prompt.contains("Archived Kid"))
        assertTrue(prompt.contains("cash -> Cash / מזומן"))
        assertFalse(prompt.contains("old_cat"))
        assertTrue(prompt.contains("instinct-ai@assistant"))
        assertTrue(prompt.contains("Transactions"))
        assertTrue(prompt.contains("ONLY append a new row"))
    }
}
