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
internal val Decision.caption get() = when (this) {
    Decision.VPN -> "Через VPN"
    Decision.DIRECT -> "Напрямую"
    Decision.REJECT -> "Блокировать"
}

private val Kind.caption get() = when (this) {
    Kind.PRIVATE_ADDRESS -> "Частные сети"
    Kind.IP_CIDR -> "IP-адрес или подсеть"
    Kind.DOMAIN_EXACT -> "Домен"
    Kind.DOMAIN_SUFFIX -> "Домен оканчивается на"
    Kind.DOMAIN_KEYWORD -> "Домен содержит"
    Kind.PORT -> "Порт"
    Kind.RULE_SET -> "Набор правил"
}

private val Preset.caption get() = when (this) {
    Preset.ALL -> "Всё через VPN"
    Preset.RUSSIA -> "Россия напрямую"
    Preset.ADS -> "Блокировка рекламы"
    Preset.COMBINED -> "Комбинированный"
}

@Composable
internal fun Rules(routing: Routing, controls: Controls, adding: Boolean, done: () -> Unit) {
    var edit by rememberSaveable { mutableStateOf<Int?>(null) }
    var fallback by rememberSaveable { mutableStateOf(false) }
    var preset by rememberSaveable { mutableStateOf(false) }
    var setIndex by rememberSaveable { mutableStateOf<Int?>(null) }
    val rules = routing.rules
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Heading("Порядок проверки")
        if (rules.isEmpty()) Entry(R.drawable.plus, "Добавить правило", "Домен, IP, порт или набор") { edit = 0 }
        else Column(Modifier.clip(RoundedCornerShape(24.dp)).background(SurfaceColor)) {
            rules.forEachIndexed { index, rule ->
                if (index > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = Muted.copy(alpha = .12f))
                Row(Modifier.clickable { edit = index }.fillMaxWidth().padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.size(26.dp).background(Color(0xFF282E34), CircleShape), Alignment.Center) {
                        Text((index + 1).toString(), fontSize = 12.sp, color = Muted)
                    }
                    Column(Modifier.weight(1f)) {
                        val first = rule.matchers.first()
                        Text(first.values.joinToString().ifEmpty { first.kind.caption }, fontWeight = FontWeight.SemiBold,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(if (first.kind == Kind.PRIVATE_ADDRESS && rule.matchers.size == 1) "Локальные IP-адреса"
                            else rule.matchers.joinToString(" + ") { it.kind.caption }, fontSize = 12.sp, color = Muted)
                    }
                    Badge(rule.decision)
                }
            }
        }
        Text("Срабатывает первое совпавшее правило.", color = Muted, fontSize = 13.sp)
        Heading("Если совпадений нет")
        Entry(R.drawable.route, "Остальной трафик", trailing = { Badge(routing.fallback) }) { fallback = true }
        Heading("Наборы правил")
        routing.sets.forEachIndexed { i, set ->
            Entry(R.drawable.file, set.tag, if (set.days > 0) "Обновление каждые ${set.days} дн." else "Автообновление") { setIndex = i }
        }
        Entry(R.drawable.plus, "Добавить набор", "По ссылке HTTPS") { setIndex = routing.sets.size }
        Heading("Готовые настройки")
        Entry(R.drawable.route, "Выбрать пресет", "Заменит текущие правила и наборы") { preset = true }
        Spacer(Modifier.height(20.dp))
    }
    fun closeRule() { edit = null; done() }
    if (edit != null || adding) {
        RuleEditor(routing, edit ?: rules.size, ::closeRule) { controls.apply(it); closeRule() }
    }
    if (fallback) Sheet("Остальной трафик", { fallback = false }) {
        Decision.entries.forEach {
            Entry(if (routing.fallback == it) R.drawable.check else R.drawable.route, it.caption) {
                controls.apply(routing.copy(fallback = it))
                fallback = false
            }
        }
    }
    if (preset) Sheet("Заменить текущие правила", { preset = false }) {
        Preset.entries.forEach {
            Entry(R.drawable.file, it.caption) { controls.preset(it); preset = false }
        }
    }
    setIndex?.let { index ->
        SetEditor(routing, index, { setIndex = null }) { controls.apply(it); setIndex = null }
    }
}

@Composable
private fun Badge(decision: Decision) {
    val color = when (decision) {
        Decision.DIRECT -> Mint
        Decision.VPN -> Amber
        Decision.REJECT -> Red
    }
    Text(decision.caption, Modifier.background(color.copy(alpha = .13f), CircleShape)
        .padding(horizontal = 10.dp, vertical = 6.dp), color, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Sheet(title: String, close: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberExpandedSheetState()) {
        Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            content()
            Spacer(Modifier.height(20.dp))
        }
    }
}

