package ru.artmobile.tvtool

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.launch
import java.util.Locale

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Color(0xFF64B5F6),
                    secondary = Color(0xFF81C784),
                    background = Color(0xFF101418),
                    surface = Color(0xFF101418),
                    surfaceVariant = Color(0xFF1C2329),
                )
            ) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { App(viewModel()) }
            }
        }
    }
}

private val Green = Color(0xFF4CAF50)
private val Amber = Color(0xFFFFB300)
private val Red = Color(0xFFE53935)
private val CardBg = Color(0xFF1C2329)

private fun groupColor(g: Group) = when (g) {
    Group.REMOVE -> Green
    Group.MAYBE -> Amber
    Group.KEEP -> Red
    Group.OFF -> Color(0xFF90A4AE)
}

private data class Tab(val title: String, val icon: ImageVector)

@Composable
fun App(vm: AppViewModel) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val tabs = listOf(
        Tab("Чистка", Icons.Filled.Home),
        Tab("Установка", Icons.Filled.Add),
        Tab("Терминал", Icons.Filled.Build),
        Tab("ИИ", Icons.Filled.Face),
    )
    Scaffold(
        bottomBar = {
            NavigationBar(containerColor = CardBg) {
                tabs.forEachIndexed { i, t ->
                    NavigationBarItem(
                        selected = tab == i, onClick = { tab = i },
                        icon = { Icon(t.icon, contentDescription = t.title) },
                        label = { Text(t.title) },
                    )
                }
            }
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            when (tab) {
                0 -> CleanScreen(vm)
                1 -> InstallScreen(vm)
                2 -> TerminalScreen(vm)
                else -> AiScreen(vm)
            }
        }
    }

    vm.pending?.let { PendingDialog(it.req, onAnswer = vm::answerPending) }
    vm.notice?.let { msg ->
        AlertDialog(
            onDismissRequest = { vm.notice = null },
            confirmButton = { TextButton(onClick = { vm.notice = null }) { Text("ОК") } },
            text = { Text(msg) },
        )
    }
}

// ======================== Общие элементы ========================

@Composable
private fun Avatar(emoji: String, color: Color, size: Int = 42) {
    Box(
        Modifier.size(size.dp).clip(CircleShape).background(color.copy(alpha = 0.18f)),
        contentAlignment = Alignment.Center,
    ) { Text(emoji, fontSize = (size * 0.48).sp) }
}

@Composable
private fun Pill(text: String, color: Color = Color(0xFF2E3A44)) {
    Text(
        text, fontSize = 12.sp,
        modifier = Modifier.padding(end = 6.dp, top = 6.dp)
            .background(color, RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 4.dp),
    )
}

@Composable
private fun SmallAction(icon: ImageVector, text: String, onClick: () -> Unit) {
    Column(
        Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, contentDescription = text, tint = MaterialTheme.colorScheme.primary)
        Text(text, fontSize = 11.sp, maxLines = 1, softWrap = false)
    }
}

// ======================== Вкладка «Чистка» ========================

@Composable
fun CleanScreen(vm: AppViewModel) {
    if (vm.conn != ConnState.CONNECTED) {
        ConnectScreen(vm)
        return
    }
    var confirm by remember { mutableStateOf<String?>(null) }
    var showJournal by remember { mutableStateOf(false) }
    var askReboot by remember { mutableStateOf(false) }
    val expanded = remember { mutableStateMapOf(Group.REMOVE to true, Group.MAYBE to true, Group.KEEP to false, Group.OFF to false) }

    Column(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(12.dp)) {
            item {
                DeviceHeader(vm, onJournal = { showJournal = true }, onReboot = { askReboot = true })
                AiStrip(vm)
                if (vm.loadingApps && vm.apps.isEmpty()) {
                    Row(Modifier.padding(24.dp), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(12.dp)); Text("Смотрю, что установлено на ТВ…")
                    }
                }
            }
            Group.entries.forEach { g ->
                val list = vm.groupOf(g)
                if (list.isEmpty()) return@forEach
                item(key = "h_$g") {
                    GroupHeader(g, list, vm, expanded[g] == true) { expanded[g] = !(expanded[g] ?: false) }
                }
                if (expanded[g] == true) {
                    items(list, key = { "${g}_${it.pkg}" }) { a -> AppCard(a, g, vm) }
                }
            }
        }

        if (vm.selected.isNotEmpty()) {
            Surface(color = CardBg, tonalElevation = 8.dp) {
                Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(onClick = { confirm = "disable" }, enabled = !vm.busyAction, modifier = Modifier.weight(1f)) {
                        Text("Отключить")
                    }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = { confirm = "uninstall" }, enabled = !vm.busyAction, modifier = Modifier.weight(1.4f),
                        colors = ButtonDefaults.buttonColors(containerColor = Red),
                    ) {
                        if (vm.busyAction) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White)
                        else { Icon(Icons.Filled.Delete, null); Spacer(Modifier.width(6.dp)); Text("Удалить (${vm.selected.size})") }
                    }
                }
            }
        }
    }

    confirm?.let { action -> ConfirmActionDialog(vm, action) { confirm = null } }
    if (askReboot) {
        AlertDialog(
            onDismissRequest = { askReboot = false },
            title = { Text("Перезагрузить ТВ?") },
            text = { Text("Телевизор перезагрузится, связь пропадёт. Через минуту подключитесь снова.") },
            confirmButton = { Button(onClick = { askReboot = false; vm.rebootTv() }) { Text("Перезагрузить") } },
            dismissButton = { TextButton(onClick = { askReboot = false }) { Text("Отмена") } },
        )
    }
    if (showJournal) {
        AlertDialog(
            onDismissRequest = { showJournal = false },
            confirmButton = { TextButton(onClick = { showJournal = false }) { Text("Закрыть") } },
            title = { Text("Журнал действий") },
            text = {
                SelectionContainer {
                    Text(
                        vm.readJournal(), fontFamily = FontFamily.Monospace, fontSize = 11.sp,
                        modifier = Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState()),
                    )
                }
            },
        )
    }
}

