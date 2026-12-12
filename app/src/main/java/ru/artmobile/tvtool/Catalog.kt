package ru.artmobile.tvtool

import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Откуда брать свежую версию приложения. */
sealed class ApkSource {
    /** Последний выпуск на GitHub. [prefer] — по порядку: какой файл брать, если их несколько. */
    data class GitHub(val repo: String, val prefer: List<String> = listOf("universal", "armeabi-v7a", "")) : ApkSource()

    /** Страница со списком файлов: берём ссылку по шаблону с самой новой версией. */
    data class Page(val url: String, val pattern: String) : ApkSource()

    /** Постоянная прямая ссылка. */
    data class Direct(val url: String) : ApkSource()
}

data class CatalogApp(
    val title: String,
    val emoji: String,
    val description: String,
    val pkg: String?,
    val source: ApkSource,
    val site: String,
)

/**
 * Каталог проверенных приложений для ТВ. Только официальные источники разработчиков.
 * Ссылки проверены 09.12.2026.
 */
object Catalog {
    val apps = listOf(
        CatalogApp(
            "SmartTube", "▶️", "YouTube для ТВ без рекламы, с SponsorBlock и 4K",
            "com.teamsmart.videomanager.tv",
            ApkSource.GitHub("yuliskov/SmartTube"), "github.com/yuliskov/SmartTube",
        ),
        CatalogApp(
            "ByeByeDPI", "🛡", "Обход замедления YouTube и блокировок провайдера (локально, без VPN-сервера)",
            "io.github.romanvht.byedpi",
            ApkSource.GitHub("romanvht/ByeByeDPI"), "github.com/romanvht/ByeByeDPI",
        ),
        CatalogApp(
            "Projectivy Launcher", "🏠", "Чистый главный экран без рекламы, вместо заводского",
            "com.spocky.projengmenu",
            ApkSource.GitHub("spocky/miproja1"), "github.com/spocky/miproja1",
        ),
        CatalogApp(
            "RuStore для ТВ", "🛒", "Официальный магазин: Кинопоиск, Wink, Okko, Иви, Premier, Кион и др.",
            null,
            ApkSource.Direct("https://static.rustore.ru/release/RuStoreTV.apk"), "rustore.ru",
        ),
        CatalogApp(
            "VLC", "🎬", "Плеер для любых видео и музыки с флешки и по сети",
            "org.videolan.vlc",
            ApkSource.Page("https://get.videolan.org/vlc-android/last/", """VLC-Android-([\d.]+)-armeabi-v7a\.apk"""),
            "videolan.org",
        ),
        CatalogApp(
            "Kodi", "📺", "Медиацентр: фильмы с флешки и домашнего сервера, IPTV",
            "org.xbmc.kodi",
            ApkSource.Page("https://mirrors.kodi.tv/releases/android/arm/", """kodi-([\d.]+)-[A-Za-z]+-armeabi-v7a\.apk"""),
            "kodi.tv",
        ),
        CatalogApp(
            "TV Bro", "🌐", "Браузер для управления пультом",
            "com.phlox.tvwebbrowser",
            ApkSource.GitHub("truefedex/tv-bro", listOf("geckoIncluded-armeabi-v7a", "generic-geckoExcluded")),
            "github.com/truefedex/tv-bro",
        ),
        CatalogApp(
            "Aerial Views", "🌄", "Красивая заставка с видами (как на Apple TV)",
            "com.neilturner.aerialviews",
            ApkSource.GitHub("theothernt/AerialViews"), "github.com/theothernt/AerialViews",
        ),
        CatalogApp(
            "F-Droid", "🧩", "Магазин бесплатных приложений с открытым кодом",
            "org.fdroid.fdroid",
            ApkSource.Direct("https://f-droid.org/F-Droid.apk"), "f-droid.org",
        ),
    )

    data class Resolved(val url: String, val fileName: String)

