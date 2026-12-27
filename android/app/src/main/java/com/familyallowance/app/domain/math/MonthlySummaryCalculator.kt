package com.familyallowance.app.domain.math

import com.familyallowance.app.domain.model.AllowanceTransaction
import com.familyallowance.app.domain.model.CategorySpendTotal
import com.familyallowance.app.domain.model.MonthlySummary
import com.familyallowance.app.domain.model.SpendCategory
import com.familyallowance.app.domain.model.TransactionType
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Clock
import java.time.YearMonth
import java.time.ZoneId

object MonthlySummaryCalculator {

    const val CUSTOM_CATEGORY_CODE = "custom"

    fun computeForChild(
        childId: String,
        transactions: List<AllowanceTransaction>,
        categories: List<SpendCategory>,
        timezone: String,
        clock: Clock = Clock.systemUTC(),
    ): List<MonthlySummary> {
        val zoneId = runCatching { ZoneId.of(timezone) }.getOrElse { ZoneId.of("Asia/Jerusalem") }
        val currentMonthKey = YearMonth.now(clock.withZone(zoneId)).toString() // YYYY-MM

        val categoryByCode = categories.associateBy { it.code.trim().lowercase() }
        val activeTxs = transactions.filter { !it.isDeleted && it.childId == childId }

        val grouped = LinkedHashMap<String, MutableList<AllowanceTransaction>>()
        grouped[currentMonthKey] = mutableListOf()

        for (tx in activeTxs) {
            val key = tx.monthKey.ifBlank { currentMonthKey }
            grouped.getOrPut(key) { mutableListOf() }.add(tx)
        }

        return grouped.entries
            .sortedByDescending { it.key }
            .map { (monthKey, monthTxs) ->
                var deposits = BigDecimal.ZERO
                var totalSpend = BigDecimal.ZERO
                val spendByCode = LinkedHashMap<String, BigDecimal>()

                for (tx in monthTxs) {
                    if (tx.type == TransactionType.SPEND || tx.signedAmount < BigDecimal.ZERO) {
                        val absSpend = tx.signedAmount.abs()
                        totalSpend = totalSpend.add(absSpend)
                        val normalizedCode = tx.categoryCode.trim().lowercase().ifBlank { CUSTOM_CATEGORY_CODE }
                        spendByCode[normalizedCode] = (spendByCode[normalizedCode] ?: BigDecimal.ZERO).add(absSpend)
                    } else {
                        deposits = deposits.add(tx.signedAmount)
                    }
                }

                val categoryTotals = spendByCode.entries
                    .map { (code, amount) ->
                        val cat = categoryByCode[code]
                        when {
                            code == CUSTOM_CATEGORY_CODE -> CategorySpendTotal(
                                categoryCode = CUSTOM_CATEGORY_CODE,
                                labelEn = "Custom",
                                labelHe = "מותאם אישית",
                                isCustom = true,
                                isDeactivated = false,
                                totalSpend = amount.setScale(2, RoundingMode.HALF_UP),
                            )
                            cat != null -> CategorySpendTotal(
                                categoryCode = cat.code,
                                labelEn = cat.labelEn,
                                labelHe = cat.labelHe,
                                isCustom = false,
                                isDeactivated = !cat.isActive,
                                totalSpend = amount.setScale(2, RoundingMode.HALF_UP),
                            )
                            else -> CategorySpendTotal(
                                categoryCode = code,
                                labelEn = code,
                                labelHe = code,
                                isCustom = false,
                                isDeactivated = true,
                                totalSpend = amount.setScale(2, RoundingMode.HALF_UP),
                            )
                        }
                    }
                    .sortedWith(
                        compareBy<CategorySpendTotal>(
                            { it.isCustom },
                            { categoryByCode[it.categoryCode.lowercase()]?.sortOrder ?: Int.MAX_VALUE },
                            { it.labelEn },
                        )
                    )

                val scaledDeposits = deposits.setScale(2, RoundingMode.HALF_UP)
                val scaledSpend = totalSpend.setScale(2, RoundingMode.HALF_UP)
                MonthlySummary(
                    monthKey = monthKey,
                    totalDeposits = scaledDeposits,
                    totalSpend = scaledSpend,
                    netChange = scaledDeposits.subtract(scaledSpend).setScale(2, RoundingMode.HALF_UP),
                    spendByCategory = categoryTotals,
                )
            }
    }
}
