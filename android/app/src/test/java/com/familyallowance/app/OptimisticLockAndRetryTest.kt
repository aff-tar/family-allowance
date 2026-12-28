package com.familyallowance.app

import com.familyallowance.app.data.auth.AccessTokenProvider
import com.familyallowance.app.data.remote.SheetsHttpClientFactory
import com.familyallowance.app.data.remote.executeSheetsCall
import com.familyallowance.app.data.remote.formatForbiddenMessage
import com.familyallowance.app.data.sheet.OptimisticLockGuard
import com.familyallowance.app.domain.model.SheetException
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class OptimisticLockAndRetryTest {

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun retries401OnceAfterInvalidatingTokenAndHandles429Backoff() = runTest {
        var invalidated = 0
        var tokenSeq = 0
        val tokenProvider = object : AccessTokenProvider {
            override suspend fun getAccessToken(accountEmail: String): String = "token_${++tokenSeq}"
            override suspend fun invalidateToken(token: String) {
                invalidated++
            }
        }

        val api = SheetsHttpClientFactory.createSheetsApi(
            baseUrl = server.url("/").toString(),
            tokenProvider = tokenProvider,
            accountEmailProvider = { "parent@example.com" },
        )

        server.enqueue(MockResponse().setResponseCode(401))
        server.enqueue(MockResponse().setResponseCode(429))
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"range":"Transactions!A2:N2","values":[["tx1","2026-12-01","","c1"]]}"""
            )
        )

        val result = executeSheetsCall(baseDelayMs = 10L) {
            api.getRangeValues("sheet1", "Transactions!A2:N2")
        }

        assertEquals(1, invalidated)
        assertEquals(1, result.values.size)
    }

    @Test(expected = SheetException.Forbidden::class)
    fun mapsHttp403ToForbiddenException() = runTest {
        val api = SheetsHttpClientFactory.createSheetsApi(
            baseUrl = server.url("/").toString(),
            tokenProvider = object : AccessTokenProvider {
                override suspend fun getAccessToken(accountEmail: String) = "tok"
                override suspend fun invalidateToken(token: String) {}
            },
            accountEmailProvider = { "child@example.com" },
        )
        server.enqueue(MockResponse().setResponseCode(403).setBody("""{"error":"forbidden"}"""))
        executeSheetsCall { api.getRangeValues("sheet1", "Settings!A1:D10") }
        Unit
    }

    @Test(expected = SheetException.ConcurrencyConflict::class)
    fun optimisticLockDetectsConcurrentModification() = runTest {
        val api = SheetsHttpClientFactory.createSheetsApi(
            baseUrl = server.url("/").toString(),
            tokenProvider = object : AccessTokenProvider {
                override suspend fun getAccessToken(accountEmail: String) = "tok"
                override suspend fun invalidateToken(token: String) {}
            },
            accountEmailProvider = { "parent@example.com" },
        )
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"range":"Transactions!A2:N2","values":[["tx1","t","2026-12","c1","DEPOSIT",50,50,"","","","",false,"2026-12-02T00:00:00Z","other@example.com"]]}"""
            )
        )
        val guard = OptimisticLockGuard(api)
        guard.verifyRowUnchanged(
            spreadsheetId = "sheet1",
            tabName = "Transactions",
            rowIndex = 2,
            expectedId = "tx1",
            expectedUpdatedAt = "2026-12-01T00:00:00Z",
            updatedAtColumnIndex = 12,
        )
    }

    @Test
    fun formatsForbiddenMessagesForScopeDisabledApiAndSheetAccess() {
        val scopeError = """
            {"error":{"code":403,"message":"Request had insufficient authentication scopes.","details":[{"reason":"ACCESS_TOKEN_SCOPE_INSUFFICIENT"}]}}
        """.trimIndent()
        val scopeMsg = formatForbiddenMessage(scopeError)
        assertTrue(scopeMsg.contains("myaccount.google.com/permissions"))
        assertTrue(scopeMsg.contains("check the Google Sheets box"))

        val disabledError = """
            {"error":{"code":403,"message":"Google Sheets API has not been used in project 123 before or it is disabled.","details":[{"reason":"SERVICE_DISABLED"}]}}
        """.trimIndent()
        val disabledMsg = formatForbiddenMessage(disabledError)
        assertTrue(disabledMsg.contains("Google Sheets API is disabled"))

        val shareError = """
            {"error":{"code":403,"message":"The caller does not have permission","errors":[{"reason":"forbidden"}]}}
        """.trimIndent()
        val shareMsg = formatForbiddenMessage(shareError)
        assertTrue(shareMsg.contains("Ask a parent to share the Google Sheet"))
        assertTrue(shareMsg.contains("The caller does not have permission"))

        val nonObjectError = """{"error":"forbidden"}"""
        assertEquals(
            "Permission denied (403). Ask a parent to share the Google Sheet with your account.",
            formatForbiddenMessage(nonObjectError),
        )

        val weirdArrayError = """{"error":{"errors":["forbidden"],"message":{"nested":true}}}"""
        assertEquals(
            "Permission denied (403). Ask a parent to share the Google Sheet with your account.",
            formatForbiddenMessage(weirdArrayError),
        )
    }

    @Test
    fun executeSheetsCallSurfacesScopeErrorOn403() = runTest {
        val api = SheetsHttpClientFactory.createSheetsApi(
            baseUrl = server.url("/").toString(),
            tokenProvider = object : AccessTokenProvider {
                override suspend fun getAccessToken(accountEmail: String) = "tok"
                override suspend fun invalidateToken(token: String) {}
            },
            accountEmailProvider = { "parent@example.com" },
        )
        server.enqueue(
            MockResponse().setResponseCode(403).setBody(
                """{"error":{"code":403,"message":"Request had insufficient authentication scopes.","details":[{"reason":"ACCESS_TOKEN_SCOPE_INSUFFICIENT"}]}}"""
            )
        )
        val caught = runCatching {
            executeSheetsCall { api.getRangeValues("sheet1", "Settings!A1:D10") }
        }.exceptionOrNull()
        assertTrue(caught is SheetException.Forbidden)
        assertTrue(caught!!.message!!.contains("myaccount.google.com/permissions"))
    }

    @Test
    fun wrapsNonIoExceptionFromTokenProviderAsIoExceptionWithoutCrashingOkHttp() = runTest {
        val api = SheetsHttpClientFactory.createSheetsApi(
            baseUrl = server.url("/").toString(),
            tokenProvider = object : AccessTokenProvider {
                override suspend fun getAccessToken(accountEmail: String): String {
                    throw SheetException.Forbidden("Checkbox not ticked")
                }
                override suspend fun invalidateToken(token: String) {}
            },
            accountEmailProvider = { "parent@example.com" },
        )
        val caught = runCatching {
            executeSheetsCall { api.getRangeValues("sheet1", "Settings!A1:D10") }
        }.exceptionOrNull()
        assertTrue("Expected Forbidden, got $caught (cause=${caught?.cause})", caught is SheetException.Forbidden)
        assertEquals("Checkbox not ticked", caught!!.message)
    }
}
