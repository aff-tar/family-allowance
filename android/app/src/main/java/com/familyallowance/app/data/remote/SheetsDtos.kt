package com.familyallowance.app.data.remote

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

@Serializable
data class CreateSpreadsheetRequest(
    val properties: SpreadsheetPropertiesDto,
    val sheets: List<SheetCreateDto> = emptyList(),
)

@Serializable
data class SpreadsheetPropertiesDto(
    val title: String,
    val locale: String = "en_US",
    val timeZone: String = "Asia/Jerusalem",
)

@Serializable
data class SheetCreateDto(
    val properties: SheetPropertiesDto,
)

@Serializable
data class SheetPropertiesDto(
    val sheetId: Int? = null,
    val title: String,
    val gridProperties: GridPropertiesDto? = null,
)

@Serializable
data class GridPropertiesDto(
    val frozenRowCount: Int? = null,
)

@Serializable
data class SpreadsheetResponseDto(
    val spreadsheetId: String,
    val properties: SpreadsheetPropertiesDto? = null,
    val sheets: List<SheetMetadataDto> = emptyList(),
)

@Serializable
data class SheetMetadataDto(
    val properties: SheetPropertiesDto,
)

@Serializable
data class BatchUpdateSpreadsheetRequest(
    val requests: List<SpreadsheetBatchRequestDto>,
)

@Serializable
data class SpreadsheetBatchRequestDto(
    val addSheet: AddSheetRequestDto? = null,
    val updateSheetProperties: UpdateSheetPropertiesRequestDto? = null,
    val repeatCell: RepeatCellRequestDto? = null,
)

@Serializable
data class AddSheetRequestDto(
    val properties: SheetPropertiesDto,
)

@Serializable
data class UpdateSheetPropertiesRequestDto(
    val properties: SheetPropertiesDto,
    val fields: String,
)

@Serializable
data class RepeatCellRequestDto(
    val range: GridRangeDto,
    val cell: CellDataDto,
    val fields: String,
)

@Serializable
data class GridRangeDto(
    val sheetId: Int,
    val startRowIndex: Int,
    val endRowIndex: Int,
    val startColumnIndex: Int = 0,
    val endColumnIndex: Int = 14,
)

@Serializable
data class CellDataDto(
    val userEnteredFormat: CellFormatDto,
)

@Serializable
data class CellFormatDto(
    val textFormat: TextFormatDto,
)

@Serializable
data class TextFormatDto(
    val bold: Boolean = true,
)

@Serializable
data class ValueRangeDto(
    val range: String? = null,
    val majorDimension: String = "ROWS",
    val values: List<List<JsonElement>> = emptyList(),
)

@Serializable
data class BatchGetValuesResponseDto(
    val spreadsheetId: String? = null,
    val valueRanges: List<ValueRangeDto> = emptyList(),
)

@Serializable
data class BatchUpdateValuesRequestDto(
    val valueInputOption: String = "RAW",
    val data: List<ValueRangeDto>,
)

@Serializable
data class BatchClearValuesRequestDto(
    val ranges: List<String>,
)

@Serializable
data class AppendValuesResponseDto(
    val spreadsheetId: String? = null,
    val updates: UpdatedRangeInfoDto? = null,
)

@Serializable
data class UpdatedRangeInfoDto(
    val updatedRange: String? = null,
    val updatedRows: Int? = null,
)
