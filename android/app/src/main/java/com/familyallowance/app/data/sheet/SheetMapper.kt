package com.familyallowance.app.data.sheet

import com.familyallowance.app.domain.math.WeekDays
import com.familyallowance.app.domain.model.AllowanceTransaction
import com.familyallowance.app.domain.model.AvatarRecord
import com.familyallowance.app.domain.model.ChildMember
import com.familyallowance.app.domain.model.ChildStatus
import com.familyallowance.app.domain.model.FamilySettings
import com.familyallowance.app.domain.model.MemberStatus
import com.familyallowance.app.domain.model.ParentMember
import com.familyallowance.app.domain.model.SpendCategory
import com.familyallowance.app.domain.model.TransactionType
import com.familyallowance.app.domain.usecase.FormValidator
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

object SheetMapper {

    private val GOOGLE_SHEETS_EPOCH = LocalDate.of(1899, 12, 30)
    private val MONTH_KEY_PREFIX_REGEX = Regex("^\\d{4}-(0[1-9]|1[0-2])")
    private val MONTH_KEY_EXACT_REGEX = Regex("^\\d{4}-(0[1-9]|1[0-2])$")

    fun JsonElement?.asString(): String {
        if (this == null || this is JsonNull) return ""
        val prim = this as? JsonPrimitive ?: return ""
        return prim.contentOrNull.orEmpty()
    }

    fun JsonElement?.asBoolean(default: Boolean = false): Boolean {
        val prim = this as? JsonPrimitive ?: return default
        prim.booleanOrNull?.let { return it }
        val text = prim.contentOrNull?.trim()?.uppercase() ?: return default
        return when (text) {
            "TRUE", "1", "YES" -> true
            "FALSE", "0", "NO", "" -> false
            else -> default
        }
    }

    fun JsonElement?.asInt(default: Int = 0): Int {
        val prim = this as? JsonPrimitive ?: return default
        prim.doubleOrNull?.let { return it.toInt() }
        return prim.contentOrNull?.trim()?.toDoubleOrNull()?.toInt() ?: default
    }

    fun JsonElement?.asBigDecimalOrNull(): BigDecimal? {
        val prim = this as? JsonPrimitive ?: return null
        val raw = prim.contentOrNull ?: return null
        val normalized = FormValidator.normalizeNumericInput(raw)
        if (normalized.isEmpty()) return null
        return normalized.toBigDecimalOrNull()
    }

    fun parseSettings(rows: List<List<JsonElement>>): FamilySettings {
        val kv = mutableMapOf<String, String>()
        val rowIndices = mutableMapOf<String, Int>()
        val updatedAts = mutableMapOf<String, String>()

        for (i in 1 until rows.size) {
            val row = rows[i]
            val key = row.getOrNull(0).asString().trim()
            if (key.isEmpty()) continue
            kv[key] = row.getOrNull(1).asString().trim()
            rowIndices[key] = i + 1
            updatedAts[key] = row.getOrNull(2).asString().trim()
        }

        val initializedRaw = kv["initialized"]?.uppercase()
        return FamilySettings(
            schemaVersion = kv["schema_version"]?.toIntOrNull() ?: 1,
            currencyCode = kv["currency_code"]?.ifBlank { null } ?: "ILS",
            currencySymbol = kv["currency_symbol"]?.ifBlank { null } ?: "₪",
            timezone = kv["timezone"]?.ifBlank { null } ?: "Asia/Jerusalem",
            initialized = initializedRaw == "TRUE" || initializedRaw == "1" || initializedRaw == "YES",
            initializedBy = kv["initialized_by"].orEmpty(),
            initializedAt = kv["initialized_at"].orEmpty(),
            weeklyTriggerHour = kv["weekly_trigger_hour"]?.toIntOrNull() ?: 0,
            rowIndicesByKey = rowIndices,
            updatedAtByKey = updatedAts,
        )
    }

    fun parseParents(rows: List<List<JsonElement>>): List<ParentMember> {
        val list = mutableListOf<ParentMember>()
        for (i in 1 until rows.size) {
            val row = rows[i]
            val id = row.getOrNull(0).asString().trim()
            val email = row.getOrNull(2).asString().trim().lowercase()
            if (id.isEmpty() && email.isEmpty()) continue
            list.add(
                ParentMember(
                    parentId = id.ifEmpty { "parent_row_${i + 1}" },
                    name = row.getOrNull(1).asString().trim().ifEmpty { email.substringBefore("@") },
                    email = email,
                    isPrimary = row.getOrNull(3).asBoolean(false),
                    status = MemberStatus.fromWire(row.getOrNull(4).asString()),
                    createdAt = row.getOrNull(5).asString().trim(),
                    updatedAt = row.getOrNull(6).asString().trim(),
                    sheetRowIndex = i + 1,
                )
            )
        }
        return list
    }

