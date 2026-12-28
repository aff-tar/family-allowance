package com.familyallowance.app.domain.usecase

import com.familyallowance.app.domain.model.ChildMember
import com.familyallowance.app.domain.model.ChildStatus
import com.familyallowance.app.domain.model.MemberStatus
import com.familyallowance.app.domain.model.ParentMember
import java.math.BigDecimal

object FormValidator {

    private val EMAIL_REGEX = Regex("^[A-Za-z0-9+_.-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$")
    private val SHEET_URL_REGEX = Regex("/spreadsheets/d/([a-zA-Z0-9-_]+)")
    private val SHEET_ID_REGEX = Regex("^[a-zA-Z0-9-_]{20,}$")

    private val THOUSANDS_COMMA_REGEX = Regex("^\\d{1,3}(,\\d{3})+$")

    internal fun normalizeNumericInput(raw: String): String {
        val trimmed = raw.trim().replace(" ", "").replace("\u00A0", "")
        if (trimmed.isEmpty()) return ""
        val hasComma = ',' in trimmed
        val hasDot = '.' in trimmed
        return when {
            hasComma && hasDot -> {
                // Whichever separator appears last is the decimal separator
                if (trimmed.lastIndexOf(',') > trimmed.lastIndexOf('.')) {
                    trimmed.replace(".", "").replace(",", ".")
                } else {
                    trimmed.replace(",", "")
                }
            }
            hasComma -> {
                if (THOUSANDS_COMMA_REGEX.matches(trimmed)) {
                    trimmed.replace(",", "")
                } else {
                    trimmed.replace(",", ".")
                }
            }
            else -> trimmed
        }
    }

    fun parsePositiveAmount(raw: String): BigDecimal? {
        val cleaned = normalizeNumericInput(raw)
        if (cleaned.isEmpty()) return null
        val parsed = cleaned.toBigDecimalOrNull() ?: return null
        return if (parsed > BigDecimal.ZERO) parsed else null
    }

    fun parseNonNegativeAmount(raw: String): BigDecimal? {
        val cleaned = normalizeNumericInput(raw)
        if (cleaned.isEmpty()) return BigDecimal.ZERO
        val parsed = cleaned.toBigDecimalOrNull() ?: return null
        return if (parsed >= BigDecimal.ZERO) parsed else null
    }

    fun isValidEmail(email: String): Boolean {
        val trimmed = email.trim()
        return EMAIL_REGEX.matches(trimmed)
    }

    fun hasDuplicateActiveChildEmail(
        email: String,
        children: List<ChildMember>,
        excludeChildId: String? = null,
    ): Boolean {
        val normalized = email.trim().lowercase()
        if (normalized.isEmpty()) return false
        return children.any {
            it.status == ChildStatus.ACTIVE &&
                it.childId != excludeChildId &&
                it.email.trim().lowercase() == normalized
        }
    }

    fun hasDuplicateActiveParentEmail(
        email: String,
        parents: List<ParentMember>,
        excludeParentId: String? = null,
    ): Boolean {
        val normalized = email.trim().lowercase()
        if (normalized.isEmpty()) return false
        return parents.any {
            it.status == MemberStatus.ACTIVE &&
                it.parentId != excludeParentId &&
                it.email.trim().lowercase() == normalized
        }
    }

    fun canDeactivateParent(targetParentId: String, parents: List<ParentMember>): Boolean {
        val activeParents = parents.filter { it.status == MemberStatus.ACTIVE }
        if (activeParents.none { it.parentId == targetParentId }) return true
        return activeParents.size > 1
    }

    fun extractSpreadsheetId(input: String): String? {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return null
        SHEET_URL_REGEX.find(trimmed)?.groupValues?.getOrNull(1)?.let { return it }
        if (trimmed.startsWith("familyallowance://")) {
            val queryPart = trimmed.substringAfter("?", "")
            for (param in queryPart.split("&")) {
                val kv = param.split("=", limit = 2)
                if (kv.size == 2 && kv[0] == "sheetId" && SHEET_ID_REGEX.matches(kv[1])) {
                    return kv[1]
                }
            }
        }
        return if (SHEET_ID_REGEX.matches(trimmed)) trimmed else null
    }
}
