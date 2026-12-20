package io.awgroute.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.awgroute.domain.*
import io.awgroute.presentation.Controls
import io.awgroute.presentation.description
import androidx.activity.compose.BackHandler
import androidx.lifecycle.compose.collectAsStateWithLifecycle

internal val Ink = Color(0xFF101316)
internal val SurfaceColor = Color(0xFF1C2024)
internal val Muted = Color(0xFFABB4BC)
internal val Amber = Color(0xFFFFC453)
internal val Mint = Color(0xFF79E1B7)
internal val Red = Color(0xFFFF9B93)
private val theme = darkColorScheme(
    primary = Amber, onPrimary = Color(0xFF281B00), background = Ink, surface = SurfaceColor,
    onSurface = Color(0xFFF5F6F7), onBackground = Color(0xFFF5F6F7), onSurfaceVariant = Muted,
    surfaceContainer = SurfaceColor, surfaceContainerHigh = Color(0xFF282E34), error = Red,
    secondaryContainer = Color(0xFF503B1D), onSecondaryContainer = Amber,
)

private enum class Tab(val title: String, val icon: Int) {
    HOME("Туннель", R.drawable.power), RULES("Правила", R.drawable.route), SETTINGS("Настройки", R.drawable.settings)
}

@Composable
fun AwgRoute(controls: Controls) {
    val screen by controls.state.collectAsStateWithLifecycle()
    val (settings, unavailable, tunnel, message) = screen
    val snackbar = remember { SnackbarHostState() }
    var tab by rememberSaveable { mutableStateOf(Tab.HOME) }
    var profiles by rememberSaveable { mutableStateOf(false) }
    var addingRule by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(message) {
        message?.let {
            snackbar.showSnackbar(it, withDismissAction = true)
            controls.dismiss()
        }
    }
    BackHandler(tab != Tab.HOME) { tab = Tab.HOME }
    MaterialTheme(colorScheme = theme) {
        Scaffold(
            snackbarHost = { SnackbarHost(snackbar) },
            bottomBar = {
                NavigationBar(containerColor = Color(0xFF181D21)) {
                    for (item in Tab.entries) NavigationBarItem(
                        selected = item == tab,
                        onClick = { tab = item },
                        icon = { Glyph(item.icon) },
                        label = { Text(item.title) },
                        colors = NavigationBarItemDefaults.colors(selectedTextColor = Amber),
                    )
                }
            },
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding), horizontalAlignment = Alignment.CenterHorizontally) {
                Row(Modifier.widthIn(max = 600.dp).fillMaxWidth().padding(horizontal = 20.dp).height(66.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    if (tab == Tab.HOME) {
                        Glyph(R.drawable.brand, Amber, 30)
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(if (tab == Tab.HOME) "AwgRoute" else tab.title, Modifier.weight(1f),
                        fontSize = 23.sp, letterSpacing = (-0.6).sp, fontWeight = FontWeight.Bold)
                    if (tab != Tab.SETTINGS) IconButton(
                        onClick = { if (tab == Tab.HOME) profiles = true else addingRule = true },
                        modifier = Modifier.size(48.dp).background(SurfaceColor, CircleShape),
                    ) {
                        Glyph(R.drawable.plus, Amber, description = if (tab == Tab.HOME) "Профили" else "Добавить правило")
                    }
                }
                val data = settings
                if (data == null) {
                    Spacer(Modifier.height(40.dp))
                    if (unavailable) {
                        Text("Хранилище профилей недоступно", color = Red)
                        Button(controls::retryLoad) { Text("Повторить") }
                    } else Text("Открываем хранилище…", color = Muted)
                } else Box(Modifier.widthIn(max = 600.dp).fillMaxSize()) {
                    when (tab) {
                        Tab.HOME -> Home(data, tunnel, controls::toggle, { profiles = true }, { tab = Tab.RULES })
                        Tab.RULES -> Rules(data.routing, controls, addingRule) { addingRule = false }
                        Tab.SETTINGS -> SettingsScreen(data, screen.diagnostics, controls, { profiles = true }, { tab = Tab.RULES })
                    }
                    if (profiles) Profiles(data, controls) { profiles = false }
                }
            }
        }
    }
}

