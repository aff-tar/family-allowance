package com.familyallowance.app

import com.familyallowance.app.data.auth.AccessTokenProvider
import com.familyallowance.app.data.remote.SheetsHttpClientFactory
import com.familyallowance.app.data.repository.FamilyRepository
import com.familyallowance.app.domain.model.AllowanceTransaction
import com.familyallowance.app.domain.model.ChildMember
import com.familyallowance.app.domain.model.ChildStatus
import com.familyallowance.app.domain.model.FamilySettings
import com.familyallowance.app.domain.model.FamilySnapshot
import com.familyallowance.app.domain.model.SheetException
import com.familyallowance.app.domain.model.SpendCategory
import com.familyallowance.app.domain.model.TransactionType
import com.familyallowance.app.domain.model.UserRole
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.math.BigDecimal

class FamilyRepositoryTest {

    private lateinit var server: MockWebServer
    private lateinit var repo: FamilyRepository

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        val api = SheetsHttpClientFactory.createSheetsApi(
            baseUrl = server.url("/").toString(),
            tokenProvider = object : AccessTokenProvider {
                override suspend fun getAccessToken(accountEmail: String) = "tok"
                override suspend fun invalidateToken(token: String) {}
            },
            accountEmailProvider = { "parent@example.com" },
        )
        repo = FamilyRepository(api)
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test(expected = SheetException.ConcurrencyConflict::class)
    fun updateChildAvatarChecksChildLockBeforeMutatingAvatars() = runTest {
        val child = ChildMember(
            childId = "c1", name = "Child 1", email = "", weeklyAmount = BigDecimal("50"),
            weeklyDay = 7, weeklyEnabled = true, hasAvatar = false, status = ChildStatus.ACTIVE,
            createdAt = "", updatedAt = "2026-12-01T00:00:00Z", sheetRowIndex = 2,
        )
        val snap = baseSnapshot(children = listOf(child))
        // Children row updated concurrently -> must fail BEFORE any Avatars append!
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"range":"Children!A2:N2","values":[["c1","Child 1","",50,7,true,false,"active","","2026-12-02T00:00:00Z"]]}"""
            )
        )
        repo.updateChildAvatar(snap, "parent@example.com", child, "dGVzdA==")
        assertEquals(1, server.requestCount)
    }

    @Test(expected = SheetException.Validation::class)
    fun updateCurrencyThrowsWhenSettingsKeyMissing() = runTest {
        val snap = baseSnapshot(
            settings = FamilySettings(
                initialized = true,
                rowIndicesByKey = mapOf("currency_code" to 3),
                updatedAtByKey = mapOf("currency_code" to "t1"),
            )
        )
        repo.updateCurrency(snap, "PARENT@EXAMPLE.COM", "USD", "$")
        Unit
    }

    @Test(expected = SheetException.Validation::class)
    fun updateTransactionRejectsMalformedIsoTimestamp() = runTest {
        val tx = AllowanceTransaction(
            txId = "tx1", timestampIso = "2026-12-01T10:00:00+02:00", monthKey = "2026-12",
            childId = "c1", type = TransactionType.DEPOSIT, amount = BigDecimal("50.00"),
            signedAmount = BigDecimal("50.00"), categoryCode = "", description = "",
            actorEmail = "p@example.com", idempotencyKey = "", isDeleted = false,
            updatedAt = "t1", updatedBy = "p@example.com", sheetRowIndex = 2,
        )
        val snap = baseSnapshot()
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"range":"Transactions!A2:N2","values":[["tx1","2026-12-01T10:00:00+02:00","2026-12","c1","DEPOSIT",50,50,"","","p@example.com","",false,"t1","p@example.com"]]}"""
            )
        )
        repo.updateTransaction(snap, "parent@example.com", tx, BigDecimal("60"), "", "Edit", "not-a-date")
        Unit
    }

    @Test
    fun swapCategoryOrderLocksBothRowsAndSwapsSortOrder() = runTest {
        val cat1 = SpendCategory("cat1", "cash", "Cash", "מזומן", true, 1, "t1", sheetRowIndex = 2)
        val cat2 = SpendCategory("cat2", "paybox", "PayBox", "פייבוקס", true, 2, "t2", sheetRowIndex = 3)
        val snap = baseSnapshot(categories = listOf(cat1, cat2))

        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"range":"Categories!A2:N2","values":[["cat1","cash","Cash","מזומן",true,1,"t1"]]}"""
            )
        )
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"range":"Categories!A3:N3","values":[["cat2","paybox","PayBox","פייבוקס",true,2,"t2"]]}"""
            )
        )
        server.enqueue(MockResponse().setResponseCode(200).setBody("{}"))

        repo.swapCategoryOrder(snap, cat1, cat2)
        assertEquals(3, server.requestCount)
        server.takeRequest()
        server.takeRequest()
        val batchBody = server.takeRequest().body.readUtf8()
        assertTrue(batchBody.contains("batchUpdate") || batchBody.contains("Categories!A2:G2"))
        assertTrue(batchBody.contains("Categories!A3:G3"))
    }

    private fun baseSnapshot(
        settings: FamilySettings = FamilySettings(initialized = true),
        children: List<ChildMember> = emptyList(),
        categories: List<SpendCategory> = emptyList(),
    ) = FamilySnapshot(
        spreadsheetId = "sheet1",
        settings = settings,
        parents = emptyList(),
        children = children,
        avatarsByChildId = emptyMap(),
        categories = categories,
        transactions = emptyList(),
        balancesByChildId = emptyMap(),
        role = UserRole.Parent,
    )
}