    fun parseChildren(rows: List<List<JsonElement>>): List<ChildMember> {
        val list = mutableListOf<ChildMember>()
        for (i in 1 until rows.size) {
            val row = rows[i]
            val id = row.getOrNull(0).asString().trim()
            val name = row.getOrNull(1).asString().trim()
            if (id.isEmpty() && name.isEmpty()) continue
            list.add(
                ChildMember(
                    childId = id.ifEmpty { "child_row_${i + 1}" },
                    name = name.ifEmpty { id },
                    email = row.getOrNull(2).asString().trim().lowercase(),
                    weeklyAmount = (row.getOrNull(3).asBigDecimalOrNull() ?: BigDecimal.ZERO)
                        .setScale(2, RoundingMode.HALF_UP),
                    weeklyDay = WeekDays.normalizeIsoDay(row.getOrNull(4).asInt(7)),
                    weeklyEnabled = row.getOrNull(5).asBoolean(true),
                    hasAvatar = row.getOrNull(6).asBoolean(false),
                    status = ChildStatus.fromWire(row.getOrNull(7).asString()),
                    createdAt = row.getOrNull(8).asString().trim(),
                    updatedAt = row.getOrNull(9).asString().trim(),
                    sheetRowIndex = i + 1,
                )
            )
        }
        return list
    }

    fun parseAvatars(rows: List<List<JsonElement>>): Map<String, AvatarRecord> {
        val map = LinkedHashMap<String, AvatarRecord>()
        for (i in 1 until rows.size) {
            val row = rows[i]
            val childId = row.getOrNull(0).asString().trim()
            val base64 = row.getOrNull(2).asString().trim()
            if (childId.isEmpty() || base64.isEmpty()) continue
            map[childId] = AvatarRecord(
                childId = childId,
                mimeType = row.getOrNull(1).asString().trim().ifEmpty { "image/webp" },
                avatarBase64 = base64,
                updatedAt = row.getOrNull(3).asString().trim(),
                updatedBy = row.getOrNull(4).asString().trim(),
                sheetRowIndex = i + 1,
            )
        }
        return map
    }

    fun parseCategories(rows: List<List<JsonElement>>): List<SpendCategory> {
        val list = mutableListOf<SpendCategory>()
        for (i in 1 until rows.size) {
            val row = rows[i]
            val id = row.getOrNull(0).asString().trim()
            val code = row.getOrNull(1).asString().trim().lowercase()
            if (id.isEmpty() && code.isEmpty()) continue
            list.add(
                SpendCategory(
                    categoryId = id.ifEmpty { "cat_row_${i + 1}" },
                    code = code.ifEmpty { id },
                    labelEn = row.getOrNull(2).asString().trim().ifEmpty { code },
                    labelHe = row.getOrNull(3).asString().trim().ifEmpty { row.getOrNull(2).asString().trim() },
                    isActive = row.getOrNull(4).asBoolean(true),
                    sortOrder = row.getOrNull(5).asInt(i),
                    updatedAt = row.getOrNull(6).asString().trim(),
                    sheetRowIndex = i + 1,
                )
            )
        }
        return list.sortedBy { it.sortOrder }
    }