@Composable
private fun ConnectScreen(vm: AppViewModel) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(16.dp))
        Text("📺", fontSize = 64.sp)
        Text("Подключите телевизор", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text("Android TV · Google TV · Яндекс ТВ · Салют ТВ · приставки", color = Color.Gray, fontSize = 13.sp)
        Spacer(Modifier.height(16.dp))

        Card(colors = CardDefaults.cardColors(containerColor = CardBg), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp)) {
                Step("1", "На ТВ: Настройки → Об устройстве → 7 раз нажмите «Сборка»")
                Step("2", "Для разработчиков → включите «Отладка по USB» и «Отладка по сети»")
                Step("3", "Телефон и ТВ — в одной Wi-Fi сети")
            }
        }
        Spacer(Modifier.height(16.dp))

        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = vm.ip, onValueChange = { vm.ip = it }, singleLine = true,
                label = { Text("IP телевизора") }, placeholder = { Text("192.168.1.50") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { vm.connect() }),
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            OutlinedTextField(
                value = vm.port, onValueChange = { vm.port = it.filter(Char::isDigit) }, singleLine = true,
                label = { Text("Порт") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.width(88.dp),
            )
        }
        Spacer(Modifier.height(12.dp))
        Button(
            onClick = vm::connect, enabled = vm.conn != ConnState.CONNECTING,
            modifier = Modifier.fillMaxWidth().height(52.dp),
        ) {
            if (vm.conn == ConnState.CONNECTING) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = Color.White)
                Spacer(Modifier.width(10.dp)); Text("Подключаюсь…")
            } else Text("Подключиться", fontSize = 17.sp)
        }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(onClick = vm::scan, enabled = !vm.scanning, modifier = Modifier.fillMaxWidth().height(48.dp)) {
            Icon(Icons.Filled.Search, null); Spacer(Modifier.width(8.dp))
            Text(if (vm.scanning) "Ищу телевизоры в сети…" else "Найти ТВ в сети")
        }
        if (vm.connMessage.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Text(
                vm.connMessage, fontSize = 13.sp,
                color = if (vm.conn == ConnState.CONNECTING) Amber else Red,
            )
        }
        vm.scanResults.forEach { found ->
            Card(
                colors = CardDefaults.cardColors(containerColor = CardBg),
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp).clickable { vm.ip = found; vm.connect() },
            ) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Avatar("📺", MaterialTheme.colorScheme.primary, 36)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(found, fontWeight = FontWeight.Bold)
                        Text("Найдено устройство с ADB", fontSize = 12.sp, color = Color.Gray)
                    }
                    Text("Подключить", color = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}

@Composable
private fun Step(n: String, text: String) {
    Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(24.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary),
            contentAlignment = Alignment.Center,
        ) { Text(n, color = Color.Black, fontSize = 13.sp, fontWeight = FontWeight.Bold) }
        Spacer(Modifier.width(10.dp))
        Text(text, fontSize = 14.sp)
    }
}

@Composable
private fun DeviceHeader(vm: AppViewModel, onJournal: () -> Unit, onReboot: () -> Unit) {
    val d = vm.device
    Card(colors = CardDefaults.cardColors(containerColor = Color.Transparent), modifier = Modifier.fillMaxWidth()) {
        Column(
            Modifier.background(
                Brush.linearGradient(listOf(Color(0xFF1E3A5F), Color(0xFF1C2329))), RoundedCornerShape(12.dp)
            ).padding(14.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Avatar("📺", MaterialTheme.colorScheme.primary, 48)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(d?.title?.ifBlank { null } ?: "Телевизор", style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("● подключено · ${vm.ip}", color = Green, fontSize = 12.sp)
                }
            }
            if (d != null) {
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    Pill("Android ${d.android}")
                    Pill(d.memory)
                    Pill(d.storage)
                    if (d.platform.isNotBlank()) Pill(d.platform)
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                SmallAction(Icons.Filled.Refresh, "Обновить", vm::loadApps)
                SmallAction(Icons.Filled.List, "Журнал", onJournal)
                SmallAction(Icons.Filled.Settings, "Перезагрузить", onReboot)
                SmallAction(Icons.Filled.Close, "Выйти", vm::disconnect)
            }
        }
    }
}

