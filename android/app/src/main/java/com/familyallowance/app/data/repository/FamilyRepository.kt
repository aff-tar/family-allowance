package com.familyallowance.app.data.repository

import com.familyallowance.app.data.remote.BatchUpdateValuesRequestDto
import com.familyallowance.app.data.remote.CreateSpreadsheetRequest
import com.familyallowance.app.data.remote.GridPropertiesDto
import com.familyallowance.app.data.remote.SheetCreateDto
import com.familyallowance.app.data.remote.SheetPropertiesDto
import com.familyallowance.app.data.remote.SheetsApi
import com.familyallowance.app.data.remote.SpreadsheetPropertiesDto
import com.familyallowance.app.data.remote.ValueRangeDto
import com.familyallowance.app.data.remote.executeSheetsCall
import com.familyallowance.app.data.sheet.OptimisticLockGuard
import com.familyallowance.app.data.sheet.SheetInitializer
import com.familyallowance.app.data.sheet.SheetMapper
import com.familyallowance.app.data.sheet.SheetSchema
import com.familyallowance.app.data.sheet.WizardInitInput
import com.familyallowance.app.domain.math.BalanceCalculator
import com.familyallowance.app.domain.model.AllowanceTransaction
import com.familyallowance.app.domain.model.AvatarRecord
import com.familyallowance.app.domain.model.ChildMember
import com.familyallowance.app.domain.model.ChildStatus
import com.familyallowance.app.domain.model.FamilySnapshot
import com.familyallowance.app.domain.model.MemberStatus
import com.familyallowance.app.domain.model.ParentMember
import com.familyallowance.app.domain.model.SheetException
import com.familyallowance.app.domain.model.SpendCategory
import com.familyallowance.app.domain.model.TransactionType
import com.familyallowance.app.domain.model.UserRole
import com.familyallowance.app.domain.usecase.AvatarCompressor
import com.familyallowance.app.domain.usecase.FormValidator
import com.familyallowance.app.domain.usecase.RoleResolver
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.UUID

