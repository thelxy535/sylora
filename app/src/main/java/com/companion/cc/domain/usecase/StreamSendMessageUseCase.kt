package com.companion.cc.domain.usecase

import com.companion.cc.domain.inference.TextGenerationRouter
import com.companion.cc.domain.inference.conversationMessages
import com.companion.cc.domain.manager.ApiParameters
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject

class StreamSendMessageUseCase @Inject constructor(private val router: TextGenerationRouter) {
    suspend operator fun invoke(
        systemPrompt: String,
        conversationHistory: List<Map<String, String>>,
        apiParams: ApiParameters,
        userId: String? = null,
        characterId: String? = null
    ): Flow<String> = router.stream(
        conversationMessages(systemPrompt, conversationHistory), apiParams, userId, characterId
    )
}
