package com.companion.cc.data.remote.api

import com.google.gson.JsonObject
import com.google.gson.JsonParser

/** One parser per response. SSE data fields are joined until the blank event delimiter. */
internal class StreamSseParser {
    private val parser = JsonParser()
    private val data = StringBuilder()
    var completed = false
        private set

    fun accept(line: String): String? {
        if (completed) return null
        if (line.startsWith("data:")) {
            if (data.isNotEmpty()) data.append('\n')
            data.append(line.removePrefix("data:").removePrefix(" "))
            // Some compatible servers omit blank separators, including before [DONE].
            if (data.endsWith("[DONE]") && data.toString().trim() == "[DONE]") {
                completed = true
                return null
            }
            if (data.lastOrNull() != '}') return null
            val json = try {
                parser.parse(data.toString())
            } catch (_: com.google.gson.JsonSyntaxException) {
                return null // may be split across several data fields
            }
            data.clear()
            return fragment(json.asJsonObject)
        }
        if (line.isNotEmpty() || data.isEmpty()) return null
        val payload = data.toString().trim()
        data.clear()
        if (payload == "[DONE]") {
            completed = true
            return null
        }
        return fragment(parser.parse(payload).asJsonObject)
    }

    private fun fragment(json: JsonObject): String? {
        if (json.has("error") && !json["error"].isJsonNull) error("服务器返回了流式错误")
        val choice = json.getAsJsonArray("choices")?.firstOrNull()?.asJsonObject
        if (choice == null) {
            check(json.has("usage")) { "无法解析流式响应" }
            return null
        }
        val delta = choice.getAsJsonObject("delta")
        check(delta != null || choice.has("finish_reason")) { "无法解析流式响应" }
        return delta?.get("content")?.takeUnless { it.isJsonNull }?.asString
    }
}
