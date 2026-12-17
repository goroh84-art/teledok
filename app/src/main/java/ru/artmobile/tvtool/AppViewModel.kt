package ru.artmobile.tvtool

import android.app.Application
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class ConnState { DISCONNECTED, CONNECTING, CONNECTED }
enum class AppState(val title: String) { ENABLED("включено"), DISABLED("отключено"), REMOVED("удалено") }

/** Группы на экране чистки. */
enum class Group(val icon: String, val title: String, val hint: String) {
    REMOVE("🗑", "Рекомендуем удалить", "Реклама, аналитика и приложения, которые не нужны на ТВ"),
    MAYBE("🤔", "На ваше усмотрение", "Кинотеатры, сервисы и приложения клиента — спросите, пользуется ли"),
    KEEP("🔒", "Не трогать", "Система, главный экран, пульт, сеть — без них ТВ сломается"),
    OFF("↩", "Отключённые и удалённые", "Можно вернуть одной кнопкой"),
}

data class AppEntry(
    val pkg: String,
    val system: Boolean,
    val state: AppState,
    val junk: JunkInfo?,
) {
    val look: AppLook = AppLooks.of(pkg, junk)
}

data class DeviceInfo(
    val brand: String,
    val model: String,
    val android: String,
    val sdk: String,
    val build: String,
    val platform: String,
    val memory: String,
    val storage: String,
) {
    val title get() = "$brand $model".trim()
    val summary get() = "$brand $model, Android $android (SDK $sdk), прошивка $build, платформа $platform"
}

sealed class ChatItem {
    data class User(val text: String) : ChatItem()
    data class Assistant(val text: String) : ChatItem()
    data class Command(val req: CommandRequest, val status: String, val output: String = "") : ChatItem()
}

/** Ожидающий решения мастера запрос на выполнение команды. */
class PendingCommand(val req: CommandRequest, val answer: CompletableDeferred<Boolean>)

