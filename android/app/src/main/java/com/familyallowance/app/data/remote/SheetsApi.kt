package com.familyallowance.app.data.remote

import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Path
import retrofit2.http.Query

interface SheetsApi {

    @POST("v4/spreadsheets")
    suspend fun createSpreadsheet(
        @Body request: CreateSpreadsheetRequest,
    ): Response<SpreadsheetResponseDto>

    @GET("v4/spreadsheets/{spreadsheetId}")
    suspend fun getSpreadsheetMetadata(
        @Path("spreadsheetId") spreadsheetId: String,
        @Query("fields") fields: String = "spreadsheetId,properties,sheets.properties",
    ): Response<SpreadsheetResponseDto>

    @POST("v4/spreadsheets/{spreadsheetId}:batchUpdate")
    suspend fun batchUpdateSpreadsheet(
        @Path("spreadsheetId") spreadsheetId: String,
        @Body request: BatchUpdateSpreadsheetRequest,
    ): Response<Unit>

    @GET("v4/spreadsheets/{spreadsheetId}/values:batchGet")
    suspend fun batchGetValues(
        @Path("spreadsheetId") spreadsheetId: String,
        @Query("ranges") ranges: List<String>,
        @Query("valueRenderOption") valueRenderOption: String = "UNFORMATTED_VALUE",
        @Query("dateTimeRenderOption") dateTimeRenderOption: String = "SERIAL_NUMBER",
    ): Response<BatchGetValuesResponseDto>

    @GET("v4/spreadsheets/{spreadsheetId}/values/{range}")
    suspend fun getRangeValues(
        @Path("spreadsheetId") spreadsheetId: String,
        @Path("range", encoded = true) range: String,
        @Query("valueRenderOption") valueRenderOption: String = "UNFORMATTED_VALUE",
        @Query("dateTimeRenderOption") dateTimeRenderOption: String = "SERIAL_NUMBER",
    ): Response<ValueRangeDto>

    @POST("v4/spreadsheets/{spreadsheetId}/values/{range}:append")
    suspend fun appendValues(
        @Path("spreadsheetId") spreadsheetId: String,
        @Path("range", encoded = true) range: String,
        @Query("valueInputOption") valueInputOption: String = "RAW",
        @Query("insertDataOption") insertDataOption: String = "INSERT_ROWS",
        @Body body: ValueRangeDto,
    ): Response<AppendValuesResponseDto>

    @PUT("v4/spreadsheets/{spreadsheetId}/values/{range}")
    suspend fun updateRangeValues(
        @Path("spreadsheetId") spreadsheetId: String,
        @Path("range", encoded = true) range: String,
        @Query("valueInputOption") valueInputOption: String = "RAW",
        @Body body: ValueRangeDto,
    ): Response<Unit>

    @POST("v4/spreadsheets/{spreadsheetId}/values:batchUpdate")
    suspend fun batchUpdateValues(
        @Path("spreadsheetId") spreadsheetId: String,
        @Body body: BatchUpdateValuesRequestDto,
    ): Response<Unit>

    @POST("v4/spreadsheets/{spreadsheetId}/values:batchClear")
    suspend fun batchClearValues(
        @Path("spreadsheetId") spreadsheetId: String,
        @Body body: BatchClearValuesRequestDto,
    ): Response<Unit>
}