@Composable
private fun AiStrip(vm: AppViewModel) {
    Row(
        Modifier.fillMaxWidth().padding(top = 10.dp).clip(RoundedCornerShape(10.dp)).background(CardBg)
            .clickable(enabled = !vm.aiBusy) { vm.askAi() }.padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Star, null, tint = Amber)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                when {
                    vm.aiBusy -> "ИИ проверяет список для этой модели…"
                    vm.aiPicks.isNotEmpty() -> "Список проверен ИИ (${vm.aiTitle})"
                    vm.aiReady -> "Проверить список с ИИ"
                    else -> "Подбор с ИИ выключен"
                },
                fontWeight = FontWeight.Medium,
            )
            Text(
                if (vm.aiReady) "ИИ уточнит, что можно удалить именно на этой модели"
                else "Подключите YandexGPT на вкладке «ИИ». Без ИИ работает встроенная база.",
                fontSize = 12.sp, color = Color.Gray,
            )
        }
        if (vm.aiBusy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        else if (vm.aiPicks.isNotEmpty()) Icon(Icons.Filled.Refresh, "Проверить снова", tint = Color.Gray)
    }
}

@Composable
private fun GroupHeader(g: Group, list: List<AppEntry>, vm: AppViewModel, expanded: Boolean, onToggle: () -> Unit) {
    val selectable = list.filter { it.state == AppState.ENABLED }
    val selCount = selectable.count { it.pkg in vm.selected }
    Row(
        Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 4.dp).clickable(onClick = onToggle),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(g.icon, fontSize = 22.sp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(g.title, fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.weight(1f, fill = false))
                Spacer(Modifier.width(8.dp))
                Text(
                    "${list.size}", fontSize = 12.sp, color = Color.Black, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false,
                    modifier = Modifier.background(groupColor(g), RoundedCornerShape(50)).padding(horizontal = 8.dp, vertical = 1.dp),
                )
            }
            Text(g.hint, fontSize = 12.sp, color = Color.Gray)
        }
        if ((g == Group.REMOVE || g == Group.MAYBE) && expanded && selectable.isNotEmpty()) {
            TextButton(onClick = { vm.setGroupSelected(g, selCount < selectable.size) }) {
                Text(if (selCount < selectable.size) "Выбрать все" else "Снять все", fontSize = 12.sp)
            }
        }
        Icon(if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, null, tint = Color.Gray)
    }
}

