package com.familyallowance.app

import com.familyallowance.app.data.sheet.SheetMapper
import com.familyallowance.app.domain.model.ChildMember
import com.familyallowance.app.domain.model.ChildStatus
import com.familyallowance.app.domain.model.SpendCategory
import com.familyallowance.app.domain.model.TransactionType
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

class SheetMapperResilienceTest {

    @Test
    fun parsesManuallyAddedTransactionRowsWithBlankDerivedColumns() {
        val rows = listOf(
            listOf(JsonPrimitive("tx_id"), JsonPrimitive("timestamp_iso")), // header
            // Row missing tx_id, month_key, signed_amount, and is_deleted
            listOf(
                JsonPrimitive(""),
                JsonPrimitive("2026-12-15T10:30:00+02:00"),
                JsonPrimitive(""),
                JsonPrimitive("c1"),
                JsonPrimitive("SPEND"),
                JsonPrimitive(25.5),
                JsonPrimitive(""),
                JsonPrimitive("cash"),
                JsonPrimitive("Ice cream"),
            ),
            // Row using Google Sheets serial date (46000 ~ 2025-12-09) and missing signed_amount
            listOf(
                JsonPrimitive("tx-serial"),
                JsonPrimitive(46000.5),
                JsonPrimitive(""),
                JsonPrimitive("c1"),
                JsonPrimitive("DEPOSIT"),
                JsonPrimitive("100"),
                JsonPrimitive(""),
            ),
        )

        val parsed = SheetMapper.parseTransactions(rows, "Asia/Jerusalem")
        assertEquals(2, parsed.size)

        val manualSpend = parsed[0]
        assertTrue(manualSpend.isSyntheticTxId)
        assertEquals("manual_row_2", manualSpend.txId)
        assertEquals("2026-12", manualSpend.monthKey)
        assertEquals(TransactionType.SPEND, manualSpend.type)
        assertEquals(BigDecimal("25.50"), manualSpend.amount)
        assertEquals(BigDecimal("-25.50"), manualSpend.signedAmount)
        assertFalse(manualSpend.isDeleted)

        val serialDeposit = parsed[1]
        assertFalse(serialDeposit.isSyntheticTxId)
        assertEquals("tx-serial", serialDeposit.txId)
        assertEquals(BigDecimal("100.00"), serialDeposit.signedAmount)
        assertTrue(serialDeposit.monthKey.matches(Regex("\\d{4}-\\d{2}")))
    }

    @Test
    fun resolvesAiWrittenChildNamesLocalizedCategoriesAndTypeAliases() {
        val children = listOf(
            ChildMember("c_abc123", "Child One", "c1@example.com", BigDecimal("40"), 7, true, false, ChildStatus.ACTIVE, "", ""),
        )
        val categories = listOf(
            SpendCategory("cat1", "cash", "Cash", "מזומן", isActive = true, sortOrder = 1, updatedAt = ""),
            SpendCategory("cat2", "digital_goods", "Digital Goods", "מוצרים דיגיטליים", isActive = true, sortOrder = 2, updatedAt = ""),
        )
        val rows = listOf(
            listOf(JsonPrimitive("tx_id")), // header
            listOf(
                JsonPrimitive("ai-1"),
                JsonPrimitive("2026-12-28T10:00:00+02:00"),
                JsonPrimitive("2026-12"),
                JsonPrimitive("child one"),
                JsonPrimitive("expense"),
                JsonPrimitive(15.0),
                JsonPrimitive(""),
                JsonPrimitive("מזומן"),
                JsonPrimitive("Snacks"),
            ),
            listOf(
                JsonPrimitive("ai-2"),
                JsonPrimitive("2026-12-28T11:00:00+02:00"),
                JsonPrimitive("2026-12"),
                JsonPrimitive("Child One"),
                JsonPrimitive("PURCHASE"),
                JsonPrimitive(30.0),
                JsonPrimitive(""),
                JsonPrimitive("Digital Goods"),
                JsonPrimitive("Game"),
            ),
            listOf(
                JsonPrimitive("ai-3"),
                JsonPrimitive("2026-12-28T12:00:00+02:00"),
                JsonPrimitive("2026-12"),
                JsonPrimitive("c_abc123"),
                JsonPrimitive("credit"),
                JsonPrimitive(50.0),
                JsonPrimitive(""),
                JsonPrimitive(""),
                JsonPrimitive("Bonus"),
            ),
        )

        val parsed = SheetMapper.parseTransactions(rows, "Asia/Jerusalem", children, categories)
        assertEquals(3, parsed.size)

        assertEquals("c_abc123", parsed[0].childId)
        assertEquals(TransactionType.SPEND, parsed[0].type)
        assertEquals("cash", parsed[0].categoryCode)
        assertEquals(BigDecimal("-15.00"), parsed[0].signedAmount)

        assertEquals("c_abc123", parsed[1].childId)
        assertEquals(TransactionType.SPEND, parsed[1].type)
        assertEquals("digital_goods", parsed[1].categoryCode)
        assertEquals(BigDecimal("-30.00"), parsed[1].signedAmount)

        assertEquals("c_abc123", parsed[2].childId)
        assertEquals(TransactionType.DEPOSIT, parsed[2].type)
        assertEquals(BigDecimal("50.00"), parsed[2].signedAmount)
    }

