package com.companion.cc.data.remote.api

import com.companion.cc.data.remote.model.ChatRequest
import com.companion.cc.data.remote.model.ChatResponse
import com.companion.cc.data.remote.model.ModelsResponse
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.POST
import retrofit2.http.Url

interface SiliconFlowApi {
    @GET
    suspend fun models(@Url endpoint: String, @Header("Authorization") authorization: String): Response<ModelsResponse>

    @POST
    suspend fun chatCompletion(
        @Url endpoint: String,
        @Header("Authorization") authorization: String,
        @Body request: ChatRequest
    ): ChatResponse
}