@Composable
private fun AppCard(a: AppEntry, g: Group, vm: AppViewModel) {
    val ai = vm.aiPicks[a.pkg]
    val checked = a.pkg in vm.selected
    val color = groupColor(g)
    Row(
        Modifier.fillMaxWidth().padding(vertical = 3.dp).clip(RoundedCornerShape(12.dp))
            .background(if (checked) color.copy(alpha = 0.10f) else CardBg)
            .clickable(enabled = a.state == AppState.ENABLED) { vm.toggle(a.pkg) }
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(a.look.icon, color)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(a.look.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val note = listOfNotNull(a.look.note.ifBlank { null }, ai?.reason?.ifBlank { null }?.let { "ИИ: $it" })
                .joinToString(" · ")
            if (note.isNotEmpty()) Text(note, fontSize = 12.sp, color = Color.LightGray, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(a.pkg, fontSize = 10.sp, color = Color.Gray, fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (a.state == AppState.ENABLED) {
            Checkbox(
                checked = checked, onCheckedChange = { vm.toggle(a.pkg) },
                colors = CheckboxDefaults.colors(checkedColor = color),
            )
        } else {
            Column(horizontalAlignment = Alignment.End) {
                Text(a.state.title, fontSize = 11.sp, color = Amber)
                TextButton(onClick = { vm.restore(a) }, enabled = !vm.busyAction) { Text("Вернуть") }
            }
        }
    }
}

@Composable
private fun ConfirmActionDialog(vm: AppViewModel, action: String, onClose: () -> Unit) {
    val chosen = vm.apps.filter { it.pkg in vm.selected }
    val dangerous = chosen.filter { vm.groupFor(it) == Group.KEEP }
    var understood by remember { mutableStateOf(false) }
    val verb = if (action == "uninstall") "Удалить" else "Отключить"
    AlertDialog(
        onDismissRequest = onClose,
        icon = { Icon(Icons.Filled.Delete, null) },
        title = { Text("$verb ${chosen.size} шт.?") },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                Text(
                    if (action == "uninstall")
                        "Приложения удалятся только для пользователя — прошивка не меняется. Вернуть можно в группе «Отключённые и удалённые»."
                    else "Приложения будут отключены. Включить обратно — в группе «Отключённые и удалённые».",
                    fontSize = 13.sp,
                )
                val userApps = chosen.filter { !it.system }
                if (action == "uninstall" && userApps.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "⚠️ ${userApps.size} из них ставил пользователь (отмечены ✱). Они удалятся полностью — " +
                            "вернуть их можно только установкой APK заново. Чтобы можно было вернуть кнопкой, нажмите «Отключить».",
                        color = Color(0xFFFFB74D), fontSize = 13.sp,
                    )
                }
                Spacer(Modifier.height(8.dp))
                chosen.forEach {
                    val mark = if (action == "uninstall" && !it.system) " ✱" else ""
                    Text("${it.look.icon} ${it.look.title}$mark", fontSize = 14.sp, color = if (it in dangerous) Red else Color.Unspecified)
                }
                if (dangerous.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "⚠️ ${dangerous.size} из них из группы «Не трогать» (красные). Это может сломать главный экран, " +
                            "пульт или настройки. Если ТВ перестанет работать — подключитесь и нажмите «Вернуть», " +
                            "в крайнем случае поможет сброс до заводских.",
                        color = Red, fontSize = 13.sp,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = understood, onCheckedChange = { understood = it })
                        Text("Понимаю риск", fontSize = 13.sp)
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { vm.applyToSelected(action); onClose() },
                enabled = dangerous.isEmpty() || understood,
                colors = ButtonDefaults.buttonColors(containerColor = if (action == "uninstall") Red else MaterialTheme.colorScheme.primary),
            ) { Text(verb) }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Отмена") } },
    )
}

// ======================== Вкладка «Установка» ========================

@Composable
fun InstallScreen(vm: AppViewModel) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) vm.addApks(uris)
    }
    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Text("Установка приложений на ТВ", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text(
            if (vm.conn == ConnState.CONNECTED) "Подключено: ${vm.device?.title ?: vm.ip}" else "Сначала подключитесь к ТВ на вкладке «Чистка»",
            fontSize = 13.sp, color = if (vm.conn == ConnState.CONNECTED) Green else Amber,
        )
        Spacer(Modifier.height(12.dp))
        OutlinedButton(
            onClick = { picker.launch(arrayOf("application/vnd.android.package-archive", "application/octet-stream")) },
            enabled = !vm.installing, modifier = Modifier.fillMaxWidth().height(52.dp),
        ) { Text("📂  Выбрать APK на телефоне", fontSize = 16.sp) }

        LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(top = 8.dp)) {
            if (vm.installs.isEmpty()) item {
                Text(
                    "Выберите файлы .apk на телефоне или скачайте приложение из каталога ниже — оно сразу установится на ТВ.",
                    color = Color.Gray, fontSize = 13.sp, modifier = Modifier.padding(vertical = 6.dp),
                )
            }
            items(vm.installs, key = { it.uri.toString() }) { item ->
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(12.dp)).background(CardBg).padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Avatar(if (item.done && item.ok) "✅" else if (item.done) "⚠️" else "📦", if (item.ok) Green else MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(item.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            (if (item.size > 0) String.format(Locale.US, "%.1f МБ · ", item.size / 1024.0 / 1024.0) else "") + item.status,
                            fontSize = 12.sp, color = if (item.done && !item.ok) Red else Color.Gray,
                        )
                        if (!item.done && item.progress > 0f) {
                            LinearProgressIndicator(progress = { item.progress }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
                        }
                    }
                    if (!vm.installing) IconButton(onClick = { vm.removeInstall(item) }) { Icon(Icons.Filled.Close, "Убрать") }
                }
            }
            item {
                Text(
                    "Каталог — скачать и поставить", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(top = 16.dp, bottom = 2.dp),
                )
                Text(
                    "Свежая версия скачивается с официального сайта разработчика прямо на телефон и ставится на ТВ.",
                    fontSize = 12.sp, color = Color.Gray,
                )
            }
            items(Catalog.apps, key = { "cat_" + it.title }) { app -> CatalogCard(vm, app) }
            item { CustomUrlCard(vm) }
        }
        val todo = vm.installs.count { !(it.done && it.ok) }
        Button(
            onClick = vm::installAll,
            enabled = todo > 0 && !vm.installing && vm.conn == ConnState.CONNECTED,
            modifier = Modifier.fillMaxWidth().height(52.dp),
        ) {
            if (vm.installing) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = Color.White)
                Spacer(Modifier.width(10.dp)); Text("Устанавливаю…")
            } else Text("Установить на ТВ${if (todo > 0) " ($todo)" else ""}", fontSize = 16.sp)
        }
    }
}

