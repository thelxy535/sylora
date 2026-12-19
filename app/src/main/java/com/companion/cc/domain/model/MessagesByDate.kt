package com.companion.cc.domain.model

/** A day of chat history used by the memory tree and its statistics dialog. */
data class MessagesByDate(
    val date: String,
    val messages: List<Message>,
    val count: Int = messages.size
)