package com.companion.cc.data.remote.api

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamSseParserTest {
    @Test fun serverErrorCannotBecomeAssistantContent() {
        assertThrows(IllegalStateException::class.java) {
            StreamSseParser().accept("""data: {"error":{"message":"provider unavailable"}}""")
        }
    }

    @Test fun malformedEventFailsTheStream() {
        assertThrows(IllegalStateException::class.java) {
            StreamSseParser().accept("""data: {"unexpected":true}""")
        }
    }

    @Test fun handlesRoleMultilineContentFinishAndUsageWithoutLeakingMetadata() {
        val parser = StreamSseParser()
        val output = listOf(
            ":keep-alive", """data: {"choices":[{"delta":{"role":"assistant"}}]}""", "",
            """data:{"choices":[{"delta":{"content":"你好"}}]}""",
            """data: {"choices":[{"delta":{"content":"，"}""", "data: }]}", "",
            """data: {"choices":[{"delta":{"content":"今天"}}]}""",
            """data: {"choices":[{"delta":{},"finish_reason":"stop"}]}""",
            """data: {"choices":[],"usage":{"total_tokens":42}}""", "data: [DONE]",
            """data: {"choices":[{"delta":{"content":"late"}}]}"""
        ).mapNotNull(parser::accept)
        assertTrue(parser.completed)
        assertEquals(listOf("你好", "，", "今天"), output)
    }
}