@Composable
private fun RuleEditor(routing: Routing, index: Int, close: () -> Unit, save: (Routing) -> Unit) {
    val rule = routing.rules.getOrNull(index)
    var decision by rememberSaveable { mutableStateOf(rule?.decision ?: Decision.DIRECT) }
    var kinds by rememberSaveable { mutableStateOf(rule?.matchers?.map { it.kind } ?: listOf(Kind.DOMAIN_SUFFIX)) }
    var values by rememberSaveable { mutableStateOf(rule?.matchers?.map { it.values.joinToString() } ?: listOf("")) }
    var error by rememberSaveable { mutableStateOf(false) }
    Sheet(if (rule == null) "Новое правило" else "Правило №${index + 1}", close) {
        kinds.forEachIndexed { i, kind ->
            var menu by remember { mutableStateOf(false) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    TextButton({ menu = true }) {
                        Text(kind.caption)
                        Glyph(R.drawable.down)
                    }
                    DropdownMenu(menu, { menu = false }) {
                        Kind.entries.filter { it !in kinds || it == kind }.forEach { item ->
                            DropdownMenuItem({ Text(item.caption) }, {
                                kinds = kinds.toMutableList().apply { set(i, item) }
                                values = values.toMutableList().apply { set(i, "") }
                                menu = false
                            })
                        }
                    }
                }
                if (kinds.size > 1) IconButton({
                    kinds = kinds.toMutableList().apply { removeAt(i) }
                    values = values.toMutableList().apply { removeAt(i) }
                }) { Glyph(R.drawable.trash, Red, 20, "Убрать условие") }
            }
            if (kind != Kind.PRIVATE_ADDRESS) {
                OutlinedTextField(values[i], { input -> values = values.toMutableList().apply { set(i, input) } },
                    Modifier.fillMaxWidth(), label = { Text("Значения через запятую") })
                if (kind == Kind.RULE_SET) Text(routing.sets.joinToString { it.tag }.ifEmpty { "Сначала добавьте набор" }, color = Muted)
            }
        }
        val unused = Kind.entries.firstOrNull { it !in kinds }
        if (unused != null) TextButton({ kinds = kinds + unused; values = values + "" }) { Text("+ Условие «И»") }
        Text("Действие", color = Muted)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Decision.entries.forEach { FilterChip(decision == it, { decision = it }, { Text(it.caption) }) }
        }
        if (error) Text("Проверьте значения условий и названия наборов", color = Red)
        Button({
            val candidate = runCatching {
                val matchers = kinds.mapIndexed { i, kind ->
                    Matcher(kind, if (kind == Kind.PRIVATE_ADDRESS) emptyList() else values[i].split(',').map(String::trim))
                }
                val next = routing.rules.toMutableList()
                if (rule == null) next.add(Rule(matchers, decision)) else next[index] = Rule(matchers, decision)
                routing.copy(rules = next)
            }.getOrNull()
            if (candidate == null) error = true else save(candidate)
        }, Modifier.fillMaxWidth()) { Text("Применить") }
        if (rule != null) Row {
            fun move(to: Int) {
                val next = routing.rules.toMutableList()
                next.add(to, next.removeAt(index))
                save(routing.copy(rules = next))
            }
            TextButton({ move(index - 1) }, enabled = index > 0) { Text("Выше") }
            TextButton({ move(index + 1) }, enabled = index < routing.rules.lastIndex) { Text("Ниже") }
            Spacer(Modifier.weight(1f))
            TextButton({ save(routing.copy(rules = routing.rules.toMutableList().apply { removeAt(index) })) }) {
                Text("Удалить", color = Red)
            }
        }
    }
}

@Composable
private fun SetEditor(routing: Routing, index: Int, close: () -> Unit, save: (Routing) -> Unit) {
    val set = routing.sets.getOrNull(index)
    var tag by rememberSaveable { mutableStateOf(set?.tag.orEmpty()) }
    var url by rememberSaveable { mutableStateOf(set?.url.orEmpty()) }
    var days by rememberSaveable { mutableStateOf((set?.days ?: 7).toString()) }
    var error by rememberSaveable { mutableStateOf(false) }
    Sheet("Набор правил", close) {
        OutlinedTextField(tag, { tag = it }, Modifier.fillMaxWidth(), label = { Text("Название") }, enabled = set == null)
        OutlinedTextField(url, { url = it }, Modifier.fillMaxWidth(), label = { Text("HTTPS · .srs или JSON") })
        OutlinedTextField(days, { days = it }, Modifier.fillMaxWidth(), label = { Text("Интервал в днях") })
        if (error) Text("Проверьте уникальность названия, ссылку и интервал", color = Red)
        Button({
            val next = runCatching {
                val replacement = RuleSet(tag.trim(), url.trim(), days.toInt())
                val sets = routing.sets.toMutableList()
                if (set == null) sets.add(replacement) else sets[index] = replacement
                routing.copy(sets = sets)
            }.getOrNull()
            if (next != null) save(next) else error = true
        }, Modifier.fillMaxWidth()) { Text("Применить") }
        if (set != null) {
            val used = routing.rules.any { r -> r.matchers.any { it.kind == Kind.RULE_SET && tag in it.values } }
            if (used) Text("Чтобы удалить набор, сначала уберите его из правил", color = Muted)
            else TextButton({ save(routing.copy(sets = routing.sets - set)) }) { Text("Удалить", color = Red) }
        }
    }
}
