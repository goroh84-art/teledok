package ru.artmobile.tvtool

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Модель OpenRouter, которая умеет вызывать инструменты (нужно агенту). */
data class OrModel(val id: String, val name: String, val free: Boolean)

/** Сведения о ключе OpenRouter. */
data class OrKeyInfo(val freeTier: Boolean, val limitRemaining: Double?)

/**
 * OpenRouter — один ключ к сотням моделей (Claude, GPT, Gemini, DeepSeek, Qwen…).
 * Протокол совместим с OpenAI Chat Completions; агент работает через инструмент adb_shell,
 * как у Claude: модель предлагает команду, мастер подтверждает, результат уходит обратно модели.
 */
class OpenRouterEngine(private val apiKey: String, private val model: String) : AiEngine {
    private val history = mutableListOf<JSONObject>()

    override fun reset() = history.clear()

    override suspend fun send(
        userText: String,
        system: String,
        onText: (String) -> Unit,
        execute: suspend (CommandRequest) -> String,
    ) {
        val turnStart = history.size
        history.add(JSONObject().put("role", "user").put("content", userText))
        try {
            loop(system, onText, execute)
        } catch (e: Throwable) {
            // Убираем незавершённый ход, чтобы следующая попытка не сломалась
            while (history.size > turnStart) history.removeAt(history.size - 1)
            throw e
        }
    }

    private suspend fun loop(system: String, onText: (String) -> Unit, execute: suspend (CommandRequest) -> String) {
        repeat(20) {
            val messages = JSONArray().put(JSONObject().put("role", "system").put("content", system))
            history.forEach { messages.put(it) }
            val body = JSONObject()
                .put("model", model)
                .put("messages", messages)
                .put("tools", JSONArray().put(SHELL_TOOL))
                .put("max_tokens", 8000)
            val reply = parseReply(post(body))
            history.add(reply.assistantMessage)
            if (reply.text.isNotBlank()) onText(reply.text)

            if (reply.toolCalls.isEmpty()) {
                if (reply.finishReason == "length") onText("⚠️ Ответ получился слишком длинным и обрезан.")
                return
            }
            for (call in reply.toolCalls) {
                val result = if (call.name != "adb_shell" || call.command.isNullOrBlank()) {
                    "Ошибка: нужен инструмент adb_shell с непустой строкой command."
                } else {
                    AiPrompts.clip(
                        execute(
                            CommandRequest(
                                command = call.command.trim(),
                                explanation = call.explanation,
                                rollback = call.rollback,
                                danger = DangerCheck.check(call.command)
                                    ?: if (call.dangerous) "ИИ пометил команду как опасную" else null,
                            )
                        )
                    )
                }
                history.add(
                    JSONObject().put("role", "tool").put("tool_call_id", call.id)
                        .put("content", result.ifEmpty { "(пустой вывод)" })
                )
            }
        }
        onText("⚠️ Слишком много шагов подряд — остановлено. Напишите, что делать дальше.")
    }

    override suspend fun recommend(device: String, packages: List<Pair<String, Boolean>>): Map<String, AiPick> {
        val body = JSONObject()
            .put("model", model)
            .put(
                "messages", JSONArray()
                    .put(JSONObject().put("role", "system").put("content", AiPrompts.RECOMMEND_SYSTEM))
                    .put(JSONObject().put("role", "user").put("content", AiPrompts.recommend(device, packages)))
            )
            .put("max_tokens", 8000)
        return AiPrompts.parsePicks(parseReply(post(body)).text)
    }

    private suspend fun post(body: JSONObject): String = withContext(Dispatchers.IO) {
        val conn = open("$BASE/chat/completions", apiKey).apply {
            requestMethod = "POST"
            doOutput = true
            readTimeout = 180_000
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
        }
        try {
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val text = readBody(conn)
            if (code !in 200..299) throw IllegalStateException(explain(code, text))
            // OpenRouter может вернуть 200 с ошибкой провайдера внутри
            JSONObject(text).optJSONObject("error")?.let { throw IllegalStateException(explain(it.optInt("code", 500), text)) }
            text
        } finally {
            conn.disconnect()
        }
    }

    data class ToolCall(
        val id: String,
        val name: String,
        val command: String?,
        val explanation: String,
        val rollback: String,
        val dangerous: Boolean,
    )

    data class Reply(
        val text: String,
        val toolCalls: List<ToolCall>,
        val finishReason: String,
        /** Сообщение ассистента в том виде, в каком его надо вернуть в историю. */
        val assistantMessage: JSONObject,
    )

