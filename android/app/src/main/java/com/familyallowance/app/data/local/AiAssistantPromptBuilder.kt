package com.familyallowance.app.data.local

import com.familyallowance.app.domain.model.ChildStatus
import com.familyallowance.app.domain.model.FamilySnapshot

/**
 * Generates a self-contained instruction prompt so an AI assistant with native
 * Google Sheets access (such as Instinct) can safely append deposits and spends
 * and query balances directly in the family's spreadsheet.
 */
object AiAssistantPromptBuilder {

    const val ASSISTANT_ACTOR_EMAIL = "instinct-ai@assistant"

    fun buildPrompt(snapshot: FamilySnapshot): String {
        val sheetUrl = "https://docs.google.com/spreadsheets/d/${snapshot.spreadsheetId}/edit"
        val activeChildren = snapshot.children.filter { it.status == ChildStatus.ACTIVE }
        val activeCategories = snapshot.categories.filter { it.isActive }

        return buildString {
            appendLine("You manage my Family Allowance Google Sheet.")
            appendLine("Spreadsheet URL: $sheetUrl")
            appendLine("Spreadsheet ID: ${snapshot.spreadsheetId}")
            appendLine("Currency: ${snapshot.settings.currencyCode} (${snapshot.settings.currencySymbol})")
            appendLine("Timezone: ${snapshot.settings.timezone}")
            appendLine()
            appendLine("Active children (name -> child_id):")
            activeChildren.forEach { child ->
                appendLine("- ${child.name} -> ${child.childId}")
            }
            appendLine()
            appendLine("Active spend categories (code -> EN / HE):")
            activeCategories.forEach { cat ->
                appendLine("- ${cat.code} -> ${cat.labelEn} / ${cat.labelHe}")
            }
            appendLine("- custom -> Custom / מותאם אישית")
            appendLine()
            appendLine("Rules for recording a DEPOSIT or SPEND:")
            appendLine("1. ONLY append a new row to the 'Transactions' tab. NEVER overwrite or delete existing rows.")
            appendLine("2. Use these exact 14 columns (A..N):")
            appendLine("   A tx_id: unique ID (e.g. ai-<timestamp>)")
            appendLine("   B timestamp_iso: current ISO-8601 timestamp in ${snapshot.settings.timezone}")
            appendLine("   C month_key: YYYY-MM in ${snapshot.settings.timezone}")
            appendLine("   D child_id: exact child_id from the list above")
            appendLine("   E type: DEPOSIT or SPEND")
            appendLine("   F amount: positive decimal number (e.g. 25.00)")
            appendLine("   G signed_amount: +amount for DEPOSIT, -amount for SPEND")
            appendLine("   H category_code: empty for DEPOSIT; active category code (or custom) for SPEND")
            appendLine("   I description: brief note from my message")
            appendLine("   J actor_email: $ASSISTANT_ACTOR_EMAIL")
            appendLine("   K idempotency_key: leave blank")
            appendLine("   L is_deleted: FALSE")
            appendLine("   M updated_at: same ISO-8601 timestamp as column B")
            appendLine("   N updated_by: $ASSISTANT_ACTOR_EMAIL")
            appendLine("3. Always confirm the child, amount, type, category (for spends), and new balance after writing.")
            appendLine()
            appendLine("For balance checks: read the 'Summary' tab, or sum non-deleted signed_amount (col G where col L != TRUE) in 'Transactions'.")
        }.trimEnd()
    }
}
