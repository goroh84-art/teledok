package ru.artmobile.tvtool

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenRouterTest {

    @Test
    fun parsesToolCall() {
        val raw = """
            {"choices":[{"finish_reason":"tool_calls","message":{"role":"assistant","content":null,
              "tool_calls":[{"id":"call_1","type":"function","function":{"name":"adb_shell",
                "arguments":"{\"command\":\"pm list packages\",\"explanation\":\"Список\",\"dangerous\":false,\"rollback\":\"не требуется\"}"}}]}}]}
        """.trimIndent()
        val r = OpenRouterEngine.parseReply(raw)
        assertEquals("", r.text)
        assertEquals(1, r.toolCalls.size)
        val c = r.toolCalls[0]
        assertEquals("call_1", c.id)
        assertEquals("adb_shell", c.name)
        assertEquals("pm list packages", c.command)
        assertFalse(c.dangerous)
        // В историю уходит сообщение ассистента с теми же tool_calls
        assertEquals("assistant", r.assistantMessage.getString("role"))
        assertEquals(1, r.assistantMessage.getJSONArray("tool_calls").length())
    }

    @Test
    fun parsesPlainText() {
        val raw = """{"choices":[{"finish_reason":"stop","message":{"role":"assistant","content":"Готово"}}]}"""
        val r = OpenRouterEngine.parseReply(raw)
        assertEquals("Готово", r.text)
        assertTrue(r.toolCalls.isEmpty())
        assertFalse(r.assistantMessage.has("tool_calls"))
    }

    @Test
    fun brokenArgumentsGiveNullCommand() {
        val raw = """
            {"choices":[{"finish_reason":"tool_calls","message":{"role":"assistant","content":"",
              "tool_calls":[{"id":"x","type":"function","function":{"name":"adb_shell","arguments":"не json"}}]}}]}
        """.trimIndent()
        assertNull(OpenRouterEngine.parseReply(raw).toolCalls[0].command)
    }

    @Test
    fun freeModelsFirst() {
        val raw = """
            {"data":[
              {"id":"openai/gpt-x","name":"GPT X","pricing":{"prompt":"0.000002","completion":"0.000008"}},
              {"id":"qwen/qwen3:free","name":"Qwen3 (free)","pricing":{"prompt":"0","completion":"0"}},
              {"id":"meta/llama","name":"Llama","pricing":{"prompt":"0","completion":"0"}}
            ]}
        """.trimIndent()
        val m = OpenRouterEngine.parseModels(raw)
        assertEquals(3, m.size)
        assertTrue(m[0].free && m[1].free)
        assertFalse(m[2].free)
        assertEquals("openai/gpt-x", m[2].id)
    }

    @Test
    fun explainsErrors() {
        assertTrue(OpenRouterEngine.explain(401, "").contains("ключ"))
        assertTrue(OpenRouterEngine.explain(429, """{"error":{"message":"Rate limit"}}""").contains("Rate limit"))
    }
}