@Composable
private fun CatalogCard(vm: AppViewModel, app: CatalogApp) {
    val st = vm.catalogState[app.title]
    val queued = vm.installs.lastOrNull { it.name.startsWith(app.title + " ·") }
    val busy = st != null && (st.first.startsWith("ищу") || st.first.startsWith("скачиваю"))
    val onTv = vm.installedOnTv(app.pkg)
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(12.dp)).background(CardBg).padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(app.emoji, MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(app.title, fontWeight = FontWeight.SemiBold)
            Text(app.description, fontSize = 12.sp, color = Color.LightGray)
            Text(app.site, fontSize = 11.sp, color = Color.Gray)
            val line = when {
                queued != null && (queued.done || vm.installing) -> queued.status
                st != null -> st.first
                onTv -> "уже стоит на ТВ ✅"
                else -> null
            }
            if (line != null) Text(
                line, fontSize = 12.sp,
                color = when {
                    line.startsWith("не ") -> Red
                    line.contains("✅") -> Green
                    else -> Amber
                },
            )
            if (busy) {
                val p = st!!.second
                if (p >= 0f) LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
                else LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 4.dp))
            }
        }
        Spacer(Modifier.width(8.dp))
        FilledTonalButton(
            onClick = { vm.downloadAndInstall(app.title, app.source) },
            enabled = !busy && !vm.installing,
        ) { Text(if (onTv) "Обновить" else "Скачать") }
    }
}

@Composable
private fun CustomUrlCard(vm: AppViewModel) {
    var url by rememberSaveable { mutableStateOf("") }
    val title = "Своя ссылка"
    val st = vm.catalogState[title]
    Column(
        Modifier.fillMaxWidth().padding(vertical = 8.dp).clip(RoundedCornerShape(12.dp)).background(CardBg).padding(10.dp),
    ) {
        Text("🔗  Скачать по своей ссылке", fontWeight = FontWeight.SemiBold)
        Text("Прямая ссылка на файл .apk с сайта разработчика", fontSize = 12.sp, color = Color.Gray)
        OutlinedTextField(
            value = url, onValueChange = { url = it.trim() }, singleLine = true,
            placeholder = { Text("https://…/app.apk") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { if (url.startsWith("http")) vm.downloadAndInstall(title, ApkSource.Direct(url)) }),
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        )
        if (st != null) Text(st.first, fontSize = 12.sp, color = if (st.first.startsWith("не ")) Red else Amber)
        Button(
            onClick = { vm.downloadAndInstall(title, ApkSource.Direct(url)) },
            enabled = url.startsWith("http") && !vm.installing && st?.first?.startsWith("скачиваю") != true,
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        ) { Text("Скачать и поставить") }
    }
}

// ======================== Вкладка «Терминал» ========================

@Composable
fun TerminalScreen(vm: AppViewModel) {
    var input by rememberSaveable { mutableStateOf("") }
    var histPos by remember { mutableIntStateOf(-1) }
    val scroll = rememberScrollState()
    LaunchedEffect(vm.terminal.length) { scroll.scrollTo(scroll.maxValue) }

    Column(Modifier.fillMaxSize().padding(8.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            listOf(
                "ℹ️ Инфо" to "getprop | grep -E 'ro.product|ro.build.version'",
                "🧠 Память" to "awk '/^(MemTotal|MemFree|MemAvailable|Cached|SwapTotal|SwapFree):/ {printf \"%-13s %5d МБ\\n\", \$1, \$2/1024}' /proc/meminfo",
                "💾 Диск" to "df -h",
                "⚡ Процессы" to "top -n 1 -b 2>/dev/null | head -30",
                "📜 Логи" to "logcat -d -t 300",
                "❗ Ошибки" to "logcat -d *:E | tail -n 150",
                "📶 Сеть" to "ip addr show wlan0; ip addr show eth0",
            ).forEach { (t, c) ->
                AssistChip(onClick = { vm.runTerminal(c) }, label = { Text(t) }, modifier = Modifier.padding(end = 6.dp))
            }
        }
        SelectionContainer(
            Modifier.weight(1f).fillMaxWidth().background(Color.Black, RoundedCornerShape(8.dp))
                .padding(8.dp).verticalScroll(scroll)
        ) {
            Text(vm.terminal, color = Color(0xFFB9F6CA), fontFamily = FontFamily.Monospace, fontSize = 12.sp)
        }
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = {
                if (vm.history.isNotEmpty()) {
                    histPos = if (histPos <= 0) vm.history.lastIndex else histPos - 1
                    input = vm.history[histPos]
                }
            }) { Icon(Icons.Filled.KeyboardArrowUp, "Предыдущая команда") }
            OutlinedTextField(
                value = input, onValueChange = { input = it }, singleLine = true,
                label = { Text("${vm.cwd} $") },
                textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace),
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { vm.runTerminal(input); input = ""; histPos = -1 }),
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(6.dp))
            if (vm.terminalRunning) {
                Button(onClick = vm::stopTerminal, colors = ButtonDefaults.buttonColors(containerColor = Red)) { Text("Стоп") }
            } else {
                IconButton(onClick = { vm.runTerminal(input); input = ""; histPos = -1 }) { Icon(Icons.Filled.Send, "Выполнить") }
            }
        }
    }
}

