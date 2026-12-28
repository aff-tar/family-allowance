package com.familyallowance.app.data.local

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import com.familyallowance.app.domain.usecase.FormValidator
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class FamilyConfigFile(
    val version: Int = 1,
    val spreadsheetId: String,
    val label: String = "Family Allowance",
)

object FamilyConfigPort {

    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
    }

    fun buildQrPayload(spreadsheetId: String, label: String = "Family Allowance"): String =
        Uri.Builder()
            .scheme("familyallowance")
            .authority("link")
            .appendQueryParameter("sheetId", spreadsheetId.trim())
            .appendQueryParameter("label", label)
            .build()
            .toString()

    fun exportConfigJson(spreadsheetId: String, label: String = "Family Allowance"): String =
        json.encodeToString(FamilyConfigFile(spreadsheetId = spreadsheetId.trim(), label = label))

    fun parseConfigJson(rawJson: String): String? {
        val parsed = runCatching { json.decodeFromString<FamilyConfigFile>(rawJson) }.getOrNull()
            ?: return null
        return FormValidator.extractSpreadsheetId(parsed.spreadsheetId)
    }

    fun generateQrBitmap(payload: String, sizePx: Int = 512): Bitmap {
        val hints = mapOf(EncodeHintType.MARGIN to 1)
        val matrix = QRCodeWriter().encode(payload, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
        val pixels = IntArray(sizePx * sizePx)
        for (y in 0 until sizePx) {
            val offset = y * sizePx
            for (x in 0 until sizePx) {
                pixels[offset + x] = if (matrix.get(x, y)) Color.BLACK else Color.WHITE
            }
        }
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.RGB_565)
        bitmap.setPixels(pixels, 0, sizePx, 0, 0, sizePx, sizePx)
        return bitmap
    }
}