    /**
     * Parses Transactions rows with full resilience to manual Sheet edits:
     * - Missing tx_id -> deterministic synthetic ID (`manual_row_<rowIndex>`)
     * - Missing timestamp_iso -> handles Google Sheets serial date numbers too
     * - Missing month_key -> derived from timestamp_iso in family timezone
     * - Missing signed_amount -> derived from type + amount
     * - Missing is_deleted -> defaults to false
     */
    fun parseTransactions(
        rows: List<List<JsonElement>>,
        timezone: String,
        children: List<ChildMember> = emptyList(),
        categories: List<SpendCategory> = emptyList(),
    ): List<AllowanceTransaction> {
        val zoneId = runCatching { ZoneId.of(timezone) }.getOrElse { ZoneId.of("Asia/Jerusalem") }
        val childIdsExact = children.map { it.childId }.toSet()
        val childIdByName = buildMap<String, String> {
            // Prefer active children over archived children if names collide
            children
                .filter { it.name.isNotBlank() && it.status == ChildStatus.ARCHIVED }
                .forEach { put(it.name.trim().lowercase(), it.childId) }
            children
                .filter { it.name.isNotBlank() && it.status == ChildStatus.ACTIVE }
                .forEach { put(it.name.trim().lowercase(), it.childId) }
        }

        val categoryCodeByAlias = buildMap<String, String> {
            categories.forEach { cat ->
                val canonical = cat.code.trim().lowercase()
                if (canonical.isNotEmpty()) {
                    put(canonical, canonical)
                    if (cat.labelEn.isNotBlank()) put(cat.labelEn.trim().lowercase(), canonical)
                    if (cat.labelHe.isNotBlank()) put(cat.labelHe.trim().lowercase(), canonical)
                }
            }
        }

        val list = mutableListOf<AllowanceTransaction>()

        for (i in 1 until rows.size) {
            val row = rows[i]
            val rawChildRef = row.getOrNull(3).asString().trim()
            if (rawChildRef.isEmpty()) continue
            val childId = when {
                rawChildRef in childIdsExact -> rawChildRef
                else -> childIdByName[rawChildRef.lowercase()] ?: rawChildRef
            }

            val rawTxId = row.getOrNull(0).asString().trim()
            val isSyntheticId = rawTxId.isEmpty()
            val txId = if (isSyntheticId) "manual_row_${i + 1}" else rawTxId

            val rawTimestamp = normalizeTimestamp(row.getOrNull(1), zoneId)
            val rawMonthKey = row.getOrNull(2).asString().trim()
            val monthKey = if (MONTH_KEY_EXACT_REGEX.matches(rawMonthKey)) {
                rawMonthKey
            } else {
                deriveMonthKey(rawTimestamp, zoneId)
            }

            val type = TransactionType.fromWire(row.getOrNull(4).asString())
            val rawAmount = row.getOrNull(5).asBigDecimalOrNull()
            val rawSigned = row.getOrNull(6).asBigDecimalOrNull()

            val amount = (rawAmount ?: rawSigned?.abs() ?: BigDecimal.ZERO)
                .abs()
                .setScale(2, RoundingMode.HALF_UP)

            val rawSignedAmount = (rawSigned ?: if (type.isCredit) amount else amount.negate())
                .setScale(2, RoundingMode.HALF_UP)
            val signedAmount = if (type == TransactionType.SPEND && rawSignedAmount > BigDecimal.ZERO) {
                rawSignedAmount.negate()
            } else {
                rawSignedAmount
            }

            val rawCategory = row.getOrNull(7).asString().trim().lowercase()
            val categoryCode = if (type == TransactionType.SPEND && rawCategory.isNotEmpty()) {
                categoryCodeByAlias[rawCategory] ?: rawCategory
            } else {
                rawCategory
            }

            list.add(
                AllowanceTransaction(
                    txId = txId,
                    timestampIso = rawTimestamp,
                    monthKey = monthKey,
                    childId = childId,
                    type = type,
                    amount = amount,
                    signedAmount = signedAmount,
                    categoryCode = categoryCode,
                    description = row.getOrNull(8).asString().trim(),
                    actorEmail = row.getOrNull(9).asString().trim().lowercase(),
                    idempotencyKey = row.getOrNull(10).asString().trim(),
                    isDeleted = row.getOrNull(11).asBoolean(false),
                    updatedAt = row.getOrNull(12).asString().trim(),
                    updatedBy = row.getOrNull(13).asString().trim(),
                    sheetRowIndex = i + 1,
                    isSyntheticTxId = isSyntheticId,
                )
            )
        }
        return list
    }

    private fun normalizeTimestamp(element: JsonElement?, zoneId: ZoneId): String {
        val prim = element as? JsonPrimitive ?: return ""
        prim.doubleOrNull?.let { serial ->
            if (serial > 20000.0) {
                val wholeDays = serial.toLong()
                val fracDaySeconds = kotlin.math.round((serial - wholeDays) * 86400.0).toLong().coerceIn(0L, 86399L)
                val date = GOOGLE_SHEETS_EPOCH.plusDays(wholeDays)
                val zdt = date.atTime(LocalTime.ofSecondOfDay(fracDaySeconds)).atZone(zoneId)
                return zdt.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
            }
        }
        return prim.contentOrNull?.trim().orEmpty()
    }

