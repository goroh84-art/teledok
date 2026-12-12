package ru.artmobile.tvtool

import android.annotation.SuppressLint
import android.content.ClipboardManager
import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.delay
import org.json.JSONArray

/** Поиск ID каталога и секретного ключа Yandex Cloud в тексте (странице, адресе, буфере обмена). */
object YandexFinder {
    // ID каталога: b1g + 17 символов (всего 20)
    private val FOLDER = Regex("""\bb1g[a-z0-9]{17}\b""")
    // Секретная часть API-ключа Yandex Cloud начинается с AQVN
    private val KEY = Regex("""\bAQVN[A-Za-z0-9_\-]{30,}""")

    private val FOLDER_IN_URL = Regex("""(?:folders?/|folderId=|folder_id=)(b1g[a-z0-9]{17})(?![a-z0-9])""")

    fun folder(text: String): String? = FOLDER.find(text)?.value

    /** Все похожие ID (у облака и каталога одинаковое начало) — каталог из адреса идёт первым. */
    fun folders(text: String): List<String> =
        (FOLDER_IN_URL.findAll(text).map { it.groupValues[1] } + FOLDER.findAll(text).map { it.value }).distinct().toList()
    fun key(text: String): String? = KEY.find(text)?.value
}

/**
 * Вход в Yandex AI Studio прямо в приложении (своим Яндекс ID).
 * Пароль человек вводит сам на странице Яндекса. Приложение только смотрит,
 * не появились ли на странице ID каталога и новый API-ключ, и забирает их.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun YandexConnectDialog(onFound: (folders: List<String>, key: String) -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    val candidates = remember { mutableStateListOf<String>() }
    val folder: String? = candidates.firstOrNull()
    var key by remember { mutableStateOf<String?>(null) }
    var web by remember { mutableStateOf<WebView?>(null) }
    var loading by remember { mutableStateOf(true) }

    fun scan(text: String) {
        YandexFinder.folders(text).forEach { if (it !in candidates) candidates.add(it) }
        if (key == null) YandexFinder.key(text)?.let { key = it }
    }

    // Каждые полторы секунды смотрим адрес, текст страницы, поля и буфер обмена
    LaunchedEffect(web) {
        val w = web ?: return@LaunchedEffect
        val clip = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        while (true) {
            scan(w.url.orEmpty())
            w.evaluateJavascript(
                """(function(){var t=[document.body?document.body.innerText:''];
                   document.querySelectorAll('input,textarea').forEach(function(e){t.push(e.value||'')});
                   document.querySelectorAll('a[href]').forEach(function(e){t.push(e.getAttribute('href')||'')});
                   return t.join('\n');})()"""
            ) { res -> runCatching { scan(JSONArray("[$res]").getString(0)) } }
            runCatching { clip.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.let { scan(it) } }
            if (candidates.isNotEmpty() && key != null) {
                delay(2500) // даём странице показать ID каталога, если он ещё не попался
                w.evaluateJavascript("document.body?document.body.innerText:''") { res ->
                    runCatching { scan(JSONArray("[$res]").getString(0)) }
                }
                delay(300)
                onFound(candidates.toList(), key!!)
                return@LaunchedEffect
            }
            delay(1500)
        }
    }

    BackHandler { if (web?.canGoBack() == true) web?.goBack() else onClose() }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = Color(0xFF101418)) {
            Column(Modifier.fillMaxSize().systemBarsPadding()) {
                Column(Modifier.fillMaxWidth().background(Color(0xFF1B2430)).padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Подключение YandexGPT", fontSize = 17.sp, modifier = Modifier.weight(1f), color = Color.White)
                        TextButton(onClick = onClose) { Text("Закрыть") }
                    }
                    Text(
                        "1. Войдите своим Яндекс ID.\n" +
                            "2. Если Яндекс попросит — создайте облако и платёжный аккаунт.\n" +
                            "3. Нажмите «Создать API-ключ» → «Создать».\n" +
                            "Ключ и каталог приложение заберёт само.",
                        fontSize = 12.sp, color = Color.LightGray,
                    )
                    Column(Modifier.padding(top = 6.dp)) {
                        Status("Каталог", folder)
                        Spacer(Modifier.height(6.dp))
                        Status("Ключ", key?.let { it.take(6) + "…" })
                    }
                    if (loading) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 6.dp))
                }
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.setSupportMultipleWindows(false)
                            // AI Studio свёрстан под компьютер (~1200 px). Показываем страницу целиком
                            // и разрешаем увеличивать пальцами — иначе окна в центре уходят за экран.
                            settings.useWideViewPort = true
                            settings.loadWithOverviewMode = true
                            settings.setSupportZoom(true)
                            settings.builtInZoomControls = true
                            settings.displayZoomControls = false
                            // Сайты Яндекса лучше открываются с обычным браузерным заголовком
                            settings.userAgentString = settings.userAgentString.replace("; wv", "")
                            CookieManager.getInstance().setAcceptCookie(true)
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                            webChromeClient = WebChromeClient()
                            webViewClient = object : WebViewClient() {
                                override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                                    loading = true; scan(url)
                                }
                                override fun onPageFinished(view: WebView, url: String) {
                                    loading = false; scan(url)
                                    if (url.contains("aistudio.yandex")) view.evaluateJavascript(DESKTOP_VIEWPORT, null)
                                }
                            }
                            loadUrl("https://aistudio.yandex.cloud/platform/")
                            web = this
                        }
                    },
                )
            }
        }
    }
}

/** Просим страницу считать экран шириной 1200 px — тогда WebView ужмёт её целиком в экран. */
private const val DESKTOP_VIEWPORT = """(function(){var m=document.querySelector('meta[name=viewport]');
if(!m){m=document.createElement('meta');m.name='viewport';document.head.appendChild(m);}
m.content='width=1200, user-scalable=yes';})()"""

@Composable
private fun Status(title: String, value: String?) {
    val ok = value != null
    Text(
        if (ok) "✅ $title: $value" else "⏳ $title: ещё нет",
        fontSize = 12.sp,
        color = if (ok) Color(0xFF69F0AE) else Color(0xFFFFB74D),
        modifier = Modifier.background(Color(0x22FFFFFF), androidx.compose.foundation.shape.RoundedCornerShape(50))
            .padding(horizontal = 10.dp, vertical = 4.dp),
    )
}
