package com.familyallowance.app

import com.familyallowance.app.domain.math.BalanceCalculator
import com.familyallowance.app.domain.math.MoneyFormatter
import com.familyallowance.app.domain.math.MonthlySummaryCalculator
import com.familyallowance.app.domain.model.AllowanceTransaction
import com.familyallowance.app.domain.model.SpendCategory
import com.familyallowance.app.domain.model.TransactionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class BalanceAndMonthlySummaryTest {

    private val categories = listOf(
        SpendCategory("cat1", "cash", "Cash", "מזומן", isActive = true, sortOrder = 1, updatedAt = ""),
        SpendCategory("cat2", "old_cat", "Old Category", "ישן", isActive = false, sortOrder = 2, updatedAt = ""),
    )

    @Test
    fun calculatesNegativeBalancesAndIgnoresSoftDeletedRows() {
        val txs = listOf(
            tx("1", "2026-12", "c1", TransactionType.DEPOSIT, "50.00", "50.00", isDeleted = false),
            tx("2", "2026-12", "c1", TransactionType.SPEND, "62.50", "-62.50", category = "cash", isDeleted = false),
            tx("3", "2026-12", "c1", TransactionType.SPEND, "100.00", "-100.00", category = "cash", isDeleted = true),
        )
        val balance = BalanceCalculator.computeBalance(txs, "c1")
        assertEquals(BigDecimal("-12.50"), balance)
    }

    @Test
    fun monthlySummaryAlwaysIncludesCurrentMonthEvenWithZeroSpends() {
        val fixedClock = Clock.fixed(Instant.parse("2026-12-27T10:00:00Z"), ZoneOffset.UTC)
        val txs = listOf(
            tx("1", "2026-11", "c1", TransactionType.DEPOSIT, "100.00", "100.00"),
            tx("2", "2026-11", "c1", TransactionType.SPEND, "20.00", "-20.00", category = "old_cat"),
            tx("3", "2026-11", "c1", TransactionType.SPEND, "15.00", "-15.00", category = "custom"),
        )

        val summaries = MonthlySummaryCalculator.computeForChild(
            childId = "c1",
            transactions = txs,
            categories = categories,
            timezone = "Asia/Jerusalem",
            clock = fixedClock,
        )

        assertEquals(2, summaries.size)
        assertEquals("2026-12", summaries[0].monthKey)
        assertEquals(BigDecimal("0.00"), summaries[0].totalSpend)
        assertTrue(summaries[0].spendByCategory.isEmpty())

        val nov = summaries[1]
        assertEquals("2026-11", nov.monthKey)
        assertEquals(BigDecimal("100.00"), nov.totalDeposits)
        assertEquals(BigDecimal("35.00"), nov.totalSpend)
        assertEquals(BigDecimal("65.00"), nov.netChange)
        assertEquals(2, nov.spendByCategory.size)
        assertTrue(nov.spendByCategory[0].isDeactivated)
        assertTrue(nov.spendByCategory[1].isCustom)
    }

    @Test
    fun moneyFormatterWrapsWithLtrIsolates() {
        assertEquals("\u2066₪50.00\u2069", MoneyFormatter.format(BigDecimal("50"), "₪"))
        assertEquals("\u2066-₪12.50\u2069", MoneyFormatter.format(BigDecimal("-12.5"), "₪"))
        assertEquals("\u2066+₪50.00\u2069", MoneyFormatter.format(BigDecimal("50"), "₪", showPlusForPositive = true))
    }

    private fun tx(
        id: String,
        monthKey: String,
        childId: String,
        type: TransactionType,
        amount: String,
        signed: String,
        category: String = "",
        isDeleted: Boolean = false,
    ) = AllowanceTransaction(
        txId = id,
        timestampIso = "$monthKey-01T10:00:00+02:00",
        monthKey = monthKey,
        childId = childId,
        type = type,
        amount = BigDecimal(amount),
        signedAmount = BigDecimal(signed),
        categoryCode = category,
        description = "",
        actorEmail = "parent@example.com",
        idempotencyKey = "",
        isDeleted = isDeleted,
        updatedAt = "",
        updatedBy = "",
    )
}