    /** Находит ссылку на свежий файл. Работает в фоне (сеть). */
    fun resolve(src: ApkSource): Resolved = when (src) {
        is ApkSource.Direct -> Resolved(src.url, fileNameOf(src.url))
        is ApkSource.GitHub -> {
            val json = JSONObject(get("https://api.github.com/repos/${src.repo}/releases/latest"))
            val assets = json.getJSONArray("assets")
            val apks = (0 until assets.length()).map { assets.getJSONObject(it) }
                .filter { it.getString("name").endsWith(".apk", ignoreCase = true) }
            val pick = pickAsset(apks.map { it.getString("name") }, src.prefer)
                ?: throw IllegalStateException("в последнем выпуске нет файла .apk")
            val a = apks.first { it.getString("name") == pick }
            Resolved(a.getString("browser_download_url"), pick)
        }
        is ApkSource.Page -> {
            val html = get(src.url)
            val re = Regex(src.pattern)
            val best = re.findAll(html).map { it.value to it.groupValues[1] }.distinct()
                .maxWithOrNull { a, b -> compareVersions(a.second, b.second) }
                ?: throw IllegalStateException("на странице не нашлась ссылка на APK")
            Resolved(URL(URL(src.url), best.first).toString(), best.first)
        }
    }

    /** Выбор файла: первый подходящий по списку предпочтений (пустая строка — любой). */
    fun pickAsset(names: List<String>, prefer: List<String>): String? {
        for (p in prefer) names.firstOrNull { p.isEmpty() || it.contains(p, ignoreCase = true) }?.let { return it }
        return null
    }

    /** Сравнение версий вида 21.3 / 3.7.1 по числам. */
    fun compareVersions(a: String, b: String): Int {
        val x = a.split('.').map { it.toIntOrNull() ?: 0 }
        val y = b.split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) {
            val c = (x.getOrElse(i) { 0 }).compareTo(y.getOrElse(i) { 0 })
            if (c != 0) return c
        }
        return 0
    }

    fun fileNameOf(url: String): String =
        url.substringBefore('?').substringAfterLast('/').ifBlank { "app.apk" }.let { if (it.endsWith(".apk", true)) it else "$it.apk" }

    /** Скачивает файл (с переходами по редиректам, в т.ч. http→https). */
    fun download(url: String, to: File, onProgress: (done: Long, total: Long) -> Unit) {
        val conn = open(url)
        val total = conn.contentLengthLong
        val tmp = File(to.path + ".part")
        conn.inputStream.use { input ->
            tmp.outputStream().use { out ->
                val buf = ByteArray(64 * 1024)
                var done = 0L
                var last = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    done += n
                    if (done - last > 256 * 1024) { onProgress(done, total); last = done }
                }
                onProgress(done, total)
            }
        }
        // Проверка, что это действительно APK (zip начинается с «PK»)
        val head = tmp.inputStream().use { s -> ByteArray(2).also { s.read(it) } }
        if (head[0] != 'P'.code.toByte() || head[1] != 'K'.code.toByte()) {
            tmp.delete()
            throw IllegalStateException("по ссылке не APK-файл (возможно, страница сайта)")
        }
        to.delete()
        tmp.renameTo(to)
    }

    private fun get(url: String): String = open(url).inputStream.bufferedReader().use { it.readText() }

    private fun open(start: String): HttpURLConnection {
        var url = start
        repeat(8) {
            val c = URL(url).openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = 15_000
            c.readTimeout = 30_000
            c.setRequestProperty("User-Agent", "TeleDok/1.0 (Android)")
            c.setRequestProperty("Accept", "*/*")
            val code = c.responseCode
            if (code in 300..399) {
                val loc = c.getHeaderField("Location") ?: throw IllegalStateException("редирект без адреса")
                url = URL(URL(url), loc).toString()
                c.disconnect()
                return@repeat
            }
            if (code !in 200..299) throw IllegalStateException("сайт ответил $code")
            return c
        }
        throw IllegalStateException("слишком много переадресаций")
    }
}
