package com.companion.cc.data.remote.api

import com.companion.cc.data.remote.model.ChatRequest
import com.companion.cc.data.remote.model.ChatResponse
import retrofit2.http.Body
import retrofit2.http.POST
import retrofit2.http.Url

interface SiliconFlowApi {
    @POST
    suspend fun chatCompletion(@Url endpoint: String, @Body request: ChatRequest): ChatResponse
}