class FamilyRepository(
    private val sheetsApi: SheetsApi,
) {
    private val lockGuard = OptimisticLockGuard(sheetsApi)
    private val initializer = SheetInitializer(sheetsApi)

    suspend fun createNewSpreadsheet(title: String = "Family Allowance"): String {
        val req = CreateSpreadsheetRequest(
            properties = SpreadsheetPropertiesDto(title = title.ifBlank { "Family Allowance" }),
            sheets = SheetSchema.ALL_TAB_NAMES.map { tab ->
                SheetCreateDto(
                    properties = SheetPropertiesDto(
                        title = tab,
                        gridProperties = GridPropertiesDto(frozenRowCount = 1),
                    )
                )
            },
        )
        val created = executeSheetsCall { sheetsApi.createSpreadsheet(req) }
        return created.spreadsheetId
    }

    suspend fun loadFamilySnapshot(
        spreadsheetId: String,
        signedInEmail: String,
    ): FamilySnapshot {
        val metadata = executeSheetsCall {
            sheetsApi.getSpreadsheetMetadata(spreadsheetId)
        }
        val tabTitles = metadata.sheets.map { it.properties.title }.toSet()
        if (SheetSchema.TAB_SETTINGS !in tabTitles || SheetSchema.TAB_PARENTS !in tabTitles) {
            throw SheetException.UninitializedSheet()
        }

        val batch = executeSheetsCall {
            sheetsApi.batchGetValues(
                spreadsheetId = spreadsheetId,
                ranges = SheetSchema.DATA_READ_RANGES,
            )
        }

        val ranges = batch.valueRanges
        val settings = SheetMapper.parseSettings(ranges.getOrNull(0)?.values.orEmpty())
        if (!settings.initialized) {
            throw SheetException.UninitializedSheet()
        }

        val parents = SheetMapper.parseParents(ranges.getOrNull(1)?.values.orEmpty())
        val children = SheetMapper.parseChildren(ranges.getOrNull(2)?.values.orEmpty())
        val avatars = SheetMapper.parseAvatars(ranges.getOrNull(3)?.values.orEmpty())
        val categories = SheetMapper.parseCategories(ranges.getOrNull(4)?.values.orEmpty())
        val transactions = SheetMapper.parseTransactions(
            rows = ranges.getOrNull(5)?.values.orEmpty(),
            timezone = settings.timezone,
            children = children,
            categories = categories,
        )

        val role = RoleResolver.resolve(signedInEmail, parents, children)
        val balances = BalanceCalculator.computeBalancesByChildId(
            childIds = children.map { it.childId },
            transactions = transactions,
        )

        val fullSnapshot = FamilySnapshot(
            spreadsheetId = spreadsheetId,
            settings = settings,
            parents = parents,
            children = children,
            avatarsByChildId = avatars,
            categories = categories,
            transactions = transactions,
            balancesByChildId = balances,
            role = role,
        )
        return RoleResolver.scopeSnapshotForRole(fullSnapshot, role)
    }

    suspend fun initializeSpreadsheet(
        spreadsheetId: String,
        actorEmail: String,
        input: WizardInitInput,
    ) {
        initializer.initialize(spreadsheetId, actorEmail, input)
    }

    private fun requireParent(snapshot: FamilySnapshot) {
        if (snapshot.role !is UserRole.Parent) {
            throw SheetException.ReadOnlyChild()
        }
    }

    private fun nowIso(timezone: String): String {
        val zoneId = runCatching { ZoneId.of(timezone) }.getOrElse { ZoneId.of("Asia/Jerusalem") }
        return ZonedDateTime.now(zoneId).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
    }

    suspend fun addDeposit(
        snapshot: FamilySnapshot,
        actorEmail: String,
        childId: String,
        amount: BigDecimal,
        description: String,
        timestampIso: String? = null,
    ) {
        requireParent(snapshot)
        if (amount <= BigDecimal.ZERO) throw SheetException.Validation("Amount must be positive")
        val tz = snapshot.settings.timezone
        val zoneId = runCatching { ZoneId.of(tz) }.getOrElse { ZoneId.of("Asia/Jerusalem") }
        val ts = timestampIso?.takeIf { it.isNotBlank() } ?: nowIso(tz)
        val monthKey = SheetMapper.deriveMonthKey(ts, zoneId)
        val scaled = amount.setScale(2, RoundingMode.HALF_UP)

        val tx = AllowanceTransaction(
            txId = UUID.randomUUID().toString(),
            timestampIso = ts,
            monthKey = monthKey,
            childId = childId,
            type = TransactionType.DEPOSIT,
            amount = scaled,
            signedAmount = scaled,
            categoryCode = "",
            description = description.trim(),
            actorEmail = actorEmail.lowercase(),
            idempotencyKey = "",
            isDeleted = false,
            updatedAt = ts,
            updatedBy = actorEmail.lowercase(),
        )
        executeSheetsCall {
            sheetsApi.appendValues(
                spreadsheetId = snapshot.spreadsheetId,
                range = "${SheetSchema.TAB_TRANSACTIONS}!A:N",
                body = ValueRangeDto(values = listOf(SheetMapper.toTransactionRow(tx))),
            )
        }
    }

    suspend fun addSpend(
        snapshot: FamilySnapshot,
        actorEmail: String,
        childId: String,
        amount: BigDecimal,
        categoryCode: String,
        description: String,
        timestampIso: String? = null,
    ) {
        requireParent(snapshot)
        if (amount <= BigDecimal.ZERO) throw SheetException.Validation("Amount must be positive")
        val tz = snapshot.settings.timezone
        val zoneId = runCatching { ZoneId.of(tz) }.getOrElse { ZoneId.of("Asia/Jerusalem") }
        val ts = timestampIso?.takeIf { it.isNotBlank() } ?: nowIso(tz)
        val monthKey = SheetMapper.deriveMonthKey(ts, zoneId)
        val scaled = amount.setScale(2, RoundingMode.HALF_UP)

        val tx = AllowanceTransaction(
            txId = UUID.randomUUID().toString(),
            timestampIso = ts,
            monthKey = monthKey,
            childId = childId,
            type = TransactionType.SPEND,
            amount = scaled,
            signedAmount = scaled.negate(),
            categoryCode = categoryCode.trim().lowercase().ifBlank { "custom" },
            description = description.trim(),
            actorEmail = actorEmail.lowercase(),
            idempotencyKey = "",
            isDeleted = false,
            updatedAt = ts,
            updatedBy = actorEmail.lowercase(),
        )
        executeSheetsCall {
            sheetsApi.appendValues(
                spreadsheetId = snapshot.spreadsheetId,
                range = "${SheetSchema.TAB_TRANSACTIONS}!A:N",
                body = ValueRangeDto(values = listOf(SheetMapper.toTransactionRow(tx))),
            )
        }
    }

    suspend fun updateTransaction(
        snapshot: FamilySnapshot,
        actorEmail: String,
        original: AllowanceTransaction,
        newAmount: BigDecimal,
        newCategoryCode: String,
        newDescription: String,
        newTimestampIso: String,
    ) {
        requireParent(snapshot)
        if (newAmount <= BigDecimal.ZERO) throw SheetException.Validation("Amount must be positive")

        lockGuard.verifyRowUnchanged(
            spreadsheetId = snapshot.spreadsheetId,
            tabName = SheetSchema.TAB_TRANSACTIONS,
            rowIndex = original.sheetRowIndex,
            expectedId = original.txId,
            expectedUpdatedAt = original.updatedAt,
            updatedAtColumnIndex = 12,
            allowSyntheticBlankId = original.isSyntheticTxId,
        )

        val tz = snapshot.settings.timezone
        val zoneId = runCatching { ZoneId.of(tz) }.getOrElse { ZoneId.of("Asia/Jerusalem") }
        val ts = newTimestampIso.trim().ifBlank { original.timestampIso }
        if (!SheetMapper.isValidIsoTimestamp(ts)) {
            throw SheetException.Validation("Invalid ISO-8601 timestamp format")
        }
        val monthKey = SheetMapper.deriveMonthKey(ts, zoneId)
        val scaled = newAmount.setScale(2, RoundingMode.HALF_UP)
        val signed = if (original.type.isCredit) scaled else scaled.negate()
        val now = nowIso(tz)

        val updated = original.copy(
            txId = if (original.isSyntheticTxId) UUID.randomUUID().toString() else original.txId,
            timestampIso = ts,
            monthKey = monthKey,
            amount = scaled,
            signedAmount = signed,
            categoryCode = if (original.type == TransactionType.SPEND) {
                newCategoryCode.trim().lowercase().ifBlank { "custom" }
            } else {
                ""
            },
            description = newDescription.trim(),
            updatedAt = now,
            updatedBy = actorEmail.lowercase(),
        )
        val range = "${SheetSchema.TAB_TRANSACTIONS}!A${original.sheetRowIndex}:N${original.sheetRowIndex}"
        executeSheetsCall {
            sheetsApi.updateRangeValues(
                spreadsheetId = snapshot.spreadsheetId,
                range = range,
                body = ValueRangeDto(values = listOf(SheetMapper.toTransactionRow(updated))),
            )
        }
    }

    suspend fun softDeleteTransaction(
        snapshot: FamilySnapshot,
        actorEmail: String,
        original: AllowanceTransaction,
    ) {
        requireParent(snapshot)
        lockGuard.verifyRowUnchanged(
            spreadsheetId = snapshot.spreadsheetId,
            tabName = SheetSchema.TAB_TRANSACTIONS,
            rowIndex = original.sheetRowIndex,
            expectedId = original.txId,
            expectedUpdatedAt = original.updatedAt,
            updatedAtColumnIndex = 12,
            allowSyntheticBlankId = original.isSyntheticTxId,
        )
        val now = nowIso(snapshot.settings.timezone)
        val updated = original.copy(
            txId = if (original.isSyntheticTxId) UUID.randomUUID().toString() else original.txId,
            isDeleted = true,
            updatedAt = now,
            updatedBy = actorEmail.lowercase(),
        )
        val range = "${SheetSchema.TAB_TRANSACTIONS}!A${original.sheetRowIndex}:N${original.sheetRowIndex}"
        executeSheetsCall {
            sheetsApi.updateRangeValues(
                spreadsheetId = snapshot.spreadsheetId,
                range = range,
                body = ValueRangeDto(values = listOf(SheetMapper.toTransactionRow(updated))),
            )
        }
    }

    suspend fun addParent(
        snapshot: FamilySnapshot,
        name: String,
        email: String,
    ) {
        requireParent(snapshot)
        if (!FormValidator.isValidEmail(email)) {
            throw SheetException.Validation("Invalid email address")
        }
        if (FormValidator.hasDuplicateActiveParentEmail(email, snapshot.parents)) {
            throw SheetException.Validation("Parent email already exists")
        }
        val now = nowIso(snapshot.settings.timezone)
        val parent = ParentMember(
            parentId = "p_${UUID.randomUUID().toString().take(8)}",
            name = name.trim().ifBlank { email.substringBefore("@") },
            email = email.trim().lowercase(),
            isPrimary = false,
            status = MemberStatus.ACTIVE,
            createdAt = now,
            updatedAt = now,
        )
        executeSheetsCall {
            sheetsApi.appendValues(
                spreadsheetId = snapshot.spreadsheetId,
                range = "${SheetSchema.TAB_PARENTS}!A:G",
                body = ValueRangeDto(values = listOf(SheetMapper.toParentRow(parent))),
            )
        }
    }

    suspend fun deactivateParent(
        snapshot: FamilySnapshot,
        target: ParentMember,
    ) {
        requireParent(snapshot)
        if (!FormValidator.canDeactivateParent(target.parentId, snapshot.parents)) {
            throw SheetException.Validation("Cannot remove the last active parent")
        }
        lockGuard.verifyRowUnchanged(
            spreadsheetId = snapshot.spreadsheetId,
            tabName = SheetSchema.TAB_PARENTS,
            rowIndex = target.sheetRowIndex,
            expectedId = target.parentId,
            expectedUpdatedAt = target.updatedAt,
            updatedAtColumnIndex = 6,
        )
        val now = nowIso(snapshot.settings.timezone)
        val updated = target.copy(status = MemberStatus.INACTIVE, updatedAt = now)
        val range = "${SheetSchema.TAB_PARENTS}!A${target.sheetRowIndex}:G${target.sheetRowIndex}"
        executeSheetsCall {
            sheetsApi.updateRangeValues(
                spreadsheetId = snapshot.spreadsheetId,
                range = range,
                body = ValueRangeDto(values = listOf(SheetMapper.toParentRow(updated))),
            )
        }
    }

    suspend fun addChild(
        snapshot: FamilySnapshot,
        actorEmail: String,
        name: String,
        email: String,
        weeklyAmount: BigDecimal,
        weeklyDay: Int,
        weeklyEnabled: Boolean,
        avatarBase64: String? = null,
    ) {
        requireParent(snapshot)
        if (name.isBlank()) throw SheetException.Validation("Child name is required")
        if (email.isNotBlank() && !FormValidator.isValidEmail(email)) {
            throw SheetException.Validation("Invalid child email")
        }
        if (FormValidator.hasDuplicateActiveChildEmail(email, snapshot.children)) {
            throw SheetException.Validation("Another active child already uses this email")
        }
        if (avatarBase64 != null && avatarBase64.length >= AvatarCompressor.MAX_BASE64_CHARS) {
            throw SheetException.Validation("Avatar exceeds maximum size")
        }

        val now = nowIso(snapshot.settings.timezone)
        val childId = "c_${UUID.randomUUID().toString().take(8)}"
        val hasAvatar = !avatarBase64.isNullOrBlank()
        val child = ChildMember(
            childId = childId,
            name = name.trim(),
            email = email.trim().lowercase(),
            weeklyAmount = weeklyAmount.setScale(2, RoundingMode.HALF_UP),
            weeklyDay = weeklyDay,
            weeklyEnabled = weeklyEnabled,
            hasAvatar = hasAvatar,
            status = ChildStatus.ACTIVE,
            createdAt = now,
            updatedAt = now,
        )
        executeSheetsCall {
            sheetsApi.appendValues(
                spreadsheetId = snapshot.spreadsheetId,
                range = "${SheetSchema.TAB_CHILDREN}!A:J",
                body = ValueRangeDto(values = listOf(SheetMapper.toChildRow(child))),
            )
        }
        if (hasAvatar) {
            val avatar = AvatarRecord(
                childId = childId,
                mimeType = AvatarCompressor.MIME_WEBP,
                avatarBase64 = avatarBase64!!,
                updatedAt = now,
                updatedBy = actorEmail.lowercase(),
            )
            executeSheetsCall {
                sheetsApi.appendValues(
                    spreadsheetId = snapshot.spreadsheetId,
                    range = "${SheetSchema.TAB_AVATARS}!A:E",
                    body = ValueRangeDto(values = listOf(SheetMapper.toAvatarRow(avatar))),
                )
            }
        }
    }

    suspend fun updateChild(
        snapshot: FamilySnapshot,
        original: ChildMember,
        name: String,
        email: String,
        weeklyAmount: BigDecimal,
        weeklyDay: Int,
        weeklyEnabled: Boolean,
    ) {
        requireParent(snapshot)
        if (name.isBlank()) throw SheetException.Validation("Child name is required")
        if (email.isNotBlank() && !FormValidator.isValidEmail(email)) {
            throw SheetException.Validation("Invalid child email")
        }
        if (FormValidator.hasDuplicateActiveChildEmail(email, snapshot.children, excludeChildId = original.childId)) {
            throw SheetException.Validation("Another active child already uses this email")
        }
        lockGuard.verifyRowUnchanged(
            spreadsheetId = snapshot.spreadsheetId,
            tabName = SheetSchema.TAB_CHILDREN,
            rowIndex = original.sheetRowIndex,
            expectedId = original.childId,
            expectedUpdatedAt = original.updatedAt,
            updatedAtColumnIndex = 9,
        )
        val now = nowIso(snapshot.settings.timezone)
        val updated = original.copy(
            name = name.trim(),
            email = email.trim().lowercase(),
            weeklyAmount = weeklyAmount.setScale(2, RoundingMode.HALF_UP),
            weeklyDay = weeklyDay,
            weeklyEnabled = weeklyEnabled,
            updatedAt = now,
        )
        val range = "${SheetSchema.TAB_CHILDREN}!A${original.sheetRowIndex}:J${original.sheetRowIndex}"
        executeSheetsCall {
            sheetsApi.updateRangeValues(
                spreadsheetId = snapshot.spreadsheetId,
                range = range,
                body = ValueRangeDto(values = listOf(SheetMapper.toChildRow(updated))),
            )
        }
    }

    suspend fun setChildArchived(
        snapshot: FamilySnapshot,
        original: ChildMember,
        archived: Boolean,
    ) {
        requireParent(snapshot)
        lockGuard.verifyRowUnchanged(
            spreadsheetId = snapshot.spreadsheetId,
            tabName = SheetSchema.TAB_CHILDREN,
            rowIndex = original.sheetRowIndex,
            expectedId = original.childId,
            expectedUpdatedAt = original.updatedAt,
            updatedAtColumnIndex = 9,
        )
        val now = nowIso(snapshot.settings.timezone)
        val updated = original.copy(
            status = if (archived) ChildStatus.ARCHIVED else ChildStatus.ACTIVE,
            updatedAt = now,
        )
        val range = "${SheetSchema.TAB_CHILDREN}!A${original.sheetRowIndex}:J${original.sheetRowIndex}"
        executeSheetsCall {
            sheetsApi.updateRangeValues(
                spreadsheetId = snapshot.spreadsheetId,
                range = range,
                body = ValueRangeDto(values = listOf(SheetMapper.toChildRow(updated))),
            )
        }
    }

    suspend fun updateChildAvatar(
        snapshot: FamilySnapshot,
        actorEmail: String,
        child: ChildMember,
        avatarBase64: String,
    ) {
        requireParent(snapshot)
        if (avatarBase64.length >= AvatarCompressor.MAX_BASE64_CHARS) {
            throw SheetException.Validation("Avatar exceeds 45,000 character limit")
        }
        val now = nowIso(snapshot.settings.timezone)
        val existingAvatar = snapshot.avatarsByChildId[child.childId]
        val newRecord = AvatarRecord(
            childId = child.childId,
            mimeType = AvatarCompressor.MIME_WEBP,
            avatarBase64 = avatarBase64,
            updatedAt = now,
            updatedBy = actorEmail.lowercase(),
        )

        // Verify optimistic lock on Children BEFORE mutating Avatars so conflicts leave no orphaned avatar row
        if (!child.hasAvatar) {
            lockGuard.verifyRowUnchanged(
                spreadsheetId = snapshot.spreadsheetId,
                tabName = SheetSchema.TAB_CHILDREN,
                rowIndex = child.sheetRowIndex,
                expectedId = child.childId,
                expectedUpdatedAt = child.updatedAt,
                updatedAtColumnIndex = 9,
            )
        }

        if (existingAvatar != null && existingAvatar.sheetRowIndex >= 2) {
            lockGuard.verifyRowUnchanged(
                spreadsheetId = snapshot.spreadsheetId,
                tabName = SheetSchema.TAB_AVATARS,
                rowIndex = existingAvatar.sheetRowIndex,
                expectedId = existingAvatar.childId,
                expectedUpdatedAt = existingAvatar.updatedAt,
                updatedAtColumnIndex = 3,
            )
            val range = "${SheetSchema.TAB_AVATARS}!A${existingAvatar.sheetRowIndex}:E${existingAvatar.sheetRowIndex}"
            executeSheetsCall {
                sheetsApi.updateRangeValues(
                    spreadsheetId = snapshot.spreadsheetId,
                    range = range,
                    body = ValueRangeDto(values = listOf(SheetMapper.toAvatarRow(newRecord))),
                )
            }
        } else {
            executeSheetsCall {
                sheetsApi.appendValues(
                    spreadsheetId = snapshot.spreadsheetId,
                    range = "${SheetSchema.TAB_AVATARS}!A:E",
                    body = ValueRangeDto(values = listOf(SheetMapper.toAvatarRow(newRecord))),
                )
            }
        }

        if (!child.hasAvatar) {
            val updatedChild = child.copy(hasAvatar = true, updatedAt = now)
            val childRange = "${SheetSchema.TAB_CHILDREN}!A${child.sheetRowIndex}:J${child.sheetRowIndex}"
            executeSheetsCall {
                sheetsApi.updateRangeValues(
                    spreadsheetId = snapshot.spreadsheetId,
                    range = childRange,
                    body = ValueRangeDto(values = listOf(SheetMapper.toChildRow(updatedChild))),
                )
            }
        }
    }

    suspend fun addCategory(
        snapshot: FamilySnapshot,
        labelEn: String,
        labelHe: String,
    ) {
        requireParent(snapshot)
        if (labelEn.isBlank()) throw SheetException.Validation("Category name is required")
        val now = nowIso(snapshot.settings.timezone)
        val baseCode = labelEn.trim().lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_')
            .ifBlank { "cat_${UUID.randomUUID().toString().take(4)}" }
        val uniqueCode = if (snapshot.categories.any { it.code == baseCode }) {
            "${baseCode}_${UUID.randomUUID().toString().take(4)}"
        } else {
            baseCode
        }
        val nextSort = (snapshot.categories.maxOfOrNull { it.sortOrder } ?: 0) + 1
        val cat = SpendCategory(
            categoryId = "cat_${UUID.randomUUID().toString().take(8)}",
            code = uniqueCode,
            labelEn = labelEn.trim(),
            labelHe = labelHe.trim().ifBlank { labelEn.trim() },
            isActive = true,
            sortOrder = nextSort,
            updatedAt = now,
        )
        executeSheetsCall {
            sheetsApi.appendValues(
                spreadsheetId = snapshot.spreadsheetId,
                range = "${SheetSchema.TAB_CATEGORIES}!A:G",
                body = ValueRangeDto(values = listOf(SheetMapper.toCategoryRow(cat))),
            )
        }
    }

    suspend fun updateCategory(
        snapshot: FamilySnapshot,
        original: SpendCategory,
        labelEn: String,
        labelHe: String,
        isActive: Boolean,
        sortOrder: Int,
    ) {
        requireParent(snapshot)
        lockGuard.verifyRowUnchanged(
            spreadsheetId = snapshot.spreadsheetId,
            tabName = SheetSchema.TAB_CATEGORIES,
            rowIndex = original.sheetRowIndex,
            expectedId = original.categoryId,
            expectedUpdatedAt = original.updatedAt,
            updatedAtColumnIndex = 6,
        )
        val now = nowIso(snapshot.settings.timezone)
        val updated = original.copy(
            labelEn = labelEn.trim().ifBlank { original.labelEn },
            labelHe = labelHe.trim().ifBlank { original.labelHe },
            isActive = isActive,
            sortOrder = sortOrder,
            updatedAt = now,
        )
        val range = "${SheetSchema.TAB_CATEGORIES}!A${original.sheetRowIndex}:G${original.sheetRowIndex}"
        executeSheetsCall {
            sheetsApi.updateRangeValues(
                spreadsheetId = snapshot.spreadsheetId,
                range = range,
                body = ValueRangeDto(values = listOf(SheetMapper.toCategoryRow(updated))),
            )
        }
    }

    suspend fun swapCategoryOrder(
        snapshot: FamilySnapshot,
        first: SpendCategory,
        second: SpendCategory,
    ) {
        requireParent(snapshot)
        lockGuard.verifyRowUnchanged(
            spreadsheetId = snapshot.spreadsheetId,
            tabName = SheetSchema.TAB_CATEGORIES,
            rowIndex = first.sheetRowIndex,
            expectedId = first.categoryId,
            expectedUpdatedAt = first.updatedAt,
            updatedAtColumnIndex = 6,
        )
        lockGuard.verifyRowUnchanged(
            spreadsheetId = snapshot.spreadsheetId,
            tabName = SheetSchema.TAB_CATEGORIES,
            rowIndex = second.sheetRowIndex,
            expectedId = second.categoryId,
            expectedUpdatedAt = second.updatedAt,
            updatedAtColumnIndex = 6,
        )
        val now = nowIso(snapshot.settings.timezone)
        val (newFirstOrder, newSecondOrder) = if (first.sortOrder == second.sortOrder) {
            val minOrder = minOf(first.sheetRowIndex, second.sheetRowIndex)
            minOrder + 1 to minOrder
        } else {
            second.sortOrder to first.sortOrder
        }
        val updatedFirst = first.copy(sortOrder = newFirstOrder, updatedAt = now)
        val updatedSecond = second.copy(sortOrder = newSecondOrder, updatedAt = now)
        executeSheetsCall {
            sheetsApi.batchUpdateValues(
                snapshot.spreadsheetId,
                BatchUpdateValuesRequestDto(
                    valueInputOption = "RAW",
                    data = listOf(
                        ValueRangeDto(
                            range = "${SheetSchema.TAB_CATEGORIES}!A${first.sheetRowIndex}:G${first.sheetRowIndex}",
                            values = listOf(SheetMapper.toCategoryRow(updatedFirst)),
                        ),
                        ValueRangeDto(
                            range = "${SheetSchema.TAB_CATEGORIES}!A${second.sheetRowIndex}:G${second.sheetRowIndex}",
                            values = listOf(SheetMapper.toCategoryRow(updatedSecond)),
                        ),
                    ),
                ),
            )
        }
    }

    suspend fun updateCurrency(
        snapshot: FamilySnapshot,
        actorEmail: String,
        currencyCode: String,
        currencySymbol: String,
    ) {
        requireParent(snapshot)
        val codeRow = snapshot.settings.rowIndicesByKey["currency_code"]
            ?: throw SheetException.Validation("Settings row 'currency_code' is missing")
        val symRow = snapshot.settings.rowIndicesByKey["currency_symbol"]
            ?: throw SheetException.Validation("Settings row 'currency_symbol' is missing")

        lockGuard.verifyRowUnchanged(
            spreadsheetId = snapshot.spreadsheetId,
            tabName = SheetSchema.TAB_SETTINGS,
            rowIndex = codeRow,
            expectedId = "currency_code",
            expectedUpdatedAt = snapshot.settings.updatedAtByKey["currency_code"].orEmpty(),
            updatedAtColumnIndex = 2,
        )
        lockGuard.verifyRowUnchanged(
            spreadsheetId = snapshot.spreadsheetId,
            tabName = SheetSchema.TAB_SETTINGS,
            rowIndex = symRow,
            expectedId = "currency_symbol",
            expectedUpdatedAt = snapshot.settings.updatedAtByKey["currency_symbol"].orEmpty(),
            updatedAtColumnIndex = 2,
        )

        val now = nowIso(snapshot.settings.timezone)
        val normalizedActor = actorEmail.trim().lowercase()
        val updates = listOf(
            ValueRangeDto(
                range = "${SheetSchema.TAB_SETTINGS}!A$codeRow:D$codeRow",
                values = listOf(
                    SheetMapper.toSettingRow("currency_code", currencyCode.trim().uppercase(), now, normalizedActor)
                ),
            ),
            ValueRangeDto(
                range = "${SheetSchema.TAB_SETTINGS}!A$symRow:D$symRow",
                values = listOf(
                    SheetMapper.toSettingRow("currency_symbol", currencySymbol.trim(), now, normalizedActor)
                ),
            ),
        )
        executeSheetsCall {
            sheetsApi.batchUpdateValues(
                snapshot.spreadsheetId,
                BatchUpdateValuesRequestDto(valueInputOption = "RAW", data = updates),
            )
        }
    }
}
