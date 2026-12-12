package ru.artmobile.tvtool

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.UUID

/**
 * GigaChat (Сбер). Авторизация: «Ключ авторизации» из личного кабинета developers.sber.ru
 * → временный токен (30 мин) → запросы к модели.
 * Сертификат Минцифры подключён в res/xml/network_security_config.xml только для доменов Сбера.
 */
class GigaChatEngine(
    private val authKey: String,
    private val scope: String,
    private val model: String,
) : AiEngine {
    private val history = mutableListOf<JSONObject>()
    private var token: String? = null
    private var tokenUntil = 0L

    override fun reset() = history.clear()

    private suspend fun accessToken(): String = withContext(Dispatchers.IO) {
        token?.takeIf { System.currentTimeMillis() < tokenUntil - 60_000 }?.let { return@withContext it }
        val conn = (URL("https://ngw.devices.sberbank.ru:9443/api/v2/oauth").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 20_000
            readTimeout = 60_000
            setRequestProperty("Authorization", "Basic ${authKey.trim().removePrefix("Basic ").trim()}")
            setRequestProperty("RqUID", UUID.randomUUID().toString())
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            setRequestProperty("Accept", "application/json")
        }
        conn.outputStream.use { it.write("scope=${URLEncoder.encode(scope, "UTF-8")}".toByteArray()) }
        val body = readBody(conn)
        if (conn.responseCode !in 200..299) {
            throw IllegalStateException(
                if (conn.responseCode == 401) "GigaChat не принял ключ авторизации. Проверьте ключ и тип доступа (физлицо/юрлицо)."
                else "GigaChat: ошибка входа ${conn.responseCode}: ${body.take(200)}"
            )
        }
        val json = JSONObject(body)
        token = json.getString("access_token")
        tokenUntil = json.optLong("expires_at", System.currentTimeMillis() + 25 * 60_000)
        token!!
    }

    private fun readBody(conn: HttpURLConnection): String {
        val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
        return stream?.bufferedReader()?.use { it.readText() }.orEmpty()
    }

    private suspend fun chat(messages: List<JSONObject>): String {
        val tok = accessToken()
        return withContext(Dispatchers.IO) {
            val conn = (URL("https://gigachat.devices.sberbank.ru/api/v1/chat/completions").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 20_000
                readTimeout = 180_000
                setRequestProperty("Authorization", "Bearer $tok")
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Accept", "application/json")
            }
            val req = JSONObject()
                .put("model", model)
                .put("messages", JSONArray(messages))
                .put("max_tokens", 4096)
            conn.outputStream.use { it.write(req.toString().toByteArray()) }
            val body = readBody(conn)
            when (conn.responseCode) {
                in 200..299 -> Unit
                401 -> { token = null; throw IllegalStateException("GigaChat: токен устарел, повторите запрос") }
                402 -> throw IllegalStateException("GigaChat: закончился бесплатный лимит токенов")
                404 -> throw IllegalStateException("GigaChat: модель «$model» недоступна. Выберите другую в настройках.")
                429 -> throw IllegalStateException("GigaChat: слишком много запросов, подождите минуту")
                else -> throw IllegalStateException("GigaChat: ошибка ${conn.responseCode}: ${body.take(200)}")
            }
            val choice = JSONObject(body).getJSONArray("choices").getJSONObject(0)
            if (choice.optString("finish_reason") == "blacklist") {
                throw IllegalStateException("GigaChat отказался отвечать на этот запрос")
            }
            choice.getJSONObject("message").optString("content")
        }
    }

    /** Список моделей, доступных по этому ключу. */
    suspend fun models(): List<String> {
        val tok = accessToken()
        return withContext(Dispatchers.IO) {
            val conn = (URL("https://gigachat.devices.sberbank.ru/api/v1/models").openConnection() as HttpURLConnection).apply {
                setRequestProperty("Authorization", "Bearer $tok")
                setRequestProperty("Accept", "application/json")
                connectTimeout = 20_000
                readTimeout = 30_000
            }
            val body = readBody(conn)
            if (conn.responseCode !in 200..299) throw IllegalStateException("GigaChat: ошибка ${conn.responseCode}")
            val arr = JSONObject(body).optJSONArray("data") ?: JSONArray()
            (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.optString("id") }
                .filter { it.isNotBlank() && !it.contains("Embeddings", true) }
        }
    }

    private fun msg(role: String, content: String) = JSONObject().put("role", role).put("content", content)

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
                val answer = chat(listOf(msg("system", system + PROTOCOL)) + history)
                history.add(msg("assistant", answer))
                val parsed = parseCommand(answer)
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
        val answer = chat(listOf(msg("system", AiPrompts.RECOMMEND_SYSTEM), msg("user", AiPrompts.recommend(device, packages))))
        return AiPrompts.parsePicks(answer)
    }

    data class Parsed(val text: String, val request: CommandRequest?)

    companion object {
        private val CMD = Regex("""<cmd>(.*?)</cmd>""", RegexOption.DOT_MATCHES_ALL)
        private val DANGER = Regex("""<danger>(.*?)</danger>""", RegexOption.DOT_MATCHES_ALL)
        private val ROLLBACK = Regex("""<rollback>(.*?)</rollback>""", RegexOption.DOT_MATCHES_ALL)

        /** Как GigaChat должен оформлять команды (у нас простой текстовый протокол). */
        const val PROTOCOL = """

Как предлагать команду: в самом конце ответа добавь ровно один блок такого вида и больше ничего после него:
<cmd>команда для adb shell</cmd>
<danger>да или нет</danger>
<rollback>как всё вернуть (или «не требуется»)</rollback>
Пояснение пиши обычным текстом перед блоком. После блока жди результат — он придёт следующим сообщением.
Если команда не нужна — блок не добавляй."""

        /** Разбор ответа: текст для мастера + предложенная команда (если есть). */
        fun parseCommand(answer: String): Parsed {
            val cmd = CMD.find(answer)?.groupValues?.get(1)?.trim()
                ?.removePrefix("adb shell")?.trim()?.trim('`')?.trim()
            val dangerText = DANGER.find(answer)?.groupValues?.get(1)?.trim()?.lowercase().orEmpty()
            val rollback = ROLLBACK.find(answer)?.groupValues?.get(1)?.trim().orEmpty()
            val text = answer.replace(CMD, "").replace(DANGER, "").replace(ROLLBACK, "").trim()
            if (cmd.isNullOrBlank()) return Parsed(text, null)
            val aiDanger = if (dangerText.startsWith("да") || dangerText.startsWith("yes")) "ИИ пометил команду как опасную" else null
            return Parsed(
                text,
                CommandRequest(cmd, text.takeLast(400), rollback, DangerCheck.check(cmd) ?: aiDanger),
            )
        }
    }
}