    companion object {
        const val BASE = "https://openrouter.ai/api/v1"

        val SHELL_TOOL: JSONObject = JSONObject()
            .put("type", "function")
            .put(
                "function", JSONObject()
                    .put("name", "adb_shell")
                    .put(
                        "description",
                        "Предложить одну команду для выполнения в оболочке телевизора (adb shell). " +
                            "Мастер увидит команду и пояснение и сам решит, выполнять ли её. Результат придёт ответом инструмента."
                    )
                    .put(
                        "parameters", JSONObject()
                            .put("type", "object")
                            .put(
                                "properties", JSONObject()
                                    .put("command", prop("string", "Команда для adb shell, без префикса 'adb shell'"))
                                    .put("explanation", prop("string", "Простыми словами по-русски: что делает команда и зачем"))
                                    .put("dangerous", prop("boolean", "true, если команда что-то меняет или удаляет в системе, перезагружает ТВ или может сломать его"))
                                    .put("rollback", prop("string", "Как всё вернуть, если что-то пойдёт не так. Для команд только для чтения — 'не требуется'"))
                            )
                            .put("required", JSONArray(listOf("command", "explanation", "dangerous", "rollback")))
                    )
            )

        private fun prop(type: String, desc: String) = JSONObject().put("type", type).put("description", desc)

        /** Разобрать ответ chat/completions: текст, вызовы инструмента, причину остановки. */
        fun parseReply(raw: String): Reply {
            val choice = JSONObject(raw).optJSONArray("choices")?.optJSONObject(0)
                ?: throw IllegalStateException("OpenRouter: пустой ответ модели")
            val msg = choice.optJSONObject("message") ?: JSONObject()
            val text = if (msg.isNull("content")) "" else msg.optString("content")
            val calls = mutableListOf<ToolCall>()
            val rawCalls = msg.optJSONArray("tool_calls")
            if (rawCalls != null) for (i in 0 until rawCalls.length()) {
                val c = rawCalls.optJSONObject(i) ?: continue
                val fn = c.optJSONObject("function") ?: continue
                // arguments — строка с JSON; некоторые модели присылают мусор, тогда command = null
                val args = runCatching { JSONObject(fn.optString("arguments", "{}")) }.getOrNull()
                calls += ToolCall(
                    id = c.optString("id"),
                    name = fn.optString("name"),
                    command = args?.optString("command")?.takeIf { it.isNotBlank() },
                    explanation = args?.optString("explanation").orEmpty(),
                    rollback = args?.optString("rollback").orEmpty(),
                    dangerous = args?.optBoolean("dangerous", false) ?: false,
                )
            }
            // В историю возвращаем только то, что понимает API: роль, текст и вызовы инструментов
            val assistant = JSONObject().put("role", "assistant").put("content", text)
            if (rawCalls != null && rawCalls.length() > 0) assistant.put("tool_calls", rawCalls)
            return Reply(text, calls, choice.optString("finish_reason"), assistant)
        }

        /** Список моделей с поддержкой инструментов: бесплатные сверху. */
        fun parseModels(raw: String): List<OrModel> {
            val arr = JSONObject(raw).optJSONArray("data") ?: return emptyList()
            val out = mutableListOf<OrModel>()
            for (i in 0 until arr.length()) {
                val m = arr.optJSONObject(i) ?: continue
                val id = m.optString("id").takeIf { it.isNotBlank() } ?: continue
                val pricing = m.optJSONObject("pricing")
                val free = id.endsWith(":free") ||
                    (pricing != null && pricing.optString("prompt") == "0" && pricing.optString("completion") == "0")
                out += OrModel(id, m.optString("name", id), free)
            }
            return out.sortedWith(compareBy<OrModel> { !it.free }.thenBy { it.name.lowercase() })
        }

        fun explain(code: Int, body: String): String {
            val server = runCatching { JSONObject(body).optJSONObject("error")?.optString("message") }.getOrNull().orEmpty()
            return "OpenRouter: " + when (code) {
                401 -> "ключ не подходит. Проверьте, что скопировали его целиком (начинается с sk-or-)."
                402 -> "на счёте нет денег для этой модели. Выберите бесплатную модель (с пометкой «бесплатно»)."
                403 -> "доступ к модели запрещён (возможно, недоступна в вашей стране или запрос заблокирован модерацией). Выберите другую модель."
                404 -> "модель не найдена или не умеет выполнять команды. Выберите другую в настройках."
                408, 502, 503 -> "модель сейчас не отвечает. Попробуйте позже или выберите другую."
                429 -> "превышен лимит запросов (у бесплатных моделей есть дневной лимит). Подождите или выберите другую модель."
                else -> "ошибка $code"
            } + if (server.isNotBlank()) "\n($server)" else ""
        }

        private fun open(url: String, key: String) = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 60_000
            setRequestProperty("Authorization", "Bearer ${key.trim()}")
            // Необязательные заголовки OpenRouter: по ним приложение видно в статистике
            setRequestProperty("HTTP-Referer", "https://github.com/goroh84-art/teledok")
            setRequestProperty("X-Title", "TeleDok")
        }

        private fun readBody(conn: HttpURLConnection): String {
            val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
            return stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
        }

        private suspend fun get(url: String, key: String): String = withContext(Dispatchers.IO) {
            val conn = open(url, key)
            try {
                val code = conn.responseCode
                val text = readBody(conn)
                if (code !in 200..299) throw IllegalStateException(explain(code, text))
                text
            } finally {
                conn.disconnect()
            }
        }

        /** Проверить ключ: GET /key отвечает только на действующий ключ. */
        suspend fun checkKey(key: String): OrKeyInfo {
            val data = JSONObject(get("$BASE/key", key)).optJSONObject("data") ?: JSONObject()
            val remaining = if (data.isNull("limit_remaining")) null else data.optDouble("limit_remaining")
            return OrKeyInfo(data.optBoolean("is_free_tier", true), remaining)
        }

        suspend fun models(key: String): List<OrModel> =
            parseModels(get("$BASE/models?supported_parameters=tools", key))
    }
}