    @Test
    fun normalizesSpendPositiveSignedAmountAndPrefersActiveChildOnNameCollision() {
        val children = listOf(
            ChildMember("c_old", "Sam", "", BigDecimal("20"), 7, false, false, ChildStatus.ARCHIVED, "", ""),
            ChildMember("c_new", "Sam", "", BigDecimal("50"), 7, true, false, ChildStatus.ACTIVE, "", ""),
        )
        val rows = listOf(
            listOf(JsonPrimitive("tx_id")),
            listOf(
                JsonPrimitive("manual-spend"),
                JsonPrimitive("2026-12-20T12:00:00+02:00"),
                JsonPrimitive(""),
                JsonPrimitive("Sam"),
                JsonPrimitive("SPEND"),
                JsonPrimitive(35.0),
                JsonPrimitive(35.0), // positive signed_amount entered by mistake
            ),
        )
        val parsed = SheetMapper.parseTransactions(rows, "Asia/Jerusalem", children)
        assertEquals(1, parsed.size)
        assertEquals("c_new", parsed[0].childId)
        assertEquals(BigDecimal("-35.00"), parsed[0].signedAmount)
        assertEquals("2026-12", parsed[0].monthKey)
        assertFalse(SheetMapper.isValidIsoTimestamp("not-a-date"))
        assertTrue(SheetMapper.isValidIsoTimestamp("2026-12-20T12:00:00+02:00"))
    }

    @Test
    fun healsNumericSerialMonthKeyHandlesJsonNullAndAcceptsYesInitialized() {
        val settings = SheetMapper.parseSettings(
            listOf(
                listOf(JsonPrimitive("key"), JsonPrimitive("value")),
                listOf(JsonPrimitive("initialized"), JsonPrimitive("YES")),
            )
        )
        assertTrue(settings.initialized)

        val rows = listOf(
            listOf(JsonPrimitive("tx_id")),
            listOf(
                JsonPrimitive("ai-date"),
                JsonPrimitive("2026-12-28T00:05:00+02:00"),
                JsonPrimitive(46357), // Sheets auto-parsed "2026-12" into serial date
                JsonPrimitive("c1"),
                JsonPrimitive("AUTO_WEEKLY"),
                JsonPrimitive(40.0),
                JsonPrimitive(40.0),
                JsonNull,
                JsonNull,
            ),
        )
        val parsed = SheetMapper.parseTransactions(rows, "Asia/Jerusalem")
        assertEquals("2026-12", parsed[0].monthKey)
        assertEquals("", parsed[0].categoryCode)
        assertEquals("", parsed[0].description)

        val decimalCommaRows = listOf(
            listOf(JsonPrimitive("tx_id")),
            listOf(
                JsonPrimitive("manual-comma"),
                JsonPrimitive("2026-12-28T10:00:00+02:00"),
                JsonPrimitive("2026-12"),
                JsonPrimitive("c1"),
                JsonPrimitive("SPEND"),
                JsonPrimitive("25,50"),
                JsonPrimitive(""),
            ),
        )
        val commaParsed = SheetMapper.parseTransactions(decimalCommaRows, "Asia/Jerusalem")
        assertEquals(BigDecimal("25.50"), commaParsed[0].amount)
        assertEquals(BigDecimal("-25.50"), commaParsed[0].signedAmount)
    }
}
