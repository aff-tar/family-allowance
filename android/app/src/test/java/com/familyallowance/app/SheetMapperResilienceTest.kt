package com.familyallowance.app

import com.familyallowance.app.data.sheet.SheetMapper
import com.familyallowance.app.domain.model.TransactionType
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
}