// ======================== Вкладка «ИИ» ========================

@Composable
fun AiScreen(vm: AppViewModel) {
    var input by rememberSaveable { mutableStateOf("") }
    var settings by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    LaunchedEffect(vm.chat.size) { if (vm.chat.isNotEmpty()) listState.animateScrollToItem(vm.chat.lastIndex) }

    Column(Modifier.fillMaxSize().padding(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Avatar("🤖", MaterialTheme.colorScheme.primary, 36)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("ИИ-помощник", fontWeight = FontWeight.Bold)
                Text(if (vm.aiReady) vm.aiTitle else "не подключён", fontSize = 12.sp, color = if (vm.aiReady) Green else Amber)
            }
            TextButton(onClick = vm::clearChat) { Text("Очистить") }
            IconButton(onClick = { settings = true }) { Icon(Icons.Filled.Settings, "Настройки") }
        }

        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = listState) {
            if (!vm.aiReady) item {
                Card(colors = CardDefaults.cardColors(containerColor = CardBg), modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    Column(Modifier.padding(14.dp)) {
                        Text("Подключите ИИ", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        Text(
                            "YandexGPT (Яндекс), GigaChat (Сбер) или Claude.\n" +
                                "Без ИИ работают чистка по встроенной базе, установка и терминал.",
                            fontSize = 13.sp, color = Color.LightGray,
                        )
                        Spacer(Modifier.height(10.dp))
                        Button(onClick = { settings = true }, modifier = Modifier.fillMaxWidth()) { Text("Подключить ИИ") }
                    }
                }
            } else if (vm.chat.isEmpty()) item {
                Column(Modifier.padding(8.dp)) {
                    Text("Попробуйте спросить:", color = Color.Gray)
                    listOf(
                        "Почему ТВ тормозит? Проверь память и процессы",
                        "Убери рекламу с главного экрана",
                        "Что ещё можно удалить на этой модели?",
                    ).forEach { q ->
                        SuggestionChip(onClick = { vm.sendChat(q) }, label = { Text(q) }, modifier = Modifier.padding(top = 4.dp))
                    }
                    Text(
                        "Каждую команду помощник сначала показывает вам — выполняется только после «Выполнить».",
                        fontSize = 12.sp, color = Color.Gray, modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
            items(vm.chat) { ChatBubble(it) }
            if (vm.chatBusy && vm.pending == null) item {
                Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp)); Text("Думает…", color = Color.LightGray)
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = input, onValueChange = { input = it }, modifier = Modifier.weight(1f),
                placeholder = { Text("Задача для помощника") }, maxLines = 4, enabled = vm.aiReady,
            )
            IconButton(onClick = { vm.sendChat(input); input = "" }, enabled = !vm.chatBusy && input.isNotBlank()) {
                Icon(Icons.Filled.Send, "Отправить")
            }
        }
    }

    if (settings) SettingsDialog(vm) { settings = false }
}

