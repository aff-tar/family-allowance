package com.familyallowance.app.data.sheet

import com.familyallowance.app.domain.model.SpendCategory

object SheetSchema {

    const val TAB_SETTINGS = "Settings"
    const val TAB_PARENTS = "Parents"
    const val TAB_CHILDREN = "Children"
    const val TAB_AVATARS = "Avatars"
    const val TAB_CATEGORIES = "Categories"
    const val TAB_TRANSACTIONS = "Transactions"
    const val TAB_SUMMARY = "Summary"
    const val TAB_QUICK_ENTRY = "QuickEntry"

    val ALL_TAB_NAMES = listOf(
        TAB_SETTINGS,
        TAB_PARENTS,
        TAB_CHILDREN,
        TAB_AVATARS,
        TAB_CATEGORIES,
        TAB_TRANSACTIONS,
        TAB_SUMMARY,
        TAB_QUICK_ENTRY,
    )

    val DATA_READ_RANGES = listOf(
        "$TAB_SETTINGS!A1:D100",
        "$TAB_PARENTS!A1:G200",
        "$TAB_CHILDREN!A1:J200",
        "$TAB_AVATARS!A1:E200",
        "$TAB_CATEGORIES!A1:G200",
        "$TAB_TRANSACTIONS!A1:N",
    )

    val SETTINGS_HEADERS = listOf("key", "value", "updated_at", "updated_by")
    val PARENTS_HEADERS = listOf("parent_id", "name", "email", "is_primary", "status", "created_at", "updated_at")
    val CHILDREN_HEADERS = listOf(
        "child_id", "name", "email", "weekly_amount", "weekly_day",
        "weekly_enabled", "has_avatar", "status", "created_at", "updated_at",
    )
    val AVATARS_HEADERS = listOf("child_id", "mime_type", "avatar_base64", "updated_at", "updated_by")
    val CATEGORIES_HEADERS = listOf(
        "category_id", "code", "label_en", "label_he", "is_active", "sort_order", "updated_at",
    )
    val TRANSACTIONS_HEADERS = listOf(
        "tx_id", "timestamp_iso", "month_key", "child_id", "type",
        "amount", "signed_amount", "category_code", "description", "actor_email",
        "idempotency_key", "is_deleted", "updated_at", "updated_by",
    )
    val SUMMARY_HEADERS = listOf(
        "child_id", "name", "status", "current_balance", "current_month_spend",
    )

    fun defaultCategories(nowIso: String): List<SpendCategory> = listOf(
        SpendCategory("cat_cash", "cash", "Cash", "מזומן", isActive = true, sortOrder = 1, updatedAt = nowIso),
        SpendCategory("cat_paybox", "paybox", "PayBox", "פייבוקס", isActive = true, sortOrder = 2, updatedAt = nowIso),
        SpendCategory(
            "cat_digital_goods",
            "digital_goods",
            "Digital Goods",
            "מוצרים דיגיטליים",
            isActive = true,
            sortOrder = 3,
            updatedAt = nowIso,
        ),
    )

    /**
     * Builds dynamic formula rows for the Summary tab so manual edits in Google Sheets
     * update balances and current-month spend automatically.
     */
    fun buildSummaryFormulaRows(maxChildrenRows: Int = 50): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        rows.add(SUMMARY_HEADERS)
        for (i in 2..(maxChildrenRows + 1)) {
            val childIdCell = "$TAB_CHILDREN!A$i"
            val nameCell = "$TAB_CHILDREN!B$i"
            val statusCell = "$TAB_CHILDREN!H$i"
            val balanceFormula =
                "=IF($childIdCell=\"\",\"\",SUMIFS($TAB_TRANSACTIONS!\$G\$2:\$G,$TAB_TRANSACTIONS!\$D\$2:\$D,$childIdCell,$TAB_TRANSACTIONS!\$L\$2:\$L,FALSE))"
            val monthSpendFormula =
                "=IF($childIdCell=\"\",\"\",ABS(SUMIFS($TAB_TRANSACTIONS!\$G\$2:\$G,$TAB_TRANSACTIONS!\$D\$2:\$D,$childIdCell,$TAB_TRANSACTIONS!\$C\$2:\$C,TEXT(TODAY(),\"yyyy-mm\"),$TAB_TRANSACTIONS!\$E\$2:\$E,\"SPEND\",$TAB_TRANSACTIONS!\$L\$2:\$L,FALSE)))"
            rows.add(
                listOf(
                    "=IF($childIdCell=\"\",\"\",$childIdCell)",
                    "=IF($childIdCell=\"\",\"\",$nameCell)",
                    "=IF($childIdCell=\"\",\"\",$statusCell)",
                    balanceFormula,
                    monthSpendFormula,
                )
            )
        }
        return rows
    }

    /**
     * Starter layout for the QuickEntry tab (pairs with WeeklyAllowance.gs setupQuickEntryTab()
     * for dropdown validations, checkbox formatting, and the Submit trigger).
     */
    fun buildQuickEntryRows(): List<List<String>> = listOf(
        listOf("Family Allowance — Quick Entry", "", "", "_active_children", "_active_categories"),
        listOf(
            "Child",
            "",
            "",
            "=IFERROR(FILTER($TAB_CHILDREN!B2:B, $TAB_CHILDREN!H2:H=\"active\"), \"\")",
            "=IFERROR({FILTER($TAB_CATEGORIES!C2:C, $TAB_CATEGORIES!E2:E=TRUE); \"Custom\"}, \"Custom\")",
        ),
        listOf("Type", "SPEND"),
        listOf("Amount", ""),
        listOf("Category (Spend)", ""),
        listOf("Description", ""),
        listOf("Submit", "FALSE"),
        listOf("Status", "Run setupQuickEntryTab() in Extensions -> Apps Script to enable Submit checkbox."),
    )
}
