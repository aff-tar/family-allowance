package com.familyallowance.app.data.sheet

import com.familyallowance.app.data.remote.SheetsApi
import com.familyallowance.app.data.remote.executeSheetsCall
import com.familyallowance.app.data.sheet.SheetMapper.asString
import com.familyallowance.app.domain.model.SheetException

/**
 * Verifies that a target row in Google Sheets has not been modified concurrently
 * by another parent since it was last read.
 */
class OptimisticLockGuard(
    private val sheetsApi: SheetsApi,
) {
    suspend fun verifyRowUnchanged(
        spreadsheetId: String,
        tabName: String,
        rowIndex: Int,
        expectedId: String,
        expectedUpdatedAt: String,
        updatedAtColumnIndex: Int,
        allowSyntheticBlankId: Boolean = false,
    ) {
        if (rowIndex < 2) {
            throw SheetException.ConcurrencyConflict("Invalid sheet row index ($rowIndex)")
        }
        val range = "$tabName!A$rowIndex:N$rowIndex"
        val current = executeSheetsCall {
            sheetsApi.getRangeValues(spreadsheetId = spreadsheetId, range = range)
        }
        val row = current.values.firstOrNull()
            ?: throw SheetException.ConcurrencyConflict("Target row $rowIndex no longer exists")

        val actualId = row.getOrNull(0).asString().trim()
        if (!(allowSyntheticBlankId && actualId.isEmpty()) && actualId != expectedId) {
            throw SheetException.ConcurrencyConflict(
                "Row $rowIndex ID changed ($expectedId -> $actualId)"
            )
        }

        val actualUpdatedAt = row.getOrNull(updatedAtColumnIndex).asString().trim()
        if (actualUpdatedAt != expectedUpdatedAt.trim()) {
            throw SheetException.ConcurrencyConflict(
                "Row $rowIndex was modified concurrently ($expectedUpdatedAt -> $actualUpdatedAt)"
            )
        }
    }
}
