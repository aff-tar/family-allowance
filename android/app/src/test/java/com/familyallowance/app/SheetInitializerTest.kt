package com.familyallowance.app

import com.familyallowance.app.data.auth.AccessTokenProvider
import com.familyallowance.app.data.remote.SheetsHttpClientFactory
import com.familyallowance.app.data.sheet.SheetInitializer
import com.familyallowance.app.data.sheet.WizardChildDraft
import com.familyallowance.app.data.sheet.WizardInitInput
import com.familyallowance.app.data.sheet.WizardParentDraft
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.math.BigDecimal

class SheetInitializerTest {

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
    fun clearsDataTabsOnceBeforeWritingAndFlipsInitializedLast() = runTest {
        val api = SheetsHttpClientFactory.createSheetsApi(
            baseUrl = server.url("/").toString(),
            tokenProvider = object : AccessTokenProvider {
                override suspend fun getAccessToken(accountEmail: String) = "tok"
                override suspend fun invalidateToken(token: String) {}
            },
            accountEmailProvider = { "parent@example.com" },
        )
        val initializer = SheetInitializer(api)

        val metaJson = """
            {"spreadsheetId":"sheet1","sheets":[
              {"properties":{"sheetId":1,"title":"Settings"}},
              {"properties":{"sheetId":2,"title":"Parents"}},
              {"properties":{"sheetId":3,"title":"Children"}},
              {"properties":{"sheetId":4,"title":"Avatars"}},
              {"properties":{"sheetId":5,"title":"Categories"}},
              {"properties":{"sheetId":6,"title":"Transactions"}},
              {"properties":{"sheetId":7,"title":"Summary"}},
              {"properties":{"sheetId":8,"title":"QuickEntry"}}
            ]}
        """.trimIndent()

        server.enqueue(MockResponse().setResponseCode(200).setBody(metaJson)) // initial metadata
        server.enqueue(MockResponse().setResponseCode(200).setBody(metaJson)) // updated metadata
        server.enqueue(MockResponse().setResponseCode(200).setBody("{}"))     // format batchUpdate
        server.enqueue(MockResponse().setResponseCode(200).setBody("{}"))     // batchClear (MUST happen once!)
        server.enqueue(MockResponse().setResponseCode(200).setBody("{}"))     // data values:batchUpdate
        server.enqueue(MockResponse().setResponseCode(200).setBody("{}"))     // summary values:batchUpdate
        server.enqueue(MockResponse().setResponseCode(200).setBody("{}"))     // Settings!A6:D6 initialized=true

        initializer.initialize(
            spreadsheetId = "sheet1",
            actorEmail = "parent@example.com",
            input = WizardInitInput(
                currencyCode = "ILS",
                currencySymbol = "₪",
                timezone = "Asia/Jerusalem",
                weeklyTriggerHour = 0,
                parents = listOf(WizardParentDraft("Parent 1", "parent@example.com", true)),
                children = listOf(WizardChildDraft("Child 1", "c1@example.com", BigDecimal("10"), BigDecimal("50"), 7, true)),
            ),
        )

        val paths = (0 until server.requestCount).map {
            val req = server.takeRequest()
            "${req.method} ${req.path}" to req.body.readUtf8()
        }

        val clearIndices = paths.mapIndexedNotNull { idx, (p, _) -> if (p.contains("values:batchClear")) idx else null }
        assertEquals("batchClear must be called exactly once", 1, clearIndices.size)

        val dataWriteIdx = paths.indexOfFirst { (p, b) -> p.contains("values:batchUpdate") && b.contains("\"RAW\"") }
        val summaryWriteIdx = paths.indexOfFirst { (p, b) -> p.contains("values:batchUpdate") && b.contains("\"USER_ENTERED\"") && b.contains("QuickEntry!A1") }
        val initFlipIdx = paths.indexOfFirst { (p, _) -> p.contains("Settings!A6:D6") }

        assertTrue("batchClear must run BEFORE data write", clearIndices[0] < dataWriteIdx)
        assertTrue("data write must run BEFORE summary write", dataWriteIdx < summaryWriteIdx)
        assertTrue("initialized=true flip must run LAST", summaryWriteIdx < initFlipIdx)
    }
}
