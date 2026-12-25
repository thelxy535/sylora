package com.companion.cc.domain.usecase

import com.companion.cc.domain.inference.TextGenerationRouter
import com.companion.cc.domain.inference.conversationMessages
import com.companion.cc.domain.manager.ApiParameters
import javax.inject.Inject

class SendMessageUseCase @Inject constructor(private val router: TextGenerationRouter) {
    suspend operator fun invoke(
        systemPrompt: String,
        conversationHistory: List<Map<String, String>>,
        apiParams: ApiParameters
    ): String = router.complete(conversationMessages(systemPrompt, conversationHistory), apiParams)
}