data class InstallItem(val uri: Uri, val name: String, val size: Long, val status: String = "", val progress: Float = 0f, val done: Boolean = false, val ok: Boolean = false)

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val adb = TvAdb(app)
    private val journalFile = File(app.filesDir, "journal.txt")
    /** Что пользователь убрал на каждом ТВ — чтобы заметить, если оно вернётся. */
    private val guardPrefs = app.getSharedPreferences("guard", Context.MODE_PRIVATE)
    /** Приложения, которые были убраны, но снова появились на ТВ. */
    var returned by mutableStateOf<List<String>>(emptyList())
    private val reportedReturned = mutableSetOf<String>()

    // ---------- Подключение ----------
    var ip by mutableStateOf(prefs.getString("ip", "") ?: "")
    var port by mutableStateOf(prefs.getString("port", "5555") ?: "5555")
    var conn by mutableStateOf(ConnState.DISCONNECTED)
    var connMessage by mutableStateOf("")
    var scanning by mutableStateOf(false)
    var scanResults by mutableStateOf<List<String>>(emptyList())
    var device by mutableStateOf<DeviceInfo?>(null)

    // ---------- Приложения ----------
    var apps by mutableStateOf<List<AppEntry>>(emptyList())
    var loadingApps by mutableStateOf(false)
    var selected by mutableStateOf<Set<String>>(emptySet())
    var aiPicks by mutableStateOf<Map<String, AiPick>>(emptyMap())
    var aiBusy by mutableStateOf(false)
    var notice by mutableStateOf<String?>(null)
    var busyAction by mutableStateOf(false)
    private var autoSelectPending = false

    // ---------- Установка ----------
    val installs = mutableStateListOf<InstallItem>()
    var installing by mutableStateOf(false)

    // ---------- Терминал ----------
    var terminal by mutableStateOf("Терминал телевизора. Сначала подключитесь на вкладке «Чистка».\n")
    var cwd by mutableStateOf("/")
    var terminalRunning by mutableStateOf(false)
    val history = mutableStateListOf<String>()

    // ---------- ИИ ----------
    var orKey by mutableStateOf(prefs.getString("orKey", "") ?: "")
    var orModel by mutableStateOf(prefs.getString("orModel", "") ?: "")
    var aiAuto by mutableStateOf(prefs.getBoolean("aiAuto", true))
    val chat = mutableStateListOf<ChatItem>()
    var chatBusy by mutableStateOf(false)
    var pending by mutableStateOf<PendingCommand?>(null)
    private var engine: AiEngine? = null

    val aiReady: Boolean get() = orKey.isNotBlank() && orModel.isNotBlank()
    val aiTitle: String get() = orModel.substringAfter('/').removeSuffix(":free")

    fun saveSettings(orKey: String, orModel: String, aiAuto: Boolean) {
        this.orKey = orKey.trim()
        this.orModel = orModel.trim()
        this.aiAuto = aiAuto
        prefs.edit()
            .putString("orKey", this.orKey).putString("orModel", this.orModel)
            .putBoolean("aiAuto", aiAuto)
            // ключи прежних провайдеров больше не нужны — не храним их на телефоне
            .remove("provider").remove("apiKey").remove("model")
            .remove("gigaKey").remove("gigaScope").remove("gigaModel")
            .remove("yaKey").remove("yaFolder").remove("yaModel")
            .apply()
        engine = null
        chat.clear()
    }

    private fun engine(): AiEngine = engine ?: OpenRouterEngine(orKey, orModel).also { engine = it }

    /** Проверить ключ OpenRouter и получить модели, которые умеют выполнять команды. */
    suspend fun openRouterCheck(key: String): Result<Pair<OrKeyInfo, List<OrModel>>> = runCatching {
        OpenRouterEngine.checkKey(key) to OpenRouterEngine.models(key)
    }

    // ================= Подключение =================

    fun scan() {
        if (scanning) return
        scanning = true
        scanResults = emptyList()
        viewModelScope.launch {
            val found = runCatching { TvAdb.scanNetwork(port.toIntOrNull() ?: 5555) }.getOrDefault(emptyList())
            scanResults = found
            scanning = false
            if (found.isEmpty()) notice = "В сети не найдено устройств с открытым ADB. Проверьте, что ТВ в той же Wi-Fi сети и отладка по сети включена."
        }
    }

    fun connect() {
        val host = ip.trim()
        if (host.isEmpty()) { notice = "Введите IP-адрес телевизора"; return }
        prefs.edit().putString("ip", host).putString("port", port).apply()
        conn = ConnState.CONNECTING
        connMessage = "Подключаюсь к $host… Если на ТВ появится окно «Разрешить отладку?» — отметьте «Всегда» и нажмите «ОК»."
        viewModelScope.launch {
            val result = runCatching { adb.connect(host, port.toIntOrNull() ?: 5555) }
            if (result.getOrDefault(false)) {
                conn = ConnState.CONNECTED
                connMessage = ""
                journal("ПОДКЛЮЧЕНО")
                terminal += "\n— Подключено к $host —\n"
                aiPicks = emptyMap()
                autoSelectPending = true
                loadDevice()
                loadApps()
            } else {
                conn = ConnState.DISCONNECTED
                val err = result.exceptionOrNull()
                connMessage = "Не удалось подключиться: " + when {
                    err == null -> "ТВ не подтвердил подключение (нажмите «Разрешить» на ТВ и попробуйте ещё раз)."
                    err is java.net.ConnectException -> "порт закрыт. Включите на ТВ «Отладку по сети» / «ADB по сети»."
                    err is java.net.SocketTimeoutException -> "нет ответа. Проверьте IP и что ТВ включён и в той же сети."
                    err.javaClass.simpleName.contains("Pairing") ->
                        "этот ТВ требует сопряжения по коду. Включите обычную «Отладку по сети» (порт 5555) или один раз выполните «adb tcpip 5555» с компьютера."
                    else -> err.message ?: err.javaClass.simpleName
                }
                journal("НЕ ПОДКЛЮЧИЛОСЬ к $host: ${err?.javaClass?.simpleName ?: "нет подтверждения"} ${err?.message.orEmpty().take(100)}")
            }
        }
    }

    fun disconnect() {
        viewModelScope.launch {
            adb.disconnect()
            conn = ConnState.DISCONNECTED
            device = null
            apps = emptyList()
            selected = emptySet()
            aiPicks = emptyMap()
        }
    }

    private suspend fun sh(cmd: String): String = adb.shell(cmd)

    private suspend fun loadDevice() {
        runCatching {
            val props = listOf(
                "ro.product.manufacturer", "ro.product.brand", "ro.product.model",
                "ro.build.version.release", "ro.build.version.sdk", "ro.build.display.id",
                "ro.board.platform", "ro.hardware",
            )
            val raw = sh(props.joinToString("; ") { "echo \"$it=\$(getprop $it)\"" })
            val map = raw.lines().mapNotNull { line ->
                val i = line.indexOf('='); if (i > 0) line.substring(0, i) to line.substring(i + 1).trim() else null
            }.toMap()
            val mem = sh("cat /proc/meminfo").lines().associate { l ->
                l.substringBefore(':').trim() to (l.substringAfter(':').trim().substringBefore(' ').toLongOrNull() ?: 0L)
            }
            val memText = "ОЗУ ${gb(mem["MemTotal"])}, свободно ${gb(mem["MemAvailable"])}"
            val df = sh("df -h /data 2>/dev/null | tail -1").trim().split(Regex("\\s+"))
            val storage = if (df.size >= 4) "Память ${df[1]}, свободно ${df[3]}" else "Память: нет данных"
            device = DeviceInfo(
                brand = map["ro.product.manufacturer"].orEmpty().ifEmpty { map["ro.product.brand"].orEmpty() }
                    .replaceFirstChar { it.uppercase() },
                model = map["ro.product.model"].orEmpty(),
                android = map["ro.build.version.release"].orEmpty(),
                sdk = map["ro.build.version.sdk"].orEmpty(),
                build = map["ro.build.display.id"].orEmpty(),
                platform = map["ro.board.platform"].orEmpty().ifEmpty { map["ro.hardware"].orEmpty() },
                memory = memText,
                storage = storage,
            )
            device?.let { journal("ТВ: ${it.title}, Android ${it.android}, прошивка ${it.build}, ${it.platform}") }
        }.onFailure { notice = "Не удалось прочитать данные ТВ: ${it.message}" }
    }

    private fun gb(kb: Long?): String = when {
        kb == null || kb == 0L -> "?"
        kb >= 1024 * 1024 -> String.format(Locale.US, "%.1f ГБ", kb / 1024.0 / 1024.0)
        else -> "${kb / 1024} МБ"
    }

    private fun parsePkgs(s: String): Set<String> =
        s.lines().map { it.trim() }.filter { it.startsWith("package:") }
            .map { it.removePrefix("package:").trim() }.filter { it.isNotEmpty() }.toSet()

    fun loadApps() {
        if (conn != ConnState.CONNECTED) return
        loadingApps = true
        viewModelScope.launch {
            runCatching {
                val system = parsePkgs(sh("pm list packages -s"))
                val third = parsePkgs(sh("pm list packages -3"))
                // Удалённые приложения, которые ставил сам пользователь (их Android удаляет полностью)
                val thirdAll = parsePkgs(sh("pm list packages -3 -u")) + third
                val disabled = parsePkgs(sh("pm list packages -d"))
                val withRemoved = parsePkgs(sh("pm list packages -u"))
                val installed = system + third
                val removed = withRemoved - installed
                saveDeviceSnapshot(system, third, disabled, removed)
                checkReturned(installed, disabled)
                apps = (installed + removed).sorted().map { p ->
                    AppEntry(
                        pkg = p,
                        system = p !in thirdAll,
                        state = when (p) {
                            in removed -> AppState.REMOVED
                            in disabled -> AppState.DISABLED
                            else -> AppState.ENABLED
                        },
                        junk = JunkDb.lookup(p),
                    )
                }
                selected = selected.filter { s -> apps.any { it.pkg == s && it.state == AppState.ENABLED } }.toSet()
                if (autoSelectPending) {
                    // Сразу после подключения отмечаем всё, что рекомендуем удалить
                    autoSelectPending = false
                    selected = groupOf(Group.REMOVE).map { it.pkg }.toSet()
                    if (aiAuto && aiReady) askAi(silent = true)
                }
            }.onFailure { notice = "Не удалось получить список приложений: ${it.message}" }
            loadingApps = false
        }
    }

    /** Список приложений каждого ТВ сохраняется на телефоне — по нему потом пополняется база «мусора». */
    private fun saveDeviceSnapshot(system: Set<String>, third: Set<String>, disabled: Set<String>, removed: Set<String>) {
        val d = device ?: return
        runCatching {
            val dir = java.io.File(getApplication<Application>().filesDir, "devices").apply { mkdirs() }
            val name = "${d.brand}_${d.model}".replace(Regex("[^A-Za-z0-9А-Яа-я_.-]"), "_")
            java.io.File(dir, "$name.txt").writeText(buildString {
                appendLine("# ${d.title} | Android ${d.android} | ${d.build} | ${d.platform}")
                (system + third + removed).sorted().forEach { p ->
                    val tag = when (p) { in removed -> "removed"; in disabled -> "disabled"; in third -> "user"; else -> "system" }
                    appendLine("$tag $p")
                }
            })
        }
    }

    fun toggle(pkg: String) {
        selected = if (pkg in selected) selected - pkg else selected + pkg
    }

    fun setGroupSelected(g: Group, on: Boolean) {
        val pkgs = groupOf(g).filter { it.state == AppState.ENABLED }.map { it.pkg }.toSet()
        selected = if (on) selected + pkgs else selected - pkgs
    }

    fun effectiveRisk(a: AppEntry): Risk? {
        val r1 = a.junk?.risk
        val r2 = aiPicks[a.pkg]?.risk
        return listOfNotNull(r1, r2).maxByOrNull { it.ordinal }
    }

    fun groupFor(a: AppEntry): Group {
        if (a.state != AppState.ENABLED) return Group.OFF
        val risk = effectiveRisk(a)
        val ai = aiPicks[a.pkg]
        return when {
            risk == Risk.DANGER -> Group.KEEP
            ai != null && ai.action == "keep" -> Group.KEEP
            // Кинотеатр, который клиент поставил сам, без спроса не отмечаем
            risk == Risk.SAFE && !a.system && a.junk?.keepIfUserInstalled == true -> Group.MAYBE
            risk == Risk.SAFE && (ai == null || ai.action != "keep") -> Group.REMOVE
            risk == Risk.CAUTION -> Group.MAYBE
            !a.system -> Group.MAYBE
            else -> Group.KEEP
        }
    }

    fun groupOf(g: Group): List<AppEntry> = apps.filter { groupFor(it) == g }
        .sortedBy { it.look.title.lowercase() }

    fun askAi(silent: Boolean = false) {
        val d = device ?: return
        if (!aiReady) { notice = "Сначала включите ИИ: вкладка «ИИ» → «Настройки»"; return }
        if (aiBusy) return
        aiBusy = true
        viewModelScope.launch {
            runCatching {
                engine().recommend(d.summary, apps.filter { it.state != AppState.REMOVED }.map { it.pkg to it.system })
            }.onSuccess { picks ->
                val before = groupOf(Group.REMOVE).map { it.pkg }.toSet()
                aiPicks = picks
                val after = groupOf(Group.REMOVE).map { it.pkg }.toSet()
                // Новые рекомендации ИИ сразу отмечаем, а то, что ИИ велел оставить, — снимаем
                selected = (selected - (before - after)) + (after - before)
                if (!silent) notice = "ИИ проверил список для ${d.title}: советы по ${picks.size} приложениям."
            }.onFailure { if (!silent) notice = "Ошибка ИИ: ${it.message}" else connMessage = "ИИ-подбор не сработал: ${it.message}" }
            aiBusy = false
        }
    }

    /** action: "disable" | "uninstall" */
    fun applyToSelected(action: String) {
        val pkgs = selected.toList()
        if (pkgs.isEmpty()) return
        busyAction = true
        viewModelScope.launch {
            var ok = 0
            var disabledInstead = 0
            val failed = mutableListOf<String>()
            fun isOk(out: String) = out.contains("Success", true) || out.contains("new state: disabled", true)
            for (p in pkgs) {
                val title = AppLooks.of(p, JunkDb.lookup(p)).title
                if (action == "uninstall") {
                    val out = runCatching { sh("pm uninstall -k --user 0 $p 2>&1") }.getOrElse { it.message ?: "ошибка" }
                    if (isOk(out)) {
                        ok++
                        guard(p, true)
                        journal("УДАЛЕНО $p → ок")
                        continue
                    }
                    // ТВ не дал удалить (защищённое приложение) — пробуем хотя бы отключить
                    val out2 = runCatching { sh("pm disable-user --user 0 $p 2>&1") }.getOrElse { it.message ?: "ошибка" }
                    if (isOk(out2)) {
                        disabledInstead++
                        guard(p, true)
                        journal("УДАЛЕНО $p → не дал удалить (${out.trim().take(80)}), ОТКЛЮЧЕНО")
                    } else {
                        failed += "$title: ${out.trim().take(100)}"
                        journal("УДАЛЕНО $p → ${out.trim().take(120)}; отключить тоже нельзя: ${out2.trim().take(80)}")
                    }
                } else {
                    val out = runCatching { sh("pm disable-user --user 0 $p 2>&1") }.getOrElse { it.message ?: "ошибка" }
                    if (isOk(out)) { ok++; guard(p, true) } else failed += "$title: ${out.trim().take(100)}"
                    journal("ОТКЛЮЧЕНО $p → ${if (isOk(out)) "ок" else out.trim().take(120)}")
                }
            }
            selected = emptySet()
            busyAction = false
            notice = buildString {
                append(if (action == "uninstall") "Удалено" else "Отключено")
                append(": $ok из ${pkgs.size}.")
                if (disabledInstead > 0) append("\nЕщё $disabledInstead ТВ не дал удалить — они отключены (на экране их не будет).")
                if (failed.isNotEmpty()) append("\n\nНе получилось:\n" + failed.joinToString("\n"))
                append("\n\nВернуть можно в группе «Отключённые и удалённые». После чистки перезагрузите ТВ и проверьте пульт и главный экран.")
            }
            loadApps()
        }
    }

    fun restore(a: AppEntry) {
        busyAction = true
        viewModelScope.launch {
            val cmd = if (a.state == AppState.REMOVED)
                "cmd package install-existing --user 0 ${a.pkg} 2>&1 || pm install-existing --user 0 ${a.pkg} 2>&1"
            else "pm enable --user 0 ${a.pkg} 2>&1"
            val out = runCatching { sh(cmd) }.getOrElse { it.message ?: "ошибка" }
            // Проверяем по факту: ТВ иногда пишет «installed», хотя приложения уже нет
            val back = runCatching {
                if (a.state == AppState.REMOVED) sh("pm path ${a.pkg} 2>/dev/null").contains("package:")
                else !parsePkgs(sh("pm list packages -d")).contains(a.pkg)
            }.getOrDefault(false)
            if (back) guard(a.pkg, false)
            journal("ВОЗВРАЩЕНО ${a.pkg} → ${if (back) "ок" else "не вернулось: " + out.trim().take(100)}")
            busyAction = false
            notice = "${a.look.title}: " + when {
                back -> "возвращено ✅"
                !a.system -> "это приложение ставил пользователь, и Android удалил его полностью. " +
                    "Вернуть можно только установкой заново: вкладка «Установка» → выберите его APK."
                else -> "не удалось вернуть. Ответ ТВ: ${out.trim().take(150)}"
            }
            loadApps()
        }
    }

    fun rebootTv() {
        viewModelScope.launch {
            // ТВ записывает список отключённых приложений с задержкой ~10 с.
            // Если перезагрузить сразу после чистки, часть изменений откатится.
            notice = "Сохраняю изменения на ТВ. Через 15 секунд он перезагрузится."
            runCatching { sh("sync") }
            kotlinx.coroutines.delay(15_000)
            runCatching { sh("sync; reboot") }
            journal("ПЕРЕЗАГРУЗКА ТВ")
            adb.disconnect()
            conn = ConnState.DISCONNECTED
            device = null
            apps = emptyList()
            connMessage = "ТВ перезагружается. Через минуту нажмите «Подключиться» снова."
        }
    }

    // ---------- Защита от возврата ----------

    private fun deviceKey(): String = device?.let { "${it.brand}_${it.model}" }?.takeIf { it.isNotBlank() && it != "_" } ?: ip

    private fun guarded(): Set<String> = guardPrefs.getStringSet(deviceKey(), emptySet())?.toSet() ?: emptySet()

    private fun guard(pkg: String, on: Boolean) {
        val now = guarded().let { if (on) it + pkg else it - pkg }
        guardPrefs.edit().putStringSet(deviceKey(), now).apply()
    }

    /** Кто поставил/обновил приложение и когда — по этому видно, кто его вернул. */
    private suspend fun whoInstalled(pkg: String): String = runCatching {
        sh("dumpsys package $pkg | grep -E 'installerPackageName|lastUpdateTime|versionName|enabled=' | head -6")
            .lines().map { it.trim() }.filter { it.isNotEmpty() }
            .joinToString("; ") { l ->
                if (l.startsWith("User 0:")) "enabled=" + l.substringAfter("enabled=").substringBefore(' ') else l
            }
    }.getOrDefault("нет данных")

    private suspend fun checkReturned(installed: Set<String>, disabled: Set<String>) {
        val back = guarded().filter { it in installed && it !in disabled }.sorted()
        returned = back
        for (p in back) if (reportedReturned.add(p)) journal("ВЕРНУЛОСЬ $p → ${whoInstalled(p)}")
    }

    /** Убрать вернувшиеся приложения снова. Удаление их не удержало — теперь отключаем:
     *  отключённое приложение остаётся «установленным», и система не ставит его заново. */
    fun removeReturnedAgain() {
        val pkgs = returned
        if (pkgs.isEmpty()) return
        busyAction = true
        viewModelScope.launch {
            var ok = 0
            for (p in pkgs) {
                val out = runCatching { sh("pm disable-user --user 0 $p 2>&1") }.getOrElse { it.message ?: "ошибка" }
                val good = out.contains("disabled", true)
                if (good) ok++
                journal("СНОВА ОТКЛЮЧЕНО $p → ${if (good) "ок" else out.trim().take(120)}")
            }
            reportedReturned.removeAll(pkgs.toSet())
            busyAction = false
            notice = "Снова отключено: $ok из ${pkgs.size}. Перезагрузите ТВ кнопкой «Перезагрузить» и через день " +
                "подключитесь ещё раз — ТелеДок проверит, не вернулись ли они."
            loadApps()
        }
    }

    /** Отчёт для разработчика: ТВ, журнал и что сейчас с убранными приложениями. */
    suspend fun buildReport(): String = buildString {
        appendLine("ТелеДок ${BuildConfig.VERSION_NAME} — отчёт")
        appendLine("Телефон: ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}, Android ${android.os.Build.VERSION.RELEASE}")
        device?.let { appendLine("ТВ: ${it.title} | Android ${it.android} (SDK ${it.sdk}) | ${it.build} | ${it.platform}") }
        if (conn == ConnState.CONNECTED) {
            val g = guarded().sorted()
            appendLine("\n== Убранные приложения сейчас (${g.size}) ==")
            for (p in g) appendLine("$p: ${if (sh("pm path $p 2>/dev/null").contains("package:")) whoInstalled(p) else "удалено"}")
            appendLine("\n== Системные установщики и обновлялки ==")
            appendLine(runCatching {
                sh("pm list packages | grep -i -E 'setup|market|store|update|ota|vending|installer' | sed 's/package://' | sort")
            }.getOrDefault("").trim())
        } else appendLine("\n(ТВ не подключён — состояние приложений не проверено)")
        appendLine("\n== Журнал (последние 400 строк) ==")
        append(runCatching { journalFile.readLines().takeLast(400).joinToString("\n") }.getOrDefault("пусто"))
    }

    private fun journal(line: String) {
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())
        val dev = device?.title ?: ip
        runCatching { journalFile.appendText("$time [$dev $ip] $line\n") }
    }

    fun readJournal(): String = runCatching { journalFile.readText() }.getOrDefault("").ifEmpty { "Журнал пуст" }

    // ================= Установка =================

    fun addApks(uris: List<Uri>) {
        val cr = getApplication<Application>().contentResolver
        uris.forEach { uri ->
            var name = uri.lastPathSegment ?: "app.apk"
            var size = -1L
            runCatching {
                cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                    if (c.moveToFirst()) {
                        c.getString(0)?.let { name = it }
                        if (!c.isNull(1)) size = c.getLong(1)
                    }
                }
            }
            if (installs.none { it.uri == uri }) installs.add(InstallItem(uri, name, size, "готов к установке"))
        }
    }

    // ================= Каталог: скачать и поставить =================

    /** Состояние скачивания по названию приложения: текст и прогресс 0..1 (или -1, если неизвестно). */
    val catalogState = mutableStateMapOf<String, Pair<String, Float>>()

    fun installedOnTv(pkg: String?): Boolean = pkg != null && apps.any { it.pkg == pkg && it.state != AppState.REMOVED }

    /** Скачивает свежую версию и ставит на ТВ (если подключено), иначе оставляет в очереди. */
    fun downloadAndInstall(title: String, source: ApkSource) {
        if (catalogState[title]?.first?.startsWith("скачиваю") == true) return
        catalogState[title] = "ищу свежую версию…" to -1f
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val r = Catalog.resolve(source)
                    val dir = File(getApplication<Application>().cacheDir, "apks").apply { mkdirs() }
                    val file = File(dir, r.fileName.replace(Regex("[^A-Za-z0-9._-]"), "_"))
                    Catalog.download(r.url, file) { done, total ->
                        val p = if (total > 0) done.toFloat() / total else -1f
                        val mb = String.format(Locale.US, "%.1f", done / 1024.0 / 1024.0)
                        viewModelScope.launch(Dispatchers.Main) {
                            catalogState[title] = "скачиваю… $mb МБ${if (p >= 0) " (${(p * 100).toInt()}%)" else ""}" to p
                        }
                    }
                    file
                }
            }
            result.onSuccess { file ->
                journal("СКАЧАНО $title → ${file.name}")
                val uri = Uri.fromFile(file)
                installs.removeAll { it.uri == uri }
                installs.add(InstallItem(uri, "$title · ${file.name}", file.length(), "скачано, готов к установке"))
                if (conn == ConnState.CONNECTED && !installing) {
                    catalogState[title] = "скачано, ставлю на ТВ…" to 1f
                    installAll()
                } else {
                    catalogState[title] = "скачано — подключитесь к ТВ и нажмите «Установить»" to 1f
                }
            }.onFailure {
                catalogState[title] = "не скачалось: ${it.message ?: it.javaClass.simpleName}" to 0f
            }
        }
    }

    fun removeInstall(item: InstallItem) {
        if (installing) return
        installs.remove(item)
        if (item.uri.scheme == "file") runCatching { File(item.uri.path!!).delete() }
    }

    fun installAll() {
        if (conn != ConnState.CONNECTED) { notice = "Сначала подключитесь к ТВ"; return }
        if (installing) return
        installing = true
        val cr = getApplication<Application>().contentResolver
        viewModelScope.launch {
            for (i in installs.indices) {
                val item = installs[i]
                if (item.done && item.ok) continue
                var size = item.size
                if (size <= 0) size = withContext(Dispatchers.IO) { countBytes(item.uri) }
                installs[i] = item.copy(size = size, status = "передаю на ТВ…", progress = 0f, done = false)
                val result = runCatching {
                    adb.installApk(open = { cr.openInputStream(item.uri)!! }, size = size) { sent ->
                        val p = if (size > 0) sent.toFloat() / size else 0f
                        viewModelScope.launch(Dispatchers.Main) {
                            if (i < installs.size) installs[i] = installs[i].copy(progress = p, status = "передаю на ТВ… ${(p * 100).toInt()}%")
                        }
                    }
                }.getOrElse { "Ошибка: ${it.message}" }
                val ok = result.contains("Success")
                journal("УСТАНОВКА ${item.name} → ${result.take(120)}")
                installs[i] = installs[i].copy(
                    status = if (ok) "установлено ✅" else "не установлено: ${explainInstallError(result)}",
                    progress = 1f, done = true, ok = ok,
                )
            }
            installing = false
            loadApps()
        }
    }

    private fun countBytes(uri: Uri): Long = runCatching {
        getApplication<Application>().contentResolver.openInputStream(uri)!!.use { s ->
            val buf = ByteArray(64 * 1024); var total = 0L
            while (true) { val n = s.read(buf); if (n < 0) break; total += n }
            total
        }
    }.getOrDefault(0L)

    private fun explainInstallError(r: String): String = when {
        "INSUFFICIENT_STORAGE" in r -> "на ТВ не хватает памяти"
        "UPDATE_INCOMPATIBLE" in r -> "уже стоит версия с другой подписью — сначала удалите старую"
        "NO_MATCHING_ABIS" in r -> "приложение не для этого процессора (нужна версия armeabi-v7a/arm64)"
        "OLDER_SDK" in r -> "приложение требует более новый Android"
        "VERSION_DOWNGRADE" in r -> "на ТВ уже стоит более новая версия"
        "INVALID_APK" in r || "PARSE" in r -> "файл повреждён или это не APK"
        else -> r.trim().take(150)
    }

    // ================= Терминал =================

    fun runTerminal(input: String) {
        val cmd = input.trim()
        if (cmd.isEmpty()) return
        if (history.lastOrNull() != cmd) history.add(cmd)
        if (cmd == "clear" || cmd == "cls") { terminal = ""; return }
        if (conn != ConnState.CONNECTED) { terminal += "\nНет подключения к ТВ.\n"; return }
        val danger = DangerCheck.check(cmd)
        if (danger != null) {
            // Опасные команды из терминала тоже подтверждаются
            val answer = CompletableDeferred<Boolean>()
            pending = PendingCommand(CommandRequest(cmd, "Команда введена вручную в терминале", "", danger), answer)
            viewModelScope.launch { if (answer.await()) execTerminal(cmd) else appendTerm("\n(отменено)\n") }
            return
        }
        execTerminal(cmd)
    }

    private fun execTerminal(cmd: String) {
        terminalRunning = true
        appendTerm("\n$cwd $ $cmd\n")
        viewModelScope.launch {
            val marker = "__CWD__:"
            val wrapped = "cd '${cwd.replace("'", "")}' 2>/dev/null; $cmd 2>&1; printf '\\n$marker%s' \"\$(pwd)\""
            val buffer = StringBuilder()
            var shown = 0
            // Показываем вывод, но придерживаем хвост, чтобы служебная метка папки не попала на экран
            fun flush(final: Boolean) {
                val all = buffer.toString()
                val visible = when {
                    marker in all -> all.substringBefore(marker)
                    final -> all
                    else -> all.dropLast(marker.length)
                }
                if (visible.length > shown) {
                    appendTerm(visible.substring(shown))
                    shown = visible.length
                }
            }
            runCatching {
                adb.shell(wrapped) { chunk ->
                    viewModelScope.launch(Dispatchers.Main) { buffer.append(chunk); flush(false) }
                }
            }.onFailure { appendTerm("\nОшибка: ${it.message}\n") }
            flush(true)
            val all = buffer.toString()
            if (marker in all) {
                cwd = all.substringAfterLast(marker).trim().ifEmpty { cwd }
                // Убираем перевод строки, который добавлен перед меткой
                if (terminal.endsWith("\n")) terminal = terminal.dropLast(1)
            }
            if (!terminal.endsWith("\n")) appendTerm("\n")
            terminalRunning = false
        }
    }

    fun stopTerminal() {
        adb.stopRunning()
        appendTerm("\n^C\n")
    }

    private fun appendTerm(s: String) {
        val t = terminal + s
        terminal = if (t.length > 200_000) t.takeLast(150_000) else t
    }

    // ================= ИИ-помощник =================

    fun sendChat(text: String) {
        val msg = text.trim()
        if (msg.isEmpty() || chatBusy) return
        if (!aiReady) { notice = "Включите ИИ в «Настройках» на этой вкладке"; return }
        chat.add(ChatItem.User(msg))
        val termTail = terminal.takeLast(4000)
        val userText = if (conn == ConnState.CONNECTED && termTail.isNotBlank())
            "$msg\n\n[Последний вывод терминала, для справки]\n$termTail" else msg
        chatBusy = true
        viewModelScope.launch {
            runCatching {
                engine().send(
                    userText = userText,
                    system = AiPrompts.system(device),
                    onText = { t -> chat.add(ChatItem.Assistant(t)) },
                    execute = { req -> executeFromAi(req) },
                )
            }.onFailure { chat.add(ChatItem.Assistant("⚠️ Ошибка: ${it.message ?: it.javaClass.simpleName}")) }
            chatBusy = false
        }
    }

    fun clearChat() {
        if (chatBusy) return
        chat.clear()
        engine?.reset()
    }

    private suspend fun executeFromAi(req: CommandRequest): String {
        val idx = chat.size
        chat.add(ChatItem.Command(req, "ждёт подтверждения"))
        val answer = CompletableDeferred<Boolean>()
        pending = PendingCommand(req, answer)
        if (!answer.await()) {
            chat[idx] = ChatItem.Command(req, "отклонено мастером")
            return "Мастер отказался выполнять эту команду. Не повторяй её; спроси, что сделать иначе."
        }
        if (conn != ConnState.CONNECTED) {
            chat[idx] = ChatItem.Command(req, "нет подключения")
            return "Ошибка: телевизор не подключён."
        }
        chat[idx] = ChatItem.Command(req, "выполняется…")
        appendTerm("\n[ИИ] $ ${req.command}\n")
        val out = runCatching { adb.shell("${req.command} 2>&1") }.getOrElse { "Ошибка выполнения: ${it.message}" }
        appendTerm(out + if (out.endsWith("\n")) "" else "\n")
        if (req.danger != null) journal("ИИ-команда: ${req.command} → ${out.trim().take(120)}")
        chat[idx] = ChatItem.Command(req, "выполнено", out)
        return out
    }

    fun answerPending(yes: Boolean) {
        val p = pending ?: return
        pending = null
        p.answer.complete(yes)
    }

    override fun onCleared() {
        adb.stopRunning()
    }
}
