package ru.artmobile.tvtool

import com.anthropic.client.AnthropicClient
import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.core.JsonValue
import com.anthropic.models.beta.messages.BetaContentBlockParam
import com.anthropic.models.beta.messages.BetaMessage
import com.anthropic.models.beta.messages.BetaMessageParam
import com.anthropic.models.beta.messages.BetaStopReason
import com.anthropic.models.beta.messages.BetaTool
import com.anthropic.models.beta.messages.BetaToolResultBlockParam
import com.anthropic.models.beta.messages.MessageCreateParams
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Duration

/** Claude через официальный Java SDK Anthropic, с инструментом adb_shell. */
class ClaudeEngine(apiKey: String, private val model: String) : AiEngine {
    private val client: AnthropicClient = AnthropicOkHttpClient.builder()
        .apiKey(apiKey)
        .timeout(Duration.ofMinutes(5))
        .build()

    private val history = mutableListOf<BetaMessageParam>()

    private val shellTool: BetaTool = BetaTool.builder()
        .name("adb_shell")
        .description(
            "Предложить одну команду для выполнения в оболочке телевизора (adb shell). " +
                "Мастер увидит команду и пояснение и сам решит, выполнять ли её. " +
                "Результат придёт ответом инструмента."
        )
        .inputSchema(
            BetaTool.InputSchema.builder()
                .properties(
                    BetaTool.InputSchema.Properties.builder()
                        .putAdditionalProperty("command", str("Команда для adb shell, без префикса 'adb shell'"))
                        .putAdditionalProperty("explanation", str("Простыми словами по-русски: что делает команда и зачем"))
                        .putAdditionalProperty(
                            "dangerous", JsonValue.from(
                                mapOf(
                                    "type" to "boolean",
                                    "description" to "true, если команда что-то меняет или удаляет в системе, перезагружает ТВ или может сломать его",
                                )
                            )
                        )
                        .putAdditionalProperty("rollback", str("Как всё вернуть, если что-то пойдёт не так. Для команд только для чтения — 'не требуется'"))
                        .build()
                )
                .required(listOf("command", "explanation", "dangerous", "rollback"))
                .build()
        )
        .build()

    private fun str(desc: String) = JsonValue.from(mapOf("type" to "string", "description" to desc))

    private fun baseParams(system: String) = MessageCreateParams.builder()
        .model(model)
        .maxTokens(16000L)
        .system(system)
        // Если основная модель откажет по правилам безопасности, ответит резервная
        .addBeta("server-side-fallback-2026-07-01")
        .fallbacksDefault()

    private suspend fun call(params: MessageCreateParams): BetaMessage = withContext(Dispatchers.IO) {
        client.beta().messages().create(params)
    }

    override fun reset() = history.clear()

    override suspend fun send(
        userText: String,
        system: String,
        onText: (String) -> Unit,
        execute: suspend (CommandRequest) -> String,
    ) {
        val turnStart = history.size
        history.add(BetaMessageParam.ofUser(userText))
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
            val response = call(baseParams(system).addTool(shellTool).messages(history.toList()).build())
            history.add(response.toParam())

            response.content().forEach { block ->
                block.text().ifPresent { if (it.text().isNotBlank()) onText(it.text()) }
            }

            when (response.stopReason().orElse(null)) {
                BetaStopReason.REFUSAL -> { onText("⚠️ ИИ отказался отвечать на этот запрос."); return }
                BetaStopReason.MAX_TOKENS -> { onText("⚠️ Ответ получился слишком длинным и обрезан."); return }
                BetaStopReason.TOOL_USE -> Unit
                else -> return
            }

            val results = mutableListOf<BetaContentBlockParam>()
            response.content().forEach { block ->
                val use = block.toolUse().orElse(null) ?: return@forEach
                @Suppress("UNCHECKED_CAST")
                val input = runCatching { use._input().convert(Map::class.java) as Map<String, Any?> }.getOrNull()
                val command = input?.get("command") as? String
                var isError = false
                val resultText = if (use.name() != "adb_shell" || command.isNullOrBlank()) {
                    isError = true
                    "Ошибка: нужна непустая строка command."
                } else {
                    val aiDanger = if (input["dangerous"] == true) "ИИ пометил команду как опасную" else null
                    AiPrompts.clip(
                        execute(
                            CommandRequest(
                                command = command.trim(),
                                explanation = (input["explanation"] as? String).orEmpty(),
                                rollback = (input["rollback"] as? String).orEmpty(),
                                danger = DangerCheck.check(command) ?: aiDanger,
                            )
                        )
                    )
                }
                results += BetaContentBlockParam.ofToolResult(
                    BetaToolResultBlockParam.builder()
                        .toolUseId(use.id())
                        .content(resultText.ifEmpty { "(пустой вывод)" })
                        .isError(isError)
                        .build()
                )
            }
            history.add(BetaMessageParam.ofUserOfContentBlockParams(results))
        }
        onText("⚠️ Слишком много шагов подряд — остановлено. Напишите, что делать дальше.")
    }

    override suspend fun recommend(device: String, packages: List<Pair<String, Boolean>>): Map<String, AiPick> {
        val response = call(
            baseParams(AiPrompts.RECOMMEND_SYSTEM).addUserMessage(AiPrompts.recommend(device, packages)).build()
        )
        if (response.stopReason().orElse(null) == BetaStopReason.REFUSAL) {
            throw IllegalStateException("ИИ отказался отвечать на этот запрос")
        }
        val text = response.content().mapNotNull { it.text().orElse(null)?.text() }.joinToString("")
        return AiPrompts.parsePicks(text)
    }
}
