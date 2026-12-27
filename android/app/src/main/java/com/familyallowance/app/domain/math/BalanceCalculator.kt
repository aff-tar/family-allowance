package com.familyallowance.app.domain.math

import com.familyallowance.app.domain.model.AllowanceTransaction
import java.math.BigDecimal
import java.math.RoundingMode

object BalanceCalculator {

    fun computeBalance(transactions: List<AllowanceTransaction>, childId: String): BigDecimal {
        var total = BigDecimal.ZERO
        for (tx in transactions) {
            if (!tx.isDeleted && tx.childId == childId) {
                total = total.add(tx.signedAmount)
            }
        }
        return total.setScale(2, RoundingMode.HALF_UP)
    }

    fun computeBalancesByChildId(
        childIds: Collection<String>,
        transactions: List<AllowanceTransaction>,
    ): Map<String, BigDecimal> {
        val map = LinkedHashMap<String, BigDecimal>(childIds.size)
        for (id in childIds) {
            map[id] = BigDecimal.ZERO
        }
        for (tx in transactions) {
            if (!tx.isDeleted && tx.childId.isNotBlank()) {
                val current = map[tx.childId] ?: BigDecimal.ZERO
                map[tx.childId] = current.add(tx.signedAmount)
            }
        }
        return map.mapValues { (_, v) -> v.setScale(2, RoundingMode.HALF_UP) }
    }
}
