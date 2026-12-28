package com.familyallowance.app.data.sheet

import com.familyallowance.app.data.remote.AddSheetRequestDto
import com.familyallowance.app.data.remote.BatchClearValuesRequestDto
import com.familyallowance.app.data.remote.BatchUpdateSpreadsheetRequest
import com.familyallowance.app.data.remote.BatchUpdateValuesRequestDto
import com.familyallowance.app.data.remote.CellDataDto
import com.familyallowance.app.data.remote.CellFormatDto
import com.familyallowance.app.data.remote.GridPropertiesDto
import com.familyallowance.app.data.remote.GridRangeDto
import com.familyallowance.app.data.remote.RepeatCellRequestDto
import com.familyallowance.app.data.remote.SheetPropertiesDto
import com.familyallowance.app.data.remote.SheetsApi
import com.familyallowance.app.data.remote.SpreadsheetBatchRequestDto
import com.familyallowance.app.data.remote.TextFormatDto
import com.familyallowance.app.data.remote.UpdateSheetPropertiesRequestDto
import com.familyallowance.app.data.remote.ValueRangeDto
import com.familyallowance.app.data.remote.executeSheetsCall
import com.familyallowance.app.domain.model.AllowanceTransaction
import com.familyallowance.app.domain.model.AvatarRecord
import com.familyallowance.app.domain.model.ChildMember
import com.familyallowance.app.domain.model.ChildStatus
import com.familyallowance.app.domain.model.MemberStatus
import com.familyallowance.app.domain.model.ParentMember
import com.familyallowance.app.domain.model.TransactionType
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import java.math.BigDecimal
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.UUID

data class WizardParentDraft(
    val name: String,
    val email: String,
    val isPrimary: Boolean,
)

data class WizardChildDraft(
    val name: String,
    val email: String,
    val initialBalance: BigDecimal,
    val weeklyAmount: BigDecimal,
    val weeklyDay: Int,
    val weeklyEnabled: Boolean,
    val avatarMimeType: String? = null,
    val avatarBase64: String? = null,
)

data class WizardInitInput(
    val currencyCode: String,
    val currencySymbol: String,
    val timezone: String,
    val weeklyTriggerHour: Int,
    val parents: List<WizardParentDraft>,
    val children: List<WizardChildDraft>,
)