@Composable
private fun ChatBubble(item: ChatItem) {
    when (item) {
        is ChatItem.User -> Text(
            item.text,
            modifier = Modifier.fillMaxWidth().padding(start = 40.dp, top = 6.dp)
                .background(Color(0xFF1E3A5F), RoundedCornerShape(12.dp)).padding(10.dp),
        )
        is ChatItem.Assistant -> SelectionContainer {
            Text(
                item.text,
                modifier = Modifier.fillMaxWidth().padding(end = 24.dp, top = 6.dp)
                    .background(CardBg, RoundedCornerShape(12.dp)).padding(10.dp),
            )
        }
        is ChatItem.Command -> Column(
            Modifier.fillMaxWidth().padding(top = 6.dp).background(Color.Black, RoundedCornerShape(10.dp)).padding(10.dp)
        ) {
            Text("$ ${item.req.command}", fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = Color(0xFFB9F6CA))
            Text(item.status, fontSize = 11.sp, color = if (item.req.danger != null) Amber else Color.Gray)
            if (item.output.isNotBlank()) {
                SelectionContainer {
                    Text(
                        item.output.take(3000) + if (item.output.length > 3000) "\n… (полный вывод — во вкладке «Терминал»)" else "",
                        fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = Color.LightGray,
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsDialog(vm: AppViewModel, onClose: () -> Unit) {
    var provider by remember { mutableStateOf(vm.provider) }
    var claudeKey by remember { mutableStateOf(vm.claudeKey) }
    var claudeModel by remember { mutableStateOf(vm.claudeModel) }
    var gigaKey by remember { mutableStateOf(vm.gigaKey) }
    var gigaScope by remember { mutableStateOf(vm.gigaScope) }
    var gigaModel by remember { mutableStateOf(vm.gigaModel) }
    var gigaModels by remember { mutableStateOf<List<String>>(emptyList()) }
    var checkMsg by remember { mutableStateOf("") }
    var checking by remember { mutableStateOf(false) }
    var aiAuto by remember { mutableStateOf(vm.aiAuto) }
    var yaKey by remember { mutableStateOf(vm.yaKey) }
    var yaFolder by remember { mutableStateOf(vm.yaFolder) }
    var yaModel by remember { mutableStateOf(vm.yaModel) }
    val scope = rememberCoroutineScope()
    var yandexLogin by remember { mutableStateOf(false) }
    if (yandexLogin) YandexConnectDialog(
        onClose = { yandexLogin = false },
        onFound = { folders, key ->
            yandexLogin = false
            checking = true; checkMsg = "Нашёл ключ, проверяю…"
            scope.launch {
                var lastError: Throwable? = null
                var ok: String? = null
                // У облака и каталога ID похожи — пробуем все найденные, пока ключ не заработает
                for (f in folders) {
                    val r = vm.yandexPing(key, f, yaModel)
                    if (r.isSuccess) { ok = f; break } else lastError = r.exceptionOrNull()
                }
                yaKey = key
                if (ok != null) {
                    yaFolder = ok
                    vm.saveSettings(Provider.YANDEX, claudeKey, claudeModel, gigaKey, gigaScope, gigaModel, aiAuto, key, ok, yaModel)
                    provider = Provider.YANDEX
                    checkMsg = "Подключено ✅ YandexGPT готов к работе."
                } else {
                    yaFolder = folders.firstOrNull().orEmpty()
                    // Ключ сохраняем всё равно: после привязки оплаты хватит нажать «Проверить ключ»
                    vm.saveSettings(Provider.YANDEX, claudeKey, claudeModel, gigaKey, gigaScope, gigaModel, aiAuto, key, yaFolder, yaModel)
                    provider = Provider.YANDEX
                    checkMsg = "Ошибка: ключ создан и сохранён, но YandexGPT пока не отвечает. ${lastError?.message.orEmpty()}\n" +
                        "Когда исправите — откройте «Ввести ключ вручную» и нажмите «Проверить ключ». Создавать ключ заново не нужно."
                }
                checking = false
            }
        },
    )

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Настройки ИИ") },
        text = {
            Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState())) {
                Provider.entries.forEach { p ->
                    Row(Modifier.fillMaxWidth().clickable { provider = p }, verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = provider == p, onClick = { provider = p })
                        Text(p.title)
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                if (provider == Provider.YANDEX) {
                    YANDEX_MODELS.forEach { (id, title) ->
                        Row(Modifier.fillMaxWidth().clickable { yaModel = id }, verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = yaModel == id, onClick = { yaModel = id })
                            Text(title, fontSize = 13.sp)
                        }
                    }
                    Button(
                        onClick = { yandexLogin = true }, enabled = !checking,
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFC3F1D)),
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp).height(52.dp),
                    ) { Text(if (checking) "Проверяю ключ…" else "Войти через Яндекс ID", fontSize = 16.sp, color = Color.White) }
                    Text(
                        "Сайт Яндекса откроется прямо здесь. Войдите и нажмите «Создать API-ключ» → «Создать». " +
                            "Приложение само заберёт ключ и подключит YandexGPT. Yandex Cloud платный: " +
                            "при первом входе Яндекс попросит создать облако и платёжный аккаунт.",
                        fontSize = 12.sp, color = Color.LightGray, modifier = Modifier.padding(top = 6.dp),
                    )
                    if (checkMsg.isNotEmpty()) Text(checkMsg, fontSize = 13.sp, color = if (checkMsg.startsWith("Ошибка")) Red else Green)
                    var manual by remember { mutableStateOf(false) }
                    TextButton(onClick = { manual = !manual }) { Text(if (manual) "Скрыть ручной ввод" else "Ввести ключ вручную") }
                    if (manual) {
                        OutlinedTextField(
                            value = yaFolder, onValueChange = { yaFolder = it.trim() }, singleLine = true,
                            label = { Text("ID каталога (b1g…)") }, modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = yaKey, onValueChange = { yaKey = it }, singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            label = { Text("Секретный API-ключ") }, modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedButton(
                            onClick = {
                                checking = true; checkMsg = ""
                                scope.launch {
                                    vm.yandexPing(yaKey, yaFolder, yaModel)
                                        .onSuccess { checkMsg = "Ключ работает ✅ Нажмите «Сохранить»." }
                                        .onFailure { checkMsg = "Ошибка: ${it.message}" }
                                    checking = false
                                }
                            },
                            enabled = yaKey.isNotBlank() && yaFolder.isNotBlank() && !checking, modifier = Modifier.fillMaxWidth(),
                        ) { Text(if (checking) "Проверяю…" else "Проверить ключ") }
                    }
                } else if (provider == Provider.GIGACHAT) {
                    Text(
                        "Где взять ключ (бесплатно):\n" +
                            "1. developers.sber.ru → GigaChat API → войти по Сбер ID.\n" +
                            "2. Создать проект GigaChat API.\n" +
                            "3. В настройках проекта нажать «Получить ключ» и скопировать «Ключ авторизации».",
                        fontSize = 12.sp, color = Color.LightGray,
                    )
                    OutlinedTextField(
                        value = gigaKey, onValueChange = { gigaKey = it }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        label = { Text("Ключ авторизации GigaChat") }, modifier = Modifier.fillMaxWidth(),
                    )
                    Text("Доступ:", fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
                    listOf(
                        "GIGACHAT_API_PERS" to "Физлицо (бесплатный лимит)",
                        "GIGACHAT_API_B2B" to "ИП / юрлицо, пакеты",
                        "GIGACHAT_API_CORP" to "ИП / юрлицо, оплата по факту",
                    ).forEach { (id, title) ->
                        Row(Modifier.fillMaxWidth().clickable { gigaScope = id }, verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = gigaScope == id, onClick = { gigaScope = id })
                            Text(title, fontSize = 13.sp)
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            checking = true; checkMsg = ""
                            scope.launch {
                                vm.gigaModels(gigaKey, gigaScope)
                                    .onSuccess { gigaModels = it; checkMsg = "Ключ работает ✅ Выберите модель:" }
                                    .onFailure { checkMsg = "Ошибка: ${it.message}" }
                                checking = false
                            }
                        },
                        enabled = gigaKey.isNotBlank() && !checking, modifier = Modifier.fillMaxWidth(),
                    ) { Text(if (checking) "Проверяю…" else "Проверить ключ") }
                    if (checkMsg.isNotEmpty()) Text(checkMsg, fontSize = 12.sp, color = if (checkMsg.startsWith("Ошибка")) Red else Green)
                    (gigaModels.ifEmpty { listOf(gigaModel) }).forEach { m ->
                        Row(Modifier.fillMaxWidth().clickable { gigaModel = m }, verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = gigaModel == m, onClick = { gigaModel = m })
                            Text(m, fontSize = 13.sp)
                        }
                    }
                } else {
                    Text(
                        "Ключ Anthropic API (sk-ant-…), платно. Anthropic официально не работает в России.",
                        fontSize = 12.sp, color = Color.LightGray,
                    )
                    OutlinedTextField(
                        value = claudeKey, onValueChange = { claudeKey = it }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        label = { Text("Ключ Claude") }, modifier = Modifier.fillMaxWidth(),
                    )
                    CLAUDE_MODELS.forEach { (id, title) ->
                        Row(Modifier.fillMaxWidth().clickable { claudeModel = id }, verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = claudeModel == id, onClick = { claudeModel = id })
                            Text(title, fontSize = 13.sp)
                        }
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Проверять список ИИ сразу при подключении", fontSize = 13.sp)
                        Text("Ключи хранятся только на этом телефоне", fontSize = 11.sp, color = Color.Gray)
                    }
                    Switch(checked = aiAuto, onCheckedChange = { aiAuto = it })
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                vm.saveSettings(provider, claudeKey, claudeModel, gigaKey, gigaScope, gigaModel, aiAuto, yaKey, yaFolder, yaModel); onClose()
            }) { Text("Сохранить") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Отмена") } },
    )
}

// ======================== Подтверждение команды ========================

@Composable
private fun PendingDialog(req: CommandRequest, onAnswer: (Boolean) -> Unit) {
    // Опасная команда подтверждается дважды: сначала «Выполнить…», затем отдельное «Да, выполнить»
    var secondStep by remember(req) { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = {},
        title = { Text(if (secondStep) "⚠️ Точно выполнить?" else "Выполнить команду на ТВ?") },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                Text(
                    req.command, fontFamily = FontFamily.Monospace, fontSize = 13.sp, color = Color(0xFFB9F6CA),
                    modifier = Modifier.fillMaxWidth().background(Color.Black, RoundedCornerShape(6.dp)).padding(8.dp),
                )
                if (req.explanation.isNotBlank()) { Spacer(Modifier.height(8.dp)); Text(req.explanation) }
                if (req.danger != null) {
                    Spacer(Modifier.height(8.dp))
                    Text("Опасно: ${req.danger}", color = Red, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(4.dp))
                    Text("Как вернуть: " + req.rollback.ifBlank { "способ отката не указан — будьте осторожны" }, color = Amber)
                }
            }
        },
        confirmButton = {
            if (req.danger != null && !secondStep) {
                Button(onClick = { secondStep = true }, colors = ButtonDefaults.buttonColors(containerColor = Amber)) { Text("Выполнить…") }
            } else {
                Button(
                    onClick = { onAnswer(true) },
                    colors = ButtonDefaults.buttonColors(containerColor = if (req.danger != null) Red else MaterialTheme.colorScheme.primary),
                ) { Text(if (req.danger != null) "Да, выполнить" else "Выполнить") }
            }
        },
        dismissButton = { TextButton(onClick = { onAnswer(false) }) { Text("Отклонить") } },
    )
}
