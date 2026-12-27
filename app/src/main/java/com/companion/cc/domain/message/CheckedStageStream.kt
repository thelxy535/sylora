package com.companion.cc.domain.message

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

private val stageStarts = charArrayOf('[', '(', '（', '*', '_')

/** Plain dialogue remains append-only. Stage data is released only after successful EOF. */
internal fun Flow<String>.withCheckedStage(
    check: (ParsedMessageContent) -> ParsedMessageContent,
    empty: () -> Nothing
): Flow<String> = flow {
    val raw = StringBuilder()
    var cursor = 0
    var heldStage = false
    var spoken = false
    var lineIsBlank = true
    suspend fun dialogue(literal: String) {
        if (literal.isEmpty()) return
        emit(literal)
        if (!spoken && literal.isNotBlank()) spoken = true
        val newline = literal.lastIndexOf('\n')
        if (newline >= 0 || lineIsBlank) lineIsBlank = (newline + 1 until literal.length).all { literal[it].isWhitespace() }
    }
    suspend fun drain(final: Boolean) {
        while (cursor < raw.length) {
            val marker = raw.indexOfAny(stageStarts, cursor).let { if (it < 0) raw.length else it }
            if (marker > cursor) {
                dialogue(raw.substring(cursor, marker))
                cursor = marker
            } else {
                val (end, stage) = MessageContentParser.tokenAt(raw, marker, final, lineIsBlank) ?: return
                if (stage) heldStage = true else dialogue(raw.substring(cursor, end))
                cursor = end
            }
        }
    }
    collect { chunk ->
        raw.append(chunk)
        if (cursor == raw.length - chunk.length && chunk.indexOfAny(stageStarts) < 0) {
            dialogue(chunk)
            cursor = raw.length
        } else drain(false)
    }
    drain(true)
    if (heldStage) {
        val parsed = MessageContentParser.parse(raw.toString())
        val safe = check(parsed)
        val fields = buildString {
            safe.action?.let { append("[动作: ").append(it).append(']') }
            safe.scene?.let { scene ->
                append("[场景: ")
                fun field(key: String, value: String) {
                    if (value.isNotBlank()) append(key).append('=').append(value).append(';')
                }
                field("地点", scene.location); field("房间", scene.room); field("姿态", scene.posture)
                field("穿着", scene.clothing); field("手持", scene.heldItem); field("活动", scene.activity)
                append(']')
            }
        }
        if (fields.isNotEmpty()) emit(fields)
        else if (!spoken && (parsed.action != null || parsed.scene != null)) empty()
    }
}
