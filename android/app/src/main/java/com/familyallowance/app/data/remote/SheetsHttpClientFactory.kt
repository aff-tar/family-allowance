package com.familyallowance.app.data.remote

import com.familyallowance.app.data.auth.AccessTokenProvider
import com.familyallowance.app.domain.model.SheetException
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.random.Random

object SheetsHttpClientFactory {

    val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    fun createOkHttpClient(enableLogging: Boolean = false): OkHttpClient {
        val builder = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)

        if (enableLogging) {
            val logger = HttpLoggingInterceptor().apply {
                level = HttpLoggingInterceptor.Level.BASIC
            }
            builder.addInterceptor(logger)
        }
        return builder.build()
    }

    fun createSheetsApi(
        baseUrl: String = "https://sheets.googleapis.com/",
        okHttpClient: OkHttpClient = createOkHttpClient(),
        tokenProvider: AccessTokenProvider,
        accountEmailProvider: () -> String?,
    ): SheetsApi {
        val clientWithAuth = okHttpClient.newBuilder()
            .addInterceptor { chain ->
                val email = accountEmailProvider()?.trim().orEmpty()
                if (email.isEmpty()) {
                    throw IOException(SheetException.Unauthenticated("No signed-in Google account"))
                }
                val token = fetchTokenAsIo(tokenProvider, email)
                val request = chain.request().newBuilder()
                    .header("Authorization", "Bearer $token")
                    .build()
                val response = chain.proceed(request)
                if (response.code == 401) {
                    response.close()
                    runCatching {
                        kotlinx.coroutines.runBlocking {
                            tokenProvider.invalidateToken(token)
                        }
                    }
                    val refreshed = fetchTokenAsIo(tokenProvider, email)
                    val retryRequest = chain.request().newBuilder()
                        .header("Authorization", "Bearer $refreshed")
                        .build()
                    chain.proceed(retryRequest)
                } else {
                    response
                }
            }
            .build()

        return Retrofit.Builder()
            .baseUrl(baseUrl)
            .client(clientWithAuth)
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
            .create(SheetsApi::class.java)
    }

    private fun fetchTokenAsIo(tokenProvider: AccessTokenProvider, email: String): String {
        return try {
            kotlinx.coroutines.runBlocking {
                tokenProvider.getAccessToken(email)
            }
        } catch (e: IOException) {
            throw e
        } catch (e: Exception) {
            throw IOException(e)
        }
    }
}

/**
 * Executes a Retrofit Sheets API call with bounded exponential backoff on HTTP 429/503
 * and maps HTTP status codes to structured [SheetException] types.
 */
suspend fun <T> executeSheetsCall(
    maxRateLimitRetries: Int = 3,
    baseDelayMs: Long = 400L,
    block: suspend () -> Response<T>,
): T {
    var attempt = 0
    while (true) {
        val response = try {
            block()
        } catch (e: IOException) {
            var cause: Throwable? = e.cause
            while (cause != null) {
                if (cause is SheetException) throw cause
                cause = cause.cause
            }
            throw SheetException.Network(e.message ?: "Network error", e)
        }

        if (response.isSuccessful) {
            @Suppress("UNCHECKED_CAST")
            return response.body() ?: (Unit as T)
        }

        val code = response.code()
        val errorBody = runCatching { response.errorBody()?.string() }.getOrNull().orEmpty()

        when (code) {
            401 -> throw SheetException.Unauthenticated("Google Sheets authorization expired (401)")
            403 -> throw SheetException.Forbidden(formatForbiddenMessage(errorBody))
            429, 503 -> {
                if (attempt >= maxRateLimitRetries) {
                    throw SheetException.RateLimited("Google Sheets API rate limit ($code)")
                }
                val jitter = Random.nextLong(50L, 200L)
                val waitMs = (baseDelayMs shl attempt) + jitter
                attempt++
                delay(waitMs)
            }
            else -> throw SheetException.Network("Google Sheets API error ($code): $errorBody")
        }
    }
}

internal fun formatForbiddenMessage(errorBody: String): String {
    val (apiMessage, errorReasons) = runCatching {
        val parsed = SheetsHttpClientFactory.json.parseToJsonElement(errorBody).jsonObject["error"]?.jsonObject
        val msg = parsed?.get("message")?.jsonPrimitive?.content.orEmpty().trim()
        val reasons = buildList {
            parsed?.get("errors")?.let { errElem ->
                runCatching { errElem.jsonArray }.getOrNull()?.forEach { elem ->
                    runCatching { elem.jsonObject["reason"]?.jsonPrimitive?.content }.getOrNull()?.let(::add)
                }
            }
            parsed?.get("details")?.let { detElem ->
                runCatching { detElem.jsonArray }.getOrNull()?.forEach { elem ->
                    runCatching { elem.jsonObject["reason"]?.jsonPrimitive?.content }.getOrNull()?.let(::add)
                }
            }
        }
        msg to reasons
    }.getOrDefault("" to emptyList())

    val normalizedMsg = apiMessage.lowercase()
    val normalizedBody = errorBody.lowercase()

    val isInsufficientScope =
        errorReasons.any { it.equals("ACCESS_TOKEN_SCOPE_INSUFFICIENT", ignoreCase = true) } ||
            "insufficient authentication scopes" in normalizedMsg ||
            "access_token_scope_insufficient" in normalizedBody

    if (isInsufficientScope) {
        return "Google Sheets permission was not granted. Open myaccount.google.com/permissions, remove Family Allowance, retry in the app, and check the Google Sheets box."
    }

    val isServiceDisabled =
        errorReasons.any {
            it.equals("SERVICE_DISABLED", ignoreCase = true) ||
                it.equals("accessNotConfigured", ignoreCase = true)
        } ||
            "has not been used in project" in normalizedMsg ||
            "is disabled" in normalizedMsg

    if (isServiceDisabled) {
        return "Google Sheets API is disabled in your Google Cloud project. Enable it under APIs & Services -> Library and wait a minute."
    }

    return if (apiMessage.isNotBlank()) {
        "Permission denied (403). Ask a parent to share the Google Sheet with your account. ($apiMessage)"
    } else {
        "Permission denied (403). Ask a parent to share the Google Sheet with your account."
    }
}
