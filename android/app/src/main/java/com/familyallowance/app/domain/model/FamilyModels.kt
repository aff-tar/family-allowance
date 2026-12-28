package com.familyallowance.app.domain.model

import java.math.BigDecimal

enum class MemberStatus {
    ACTIVE,
    INACTIVE;

    companion object {
        fun fromWire(raw: String?): MemberStatus =
            when (raw?.trim()?.lowercase()) {
                "inactive" -> INACTIVE
                else -> ACTIVE
            }
    }

    fun toWire(): String = name.lowercase()
}

enum class ChildStatus {
    ACTIVE,
    ARCHIVED;

    companion object {
        fun fromWire(raw: String?): ChildStatus =
            when (raw?.trim()?.lowercase()) {
                "archived" -> ARCHIVED
                else -> ACTIVE
            }
    }

    fun toWire(): String = name.lowercase()
}

enum class TransactionType(val isCredit: Boolean) {
    INITIAL(isCredit = true),
    AUTO_WEEKLY(isCredit = true),
    DEPOSIT(isCredit = true),
    SPEND(isCredit = false);

    companion object {
        fun fromWire(raw: String?): TransactionType =
            when (raw?.trim()?.uppercase()) {
                "INITIAL" -> INITIAL
                "AUTO_WEEKLY" -> AUTO_WEEKLY
                "DEPOSIT", "CREDIT", "ADD" -> DEPOSIT
                "SPEND", "EXPENSE", "DEBIT", "PURCHASE" -> SPEND
                else -> DEPOSIT
            }
    }
}

data class FamilySettings(
    val schemaVersion: Int = 1,
    val currencyCode: String = "ILS",
    val currencySymbol: String = "₪",
    val timezone: String = "Asia/Jerusalem",
    val initialized: Boolean = false,
    val initializedBy: String = "",
    val initializedAt: String = "",
    val weeklyTriggerHour: Int = 0,
    val rowIndicesByKey: Map<String, Int> = emptyMap(),
    val updatedAtByKey: Map<String, String> = emptyMap(),
)

data class ParentMember(
    val parentId: String,
    val name: String,
    val email: String,
    val isPrimary: Boolean,
    val status: MemberStatus,
    val createdAt: String,
    val updatedAt: String,
    val sheetRowIndex: Int = -1,
)

data class ChildMember(
    val childId: String,
    val name: String,
    val email: String,
    val weeklyAmount: BigDecimal,
    val weeklyDay: Int, // ISO-8601: 1=Mon .. 7=Sun
    val weeklyEnabled: Boolean,
    val hasAvatar: Boolean,
    val status: ChildStatus,
    val createdAt: String,
    val updatedAt: String,
    val sheetRowIndex: Int = -1,
)

data class AvatarRecord(
    val childId: String,
    val mimeType: String,
    val avatarBase64: String,
    val updatedAt: String,
    val updatedBy: String,
    val sheetRowIndex: Int = -1,
)

data class SpendCategory(
    val categoryId: String,
    val code: String,
    val labelEn: String,
    val labelHe: String,
    val isActive: Boolean,
    val sortOrder: Int,
    val updatedAt: String,
    val sheetRowIndex: Int = -1,
) {
    fun localizedLabel(isHebrew: Boolean): String =
        if (isHebrew && labelHe.isNotBlank()) labelHe else labelEn.ifBlank { code }
}

data class AllowanceTransaction(
    val txId: String,
    val timestampIso: String,
    val monthKey: String,
    val childId: String,
    val type: TransactionType,
    val amount: BigDecimal,
    val signedAmount: BigDecimal,
    val categoryCode: String,
    val description: String,
    val actorEmail: String,
    val idempotencyKey: String,
    val isDeleted: Boolean,
    val updatedAt: String,
    val updatedBy: String,
    val sheetRowIndex: Int = -1,
    val isSyntheticTxId: Boolean = false,
)

sealed interface UserRole {
    data object Parent : UserRole
    data class Child(val childId: String) : UserRole
    data object Unauthorized : UserRole
}

data class CategorySpendTotal(
    val categoryCode: String,
    val labelEn: String,
    val labelHe: String,
    val isCustom: Boolean,
    val isDeactivated: Boolean,
    val totalSpend: BigDecimal,
) {
    fun localizedLabel(isHebrew: Boolean): String =
        if (isHebrew && labelHe.isNotBlank()) labelHe else labelEn.ifBlank { categoryCode }
}

data class MonthlySummary(
    val monthKey: String,
    val totalDeposits: BigDecimal,
    val totalSpend: BigDecimal,
    val netChange: BigDecimal,
    val spendByCategory: List<CategorySpendTotal>,
)

data class FamilySnapshot(
    val spreadsheetId: String,
    val settings: FamilySettings,
    val parents: List<ParentMember>,
    val children: List<ChildMember>,
    val avatarsByChildId: Map<String, AvatarRecord>,
    val categories: List<SpendCategory>,
    val transactions: List<AllowanceTransaction>,
    val balancesByChildId: Map<String, BigDecimal>,
    val role: UserRole,
)

sealed class SheetException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class Unauthenticated(message: String = "Authentication required", cause: Throwable? = null) :
        SheetException(message, cause)

    class Forbidden(message: String = "Google Sheet access denied", cause: Throwable? = null) :
        SheetException(message, cause)

    class RateLimited(message: String = "Google Sheets rate limit exceeded", cause: Throwable? = null) :
        SheetException(message, cause)

    class ConcurrencyConflict(message: String = "Row was modified by another parent") :
        SheetException(message)

    class ReadOnlyChild(message: String = "Child accounts are read-only") :
        SheetException(message)

    class UninitializedSheet(message: String = "Spreadsheet is not initialized") :
        SheetException(message)

    class Validation(message: String) : SheetException(message)

    class Network(message: String = "Network or server error", cause: Throwable? = null) :
        SheetException(message, cause)
}
