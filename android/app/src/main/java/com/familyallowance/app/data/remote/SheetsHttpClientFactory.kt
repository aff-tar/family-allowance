package com.familyallowance.app.data.remote

import com.familyallowance.app.data.auth.AccessTokenProvider
import com.familyallowance.app.domain.model.SheetException
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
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
                val token = kotlinx.coroutines.runBlocking {
                    tokenProvider.getAccessToken(email)
                }
                val request = chain.request().newBuilder()
                    .header("Authorization", "Bearer $token")
                    .build()
                val response = chain.proceed(request)
                if (response.code == 401) {
                    response.close()
                    kotlinx.coroutines.runBlocking {
                        tokenProvider.invalidateToken(token)
                    }
                    val refreshed = kotlinx.coroutines.runBlocking {
                        tokenProvider.getAccessToken(email)
                    }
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
            val cause = e.cause
            if (cause is SheetException) throw cause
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
            403 -> throw SheetException.Forbidden(
                "Permission denied (403). Ask a parent to share the Google Sheet with your account."
            )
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
