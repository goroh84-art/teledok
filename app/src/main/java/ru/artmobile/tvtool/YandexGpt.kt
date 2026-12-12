package ru.artmobile.tvtool

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Модели Яндекса: адрес модели = gpt://<ID каталога>/<id>. */
val YANDEX_MODELS = listOf(
    "yandexgpt-5.1" to "YandexGPT Pro 5.1 — основная",
    "aliceai-llm" to "Alice AI — умнее",
    "aliceai-llm-flash" to "Alice AI Flash — самая дешёвая и быстрая",
)

/**
 * YandexGPT через Yandex AI Studio (совместимый с OpenAI адрес).
 * Нужны: API-ключ сервисного аккаунта (роль ai.languageModels.user) и ID каталога.
 * Команды ТВ — тот же текстовый протокол, что у GigaChat (<cmd>…</cmd>).
 */
class YandexGptEngine(
    private val apiKey: String,
    private val folderId: String,
    private val model: String,
) : AiEngine {
    private val history = mutableListOf<JSONObject>()

    override fun reset() = history.clear()

    private fun msg(role: String, content: String) = JSONObject().put("role", role).put("content", content)

    suspend fun chat(messages: List<JSONObject>, maxTokens: Int = 4000): String = withContext(Dispatchers.IO) {
        val conn = (URL("https://ai.api.cloud.yandex.net/v1/chat/completions").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 20_000
            readTimeout = 180_000
            setRequestProperty("Authorization", "Api-Key ${apiKey.trim().removePrefix("Api-Key").trim()}")
            setRequestProperty("OpenAI-Project", folderId.trim())
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "application/json")
        }
        val req = JSONObject()
            .put("model", "gpt://${folderId.trim()}/$model")
            .put("messages", JSONArray(messages))
            .put("max_tokens", maxTokens)
            .put("temperature", 0.3)
        conn.outputStream.use { it.write(req.toString().toByteArray()) }
        val ok = conn.responseCode in 200..299
        val body = (if (ok) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
        if (!ok) throw IllegalStateException(explain(conn.responseCode, body))
        val choice = JSONObject(body).getJSONArray("choices").getJSONObject(0)
        choice.getJSONObject("message").optString("content")
    }

    private fun explain(code: Int, body: String): String = "YandexGPT: " + when {
        Regex("billing|платёж|платеж|balance", RegexOption.IGNORE_CASE).containsMatchIn(body) ->
            "к облаку не привязан платёжный аккаунт (или он не активен). Привяжите его на сайте Яндекса и нажмите «Проверить ключ»." +
                serverText(body)
        code == 401 -> "ключ не принят. Проверьте, что скопировали секретный ключ целиком."
        code == 403 -> "нет доступа. У сервисного аккаунта должна быть роль ai.languageModels.user (или ai.editor) в этом каталоге, " +
            "и каталог должен совпадать с ID в настройках. Чаще всего причина — к облаку не привязан платёжный аккаунт." + serverText(body)
        code == 404 || (code == 400 && "model" in body.lowercase()) -> "модель «$model» не найдена в этом каталоге. Выберите другую."
        code == 429 -> "слишком много запросов или кончились деньги/грант на счёте. Подождите или пополните баланс."
        else -> "ошибка $code: ${body.take(200)}"
    }

    /** Текст ошибки от самого Яндекса — чтобы было видно точную причину. */
    private fun serverText(body: String): String {
        val m = runCatching {
            val j = org.json.JSONObject(body)
            j.optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() } ?: j.optString("message")
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: body.trim()
        return if (m.isBlank()) "" else "\nОтвет Яндекса: " + m.take(300)
    }

    /** Короткий пробный запрос для кнопки «Проверить ключ». */
    suspend fun ping(): String = chat(listOf(msg("user", "Ответь одним словом: работает")), maxTokens = 20)

    override suspend fun send(
        userText: String,
        system: String,
        onText: (String) -> Unit,
        execute: suspend (CommandRequest) -> String,
    ) {
        val turnStart = history.size
        history.add(msg("user", userText))
        try {
            repeat(12) {
                val answer = chat(listOf(msg("system", system + GigaChatEngine.PROTOCOL)) + history)
                history.add(msg("assistant", answer))
                val parsed = GigaChatEngine.parseCommand(answer)
                if (parsed.text.isNotBlank()) onText(parsed.text)
                val req = parsed.request ?: return
                val out = AiPrompts.clip(execute(req))
                history.add(msg("user", "Результат команды `${req.command}`:\n${out.ifEmpty { "(пустой вывод)" }}"))
            }
            onText("⚠️ Слишком много шагов подряд — остановлено. Напишите, что делать дальше.")
        } catch (e: Throwable) {
            while (history.size > turnStart) history.removeAt(history.size - 1)
            throw e
        }
    }

    override suspend fun recommend(device: String, packages: List<Pair<String, Boolean>>): Map<String, AiPick> {
        val answer = chat(listOf(msg("system", AiPrompts.RECOMMEND_SYSTEM), msg("user", AiPrompts.recommend(device, packages))), 8000)
        return AiPrompts.parsePicks(answer)
    }
}