class SheetInitializer(
    private val sheetsApi: SheetsApi,
) {
    suspend fun initialize(
        spreadsheetId: String,
        actorEmail: String,
        input: WizardInitInput,
    ) {
        val metadata = executeSheetsCall {
            sheetsApi.getSpreadsheetMetadata(spreadsheetId)
        }
        val existingByTitle = metadata.sheets.associate { it.properties.title to it.properties.sheetId }
        val addRequests = SheetSchema.ALL_TAB_NAMES
            .filter { it !in existingByTitle }
            .map { title ->
                SpreadsheetBatchRequestDto(
                    addSheet = AddSheetRequestDto(
                        properties = SheetPropertiesDto(
                            title = title,
                            gridProperties = GridPropertiesDto(frozenRowCount = 1),
                        )
                    )
                )
            }

        if (addRequests.isNotEmpty()) {
            executeSheetsCall {
                sheetsApi.batchUpdateSpreadsheet(
                    spreadsheetId,
                    BatchUpdateSpreadsheetRequest(addRequests),
                )
            }
        }

        // Re-fetch metadata to get sheetIds for header formatting & frozen rows
        val updatedMeta = executeSheetsCall {
            sheetsApi.getSpreadsheetMetadata(spreadsheetId)
        }
        val formatRequests = updatedMeta.sheets
            .filter { it.properties.title in SheetSchema.ALL_TAB_NAMES && it.properties.sheetId != null }
            .flatMap { sheet ->
                val sid = sheet.properties.sheetId!!
                listOf(
                    SpreadsheetBatchRequestDto(
                        updateSheetProperties = UpdateSheetPropertiesRequestDto(
                            properties = SheetPropertiesDto(
                                sheetId = sid,
                                title = sheet.properties.title,
                                gridProperties = GridPropertiesDto(frozenRowCount = 1),
                            ),
                            fields = "gridProperties.frozenRowCount",
                        )
                    ),
                    SpreadsheetBatchRequestDto(
                        repeatCell = RepeatCellRequestDto(
                            range = GridRangeDto(sheetId = sid, startRowIndex = 0, endRowIndex = 1, endColumnIndex = 14),
                            cell = CellDataDto(CellFormatDto(TextFormatDto(bold = true))),
                            fields = "userEnteredFormat.textFormat.bold",
                        )
                    ),
                )
            }

        if (formatRequests.isNotEmpty()) {
            executeSheetsCall {
                sheetsApi.batchUpdateSpreadsheet(
                    spreadsheetId,
                    BatchUpdateSpreadsheetRequest(formatRequests),
                )
            }
        }

        val zoneId = runCatching { ZoneId.of(input.timezone) }.getOrElse { ZoneId.of("Asia/Jerusalem") }
        val nowZdt = ZonedDateTime.now(zoneId)
        val nowIso = nowZdt.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
        val monthKey = nowZdt.toLocalDate().toString().substring(0, 7)

        val normalizedActor = actorEmail.trim().lowercase()
        val settingsRows = listOf(
            SheetSchema.SETTINGS_HEADERS.map { JsonPrimitive(it) },
            SheetMapper.toSettingRow("schema_version", 1, nowIso, normalizedActor),
            SheetMapper.toSettingRow("currency_code", input.currencyCode.uppercase(), nowIso, normalizedActor),
            SheetMapper.toSettingRow("currency_symbol", input.currencySymbol, nowIso, normalizedActor),
            SheetMapper.toSettingRow("timezone", zoneId.id, nowIso, normalizedActor),
            SheetMapper.toSettingRow("initialized", false, nowIso, normalizedActor),
            SheetMapper.toSettingRow("initialized_by", normalizedActor, nowIso, normalizedActor),
            SheetMapper.toSettingRow("initialized_at", nowIso, nowIso, normalizedActor),
            SheetMapper.toSettingRow("weekly_trigger_hour", input.weeklyTriggerHour, nowIso, normalizedActor),
        )

        val parentRows = mutableListOf<List<JsonElement>>(SheetSchema.PARENTS_HEADERS.map { JsonPrimitive(it) })
        input.parents.forEach { draft ->
            val parent = ParentMember(
                parentId = "p_${UUID.randomUUID().toString().take(8)}",
                name = draft.name.trim(),
                email = draft.email.trim().lowercase(),
                isPrimary = draft.isPrimary,
                status = MemberStatus.ACTIVE,
                createdAt = nowIso,
                updatedAt = nowIso,
            )
            parentRows.add(SheetMapper.toParentRow(parent))
        }

        val childRows = mutableListOf<List<JsonElement>>(SheetSchema.CHILDREN_HEADERS.map { JsonPrimitive(it) })
        val avatarRows = mutableListOf<List<JsonElement>>(SheetSchema.AVATARS_HEADERS.map { JsonPrimitive(it) })
        val txRows = mutableListOf<List<JsonElement>>(SheetSchema.TRANSACTIONS_HEADERS.map { JsonPrimitive(it) })

        input.children.forEach { draft ->
            val childId = "c_${UUID.randomUUID().toString().take(8)}"
            val hasAvatar = !draft.avatarBase64.isNullOrBlank()
            val child = ChildMember(
                childId = childId,
                name = draft.name.trim(),
                email = draft.email.trim().lowercase(),
                weeklyAmount = draft.weeklyAmount,
                weeklyDay = draft.weeklyDay,
                weeklyEnabled = draft.weeklyEnabled,
                hasAvatar = hasAvatar,
                status = ChildStatus.ACTIVE,
                createdAt = nowIso,
                updatedAt = nowIso,
            )
            childRows.add(SheetMapper.toChildRow(child))

            if (hasAvatar) {
                avatarRows.add(
                    SheetMapper.toAvatarRow(
                        AvatarRecord(
                            childId = childId,
                            mimeType = draft.avatarMimeType ?: "image/webp",
                            avatarBase64 = draft.avatarBase64!!,
                            updatedAt = nowIso,
                            updatedBy = normalizedActor,
                        )
                    )
                )
            }

            if (draft.initialBalance > BigDecimal.ZERO) {
                val tx = AllowanceTransaction(
                    txId = UUID.randomUUID().toString(),
                    timestampIso = nowIso,
                    monthKey = monthKey,
                    childId = childId,
                    type = TransactionType.INITIAL,
                    amount = draft.initialBalance,
                    signedAmount = draft.initialBalance,
                    categoryCode = "",
                    description = "Initial balance",
                    actorEmail = normalizedActor,
                    idempotencyKey = "INITIAL:$childId",
                    isDeleted = false,
                    updatedAt = nowIso,
                    updatedBy = normalizedActor,
                )
                txRows.add(SheetMapper.toTransactionRow(tx))
            }
        }

        val categoryRows = mutableListOf<List<JsonElement>>(SheetSchema.CATEGORIES_HEADERS.map { JsonPrimitive(it) })
        SheetSchema.defaultCategories(nowIso).forEach { cat ->
            categoryRows.add(SheetMapper.toCategoryRow(cat))
        }

        // Clear all tabs first so retrying after a partial failure leaves no stale rows
        val clearRanges = SheetSchema.DATA_READ_RANGES + listOf(
            "${SheetSchema.TAB_SUMMARY}!A1:E51",
            "${SheetSchema.TAB_QUICK_ENTRY}!A1:E50",
        )
        executeSheetsCall {
            sheetsApi.batchClearValues(
                spreadsheetId,
                BatchClearValuesRequestDto(ranges = clearRanges),
            )
        }

        executeSheetsCall {
            sheetsApi.batchUpdateValues(
                spreadsheetId,
                BatchUpdateValuesRequestDto(
                    valueInputOption = "RAW",
                    data = listOf(
                        ValueRangeDto(range = "${SheetSchema.TAB_SETTINGS}!A1", values = settingsRows),
                        ValueRangeDto(range = "${SheetSchema.TAB_PARENTS}!A1", values = parentRows),
                        ValueRangeDto(range = "${SheetSchema.TAB_CHILDREN}!A1", values = childRows),
                        ValueRangeDto(range = "${SheetSchema.TAB_AVATARS}!A1", values = avatarRows),
                        ValueRangeDto(range = "${SheetSchema.TAB_CATEGORIES}!A1", values = categoryRows),
                        ValueRangeDto(range = "${SheetSchema.TAB_TRANSACTIONS}!A1", values = txRows),
                    ),
                ),
            )
        }

        // Summary and QuickEntry tabs use USER_ENTERED for Google Sheets formulas
        val summaryRows = SheetSchema.buildSummaryFormulaRows().map { row ->
            row.map { JsonPrimitive(it) }
        }
        val quickEntryRows = SheetSchema.buildQuickEntryRows().map { row ->
            row.map { JsonPrimitive(it) }
        }
        executeSheetsCall {
            sheetsApi.batchUpdateValues(
                spreadsheetId,
                BatchUpdateValuesRequestDto(
                    valueInputOption = "USER_ENTERED",
                    data = listOf(
                        ValueRangeDto(range = "${SheetSchema.TAB_SUMMARY}!A1", values = summaryRows),
                        ValueRangeDto(range = "${SheetSchema.TAB_QUICK_ENTRY}!A1", values = quickEntryRows),
                    ),
                ),
            )
        }

        // Flip initialized = TRUE only after all data tabs AND Summary formulas succeed
        executeSheetsCall {
            sheetsApi.updateRangeValues(
                spreadsheetId = spreadsheetId,
                range = "${SheetSchema.TAB_SETTINGS}!A6:D6",
                body = ValueRangeDto(
                    values = listOf(SheetMapper.toSettingRow("initialized", true, nowIso, normalizedActor))
                ),
            )
        }
    }
}
