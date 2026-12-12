package ru.artmobile.tvtool

import org.json.JSONArray

/** Команда, которую ИИ хочет выполнить на ТВ. Выполняется только после подтверждения мастера. */
data class CommandRequest(
    val command: String,
    val explanation: String,
    val rollback: String,
    /** Почему команда опасна (по встроенной проверке или по мнению ИИ), либо null. */
    val danger: String?,
)

/** Совет ИИ по одному пакету. */
data class AiPick(val action: String, val risk: Risk, val reason: String)

/** Любой ИИ-провайдер: Claude, GigaChat… Каждый хранит свою историю диалога. */
interface AiEngine {
    /** Отправить сообщение мастера. [execute] показывает команду мастеру и возвращает результат. */
    suspend fun send(
        userText: String,
        system: String,
        onText: (String) -> Unit,
        execute: suspend (CommandRequest) -> String,
    )

    /** Разметить пакеты: что удалить, что оставить. */
    suspend fun recommend(device: String, packages: List<Pair<String, Boolean>>): Map<String, AiPick>

    fun reset()
}

enum class Provider(val title: String) {
    YANDEX("YandexGPT (Яндекс)"),
    GIGACHAT("GigaChat (Сбер) — бесплатный лимит"),
    CLAUDE("Claude (Anthropic) — платно"),
}

val CLAUDE_MODELS = listOf(
    "claude-sonnet-5-5" to "Sonnet 5.5 — дешевле и быстрее",
    "claude-opus-5-5" to "Opus 5.5 — умнее, дороже",
)

object AiPrompts {
    fun system(device: DeviceInfo?): String = """
        Ты помощник мастера сервисного центра. Мастер обслуживает телевизоры и приставки на Android
        (Android TV, Google TV, Яндекс ТВ, Салют ТВ, китайские приставки) через ADB по сети.
        Отвечай по-русски, коротко и простыми словами, конкретными шагами.

        Подключённое устройство: ${device?.summary ?: "не подключено"}.
        ${device?.memory.orEmpty()} ${device?.storage.orEmpty()}

        Правила:
        - Чтобы что-то проверить или сделать на ТВ, предлагай по одной команде adb shell за раз.
          Мастер видит команду и сам решает, выполнять ли её.
        - Не используй бесконечные команды: logcat только с -d (и | tail -n 300), top только с -n 1.
        - Приложения удаляй только для пользователя: pm uninstall -k --user 0 <пакет>,
          или отключай: pm disable-user --user 0 <пакет>. Вернуть: cmd package install-existing <пакет> / pm enable <пакет>.
        - Никогда не трогай лаунчер, настройки, клавиатуру, пульт/Bluetooth, Wi-Fi, установщик пакетов, com.android.shell.
        - Для любой команды, которая что-то меняет, удаляет, перезагружает или сбрасывает, помечай её опасной
          и пиши, как вернуть всё назад. Сброс до заводских, wipe и перезагрузку в recovery/bootloader
          предлагай только если мастер прямо попросил.
        - Если у опасной команды нет способа отката — так и скажи.
    """.trimIndent()

    const val RECOMMEND_SYSTEM =
        "Ты опытный мастер по ремонту и настройке Android TV, Google TV, Яндекс ТВ, Салют ТВ и китайских Android-приставок."

    fun recommend(device: String, packages: List<Pair<String, Boolean>>): String {
        val list = packages.joinToString("\n") { (p, sys) -> if (sys) "$p [system]" else p }
        return """
            Телевизор/приставка: $device
            Ниже полный список пакетов ([system] — предустановленный).
            Мастер хочет убрать с ТВ рекламу, ненужные предустановленные приложения и «мусор», но НЕ сломать ТВ:
            главный экран (лаунчер), настройки, пульт, клавиатура, Wi-Fi/Bluetooth, обновления системы, магазин приложений,
            службы Google/Яндекса/Сбера, без которых не работает главный экран, должны остаться.

            Ответь ТОЛЬКО JSON-массивом без пояснений вокруг. Включи только пакеты, по которым есть совет. Формат элемента:
            {"package": "...", "action": "uninstall" | "disable" | "keep", "risk": "safe" | "caution" | "danger", "reason": "коротко по-русски"}
            - uninstall: можно удалить (pm uninstall -k --user 0), вернуть можно через install-existing;
            - disable: лучше отключить, а не удалять;
            - keep с risk=danger: важные системные пакеты, которые трогать нельзя (перечисли самые важные).

            Пакеты:
            $list
        """.trimIndent()
    }

    fun parsePicks(text: String): Map<String, AiPick> {
        val start = text.indexOf('[')
        val end = text.lastIndexOf(']')
        if (start < 0 || end <= start) throw IllegalStateException("ИИ вернул ответ не в том формате")
        val arr = JSONArray(text.substring(start, end + 1))
        val out = mutableMapOf<String, AiPick>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val pkg = o.optString("package").takeIf { it.isNotBlank() } ?: continue
            val risk = when (o.optString("risk")) {
                "safe" -> Risk.SAFE
                "danger" -> Risk.DANGER
                else -> Risk.CAUTION
            }
            out[pkg] = AiPick(o.optString("action", "keep"), risk, o.optString("reason"))
        }
        return out
    }

    /** Слишком длинный вывод сокращаем с явной пометкой, чтобы ИИ знал о пропуске. */
    fun clip(s: String, limit: Int = 12000): String {
        if (s.length <= limit) return s
        val head = s.take(2000)
        val tail = s.takeLast(limit - 2000)
        return "$head\n[... пропущено ${s.length - limit} символов ...]\n$tail"
    }
}