    fun isValidIsoTimestamp(timestampIso: String): Boolean {
        val trimmed = timestampIso.trim()
        if (trimmed.isEmpty()) return false
        return runCatching { OffsetDateTime.parse(trimmed) }.isSuccess ||
            runCatching { ZonedDateTime.parse(trimmed) }.isSuccess ||
            runCatching { Instant.parse(trimmed) }.isSuccess
    }

    fun deriveMonthKey(timestampIso: String, zoneId: ZoneId): String {
        val trimmed = timestampIso.trim()
        if (MONTH_KEY_PREFIX_REGEX.containsMatchIn(trimmed)) {
            runCatching {
                return OffsetDateTime.parse(trimmed).atZoneSameInstant(zoneId).toLocalDate()
                    .toString().substring(0, 7)
            }
            runCatching {
                return ZonedDateTime.parse(trimmed).withZoneSameInstant(zoneId).toLocalDate()
                    .toString().substring(0, 7)
            }
            runCatching {
                return Instant.parse(trimmed).atZone(zoneId).toLocalDate()
                    .toString().substring(0, 7)
            }
            return trimmed.substring(0, 7)
        }
        return LocalDate.now(zoneId).toString().substring(0, 7)
    }

    fun toSettingRow(key: String, value: Any, updatedAt: String, updatedBy: String): List<JsonElement> =
        listOf(
            JsonPrimitive(key),
            toJsonPrimitive(value),
            JsonPrimitive(updatedAt),
            JsonPrimitive(updatedBy),
        )

    fun toParentRow(p: ParentMember): List<JsonElement> = listOf(
        JsonPrimitive(p.parentId),
        JsonPrimitive(p.name),
        JsonPrimitive(p.email.lowercase()),
        JsonPrimitive(p.isPrimary),
        JsonPrimitive(p.status.toWire()),
        JsonPrimitive(p.createdAt),
        JsonPrimitive(p.updatedAt),
    )

    fun toChildRow(c: ChildMember): List<JsonElement> = listOf(
        JsonPrimitive(c.childId),
        JsonPrimitive(c.name),
        JsonPrimitive(c.email.lowercase()),
        JsonPrimitive(c.weeklyAmount.setScale(2, RoundingMode.HALF_UP).toDouble()),
        JsonPrimitive(c.weeklyDay),
        JsonPrimitive(c.weeklyEnabled),
        JsonPrimitive(c.hasAvatar),
        JsonPrimitive(c.status.toWire()),
        JsonPrimitive(c.createdAt),
        JsonPrimitive(c.updatedAt),
    )

    fun toAvatarRow(a: AvatarRecord): List<JsonElement> = listOf(
        JsonPrimitive(a.childId),
        JsonPrimitive(a.mimeType),
        JsonPrimitive(a.avatarBase64),
        JsonPrimitive(a.updatedAt),
        JsonPrimitive(a.updatedBy),
    )

    fun toCategoryRow(c: SpendCategory): List<JsonElement> = listOf(
        JsonPrimitive(c.categoryId),
        JsonPrimitive(c.code),
        JsonPrimitive(c.labelEn),
        JsonPrimitive(c.labelHe),
        JsonPrimitive(c.isActive),
        JsonPrimitive(c.sortOrder),
        JsonPrimitive(c.updatedAt),
    )

    fun toTransactionRow(tx: AllowanceTransaction): List<JsonElement> = listOf(
        JsonPrimitive(tx.txId),
        JsonPrimitive(tx.timestampIso),
        JsonPrimitive(tx.monthKey),
        JsonPrimitive(tx.childId),
        JsonPrimitive(tx.type.name),
        JsonPrimitive(tx.amount.setScale(2, RoundingMode.HALF_UP).toDouble()),
        JsonPrimitive(tx.signedAmount.setScale(2, RoundingMode.HALF_UP).toDouble()),
        JsonPrimitive(tx.categoryCode),
        JsonPrimitive(tx.description),
        JsonPrimitive(tx.actorEmail),
        JsonPrimitive(tx.idempotencyKey),
        JsonPrimitive(tx.isDeleted),
        JsonPrimitive(tx.updatedAt),
        JsonPrimitive(tx.updatedBy),
    )

    private fun toJsonPrimitive(value: Any): JsonPrimitive = when (value) {
        is Boolean -> JsonPrimitive(value)
        is Number -> JsonPrimitive(value)
        else -> JsonPrimitive(value.toString())
    }
}