@Composable
internal fun Glyph(id: Int, tint: Color = LocalContentColor.current, size: Int = 24, description: String? = null) {
    Icon(painterResource(id), description, Modifier.size(size.dp), tint)
}

@Composable
internal fun Heading(text: String) {
    Text(text, color = Muted, fontSize = 14.sp, fontWeight = FontWeight.Medium,
        modifier = Modifier.padding(start = 4.dp, top = 14.dp, bottom = 2.dp))
}

@Composable
internal fun Entry(
    icon: Int, title: String, subtitle: String = "", end: Int = R.drawable.right,
    trailing: (@Composable () -> Unit)? = null, onClick: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(SurfaceColor)
        .clickable(onClick = onClick).heightIn(min = 76.dp).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(42.dp).background(Color(0xFF282E34), RoundedCornerShape(14.dp)), Alignment.Center) {
            Glyph(icon, Amber, 22)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (subtitle.isNotBlank()) Text(subtitle, fontSize = 13.sp, lineHeight = 18.sp,
                color = Muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (trailing == null) Glyph(end, Muted, 19) else trailing()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Profiles(data: Settings, controls: Controls, close: () -> Unit) {
    var deleting by remember { mutableStateOf<Profile?>(null) }
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberExpandedSheetState()) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Профили", fontSize = 23.sp, fontWeight = FontWeight.Bold)
            for (p in data.profiles) {
                Entry(if (data.selected == p) R.drawable.check else R.drawable.server, p.name, p.endpoint,
                    trailing = {
                        IconButton({ deleting = p }) { Glyph(R.drawable.trash, Red, 20, "Удалить ${p.name}") }
                    }) { controls.select(p.id); close() }
            }
            Button({ close(); controls.importProfile() }, Modifier.fillMaxWidth().height(54.dp)) {
                Text("Импортировать .conf")
            }
            Spacer(Modifier.height(20.dp))
        }
    }
    deleting?.let { profile ->
        AlertDialog(onDismissRequest = { deleting = null },
            title = { Text("Удалить «${profile.name}»?") },
            text = { Text("Для восстановления понадобится исходный файл .conf.") },
            confirmButton = { TextButton({ controls.remove(profile.id); deleting = null }) { Text("Удалить", color = Red) } },
            dismissButton = { TextButton({ deleting = null }) { Text("Отмена") } })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsScreen(
    data: Settings, events: List<Diagnostic>, controls: Controls, profiles: () -> Unit, rules: () -> Unit,
) {
    var journal by rememberSaveable { mutableStateOf(false) }
    if (journal) ModalBottomSheet(onDismissRequest = { journal = false }, sheetState = rememberExpandedSheetState()) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Heading("Журнал VPN")
            val now = android.os.SystemClock.elapsedRealtime()
            if (events.isEmpty()) Text("Событий пока нет", color = Muted)
            for (event in events) Text(event.description(now), fontSize = 14.sp)
        }
    }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Heading("Подключение")
        Entry(R.drawable.server, "Профили", data.selected?.name ?: "Добавить .conf", onClick = profiles)
        Entry(R.drawable.route, "Маршрутизация", "Правила и наборы", onClick = rules)
        Entry(R.drawable.power, "Постоянная VPN", "Открыть настройки Android", onClick = controls::vpnSettings)
        Text("Для защиты при обрыве включите «Постоянная VPN» и «Блокировать соединения без VPN». " +
            "При блокировке прямые маршруты тоже недоступны.", color = Muted, fontSize = 13.sp)
        Heading("Быстрый доступ")
        Entry(R.drawable.brand, "Плитка AwgRoute", "Добавить в шторку", onClick = controls::addTile)
        Entry(R.drawable.power, "Виджет", "Добавить на рабочий стол", onClick = controls::pinWidget)
        Heading("Перенос правил")
        Entry(R.drawable.file, "Загрузить из JSON", "Заменит текущие правила", onClick = controls::importRules)
        Entry(R.drawable.file, "Сохранить в JSON", "Без профилей и ключей", onClick = controls::exportRules)
        Heading("Диагностика")
        Entry(R.drawable.file, "Журнал VPN", "Последние события подключения") { journal = true }
        Spacer(Modifier.height(20.dp))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun rememberExpandedSheetState() = rememberBottomSheetState(
    initialValue = SheetValue.Hidden,
    enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
)
