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
import android.os.SystemClock
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import kotlinx.coroutines.delay

@Composable
internal fun Home(data: Settings, tunnel: Tunnel, toggle: () -> Unit, profiles: () -> Unit, rules: () -> Unit) {
    val profile = data.selected
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val heroHeight = (maxHeight - 230.dp).coerceAtLeast(306.dp)
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
            Column(Modifier.fillMaxWidth().heightIn(min = heroHeight), Arrangement.Center, Alignment.CenterHorizontally) {
                Power(tunnel, profile == null, toggle)
                Spacer(Modifier.height(10.dp))
                val title = when {
                    profile == null -> "Добавьте профиль"
                    tunnel.phase == Phase.STARTING -> "Подключение…"
                    tunnel.phase == Phase.STOPPING -> "Отключение…"
                    tunnel.phase == Phase.FAILED -> "Ошибка VPN"
                    tunnel.phase == Phase.OFF -> "Отключено"
                    tunnel.handshake == 0L -> "Ожидание сервера"
                    else -> "Туннель включён"
                }
                Text(title, fontSize = 27.sp, lineHeight = 32.sp, fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.7).sp, textAlign = TextAlign.Center)
                Spacer(Modifier.height(6.dp))
                Status(tunnel, profile == null)
                Spacer(Modifier.height(16.dp))
            }
            Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (profile == null) Entry(R.drawable.file, "Импортировать .conf", "Профиль AmneziaWG", onClick = toggle)
                else Entry(R.drawable.server, profile.name, profile.endpoint, R.drawable.down, onClick = profiles)
                val route = data.routing
                val summary = if (route.rules.isEmpty()) "Весь трафик" else "Правил: ${route.rules.size}  ·  Остальное"
                Entry(R.drawable.route, "Маршрутизация", "$summary — ${route.fallback.caption.lowercase()}", onClick = rules)
            }
            Text("AmneziaWG", Modifier.padding(vertical = 18.dp), color = Muted, fontSize = 12.sp)
        }
    }
}

@Composable
private fun Status(tunnel: Tunnel, empty: Boolean) {
    val active = tunnel.phase == Phase.ACTIVE
    val time by produceState(0L, tunnel.startedAt) {
        while (active) {
            value = (SystemClock.elapsedRealtime() - tunnel.startedAt) / 1000
            delay(1000)
        }
    }
    val seconds = System.currentTimeMillis() / 1000 - tunnel.handshake
    val text = when {
        empty -> "Выберите файл AmneziaWG"
        tunnel.failure != null -> tunnel.failure.orEmpty()
        active && tunnel.handshake == 0L -> "VPN запущен · ответа пока нет"
        active -> "●  %02d:%02d:%02d".format(time / 3600, time / 60 % 60, time % 60) +
            if (seconds > 180) "  ·  ответ ${seconds / 60} мин назад" else ""
        tunnel.phase == Phase.STARTING -> "Настраиваем маршруты"
        tunnel.phase == Phase.STOPPING -> "Завершаем сеанс"
        else -> "Нажмите, чтобы подключиться"
    }
    Text(text, Modifier.padding(horizontal = 20.dp), fontSize = 14.sp, textAlign = TextAlign.Center,
        color = when {
            tunnel.phase == Phase.FAILED -> Red
            active && tunnel.handshake > 0 && seconds <= 180 -> Mint
            active -> Amber
            else -> Muted
        })
}

@Composable
private fun Power(tunnel: Tunnel, empty: Boolean, toggle: () -> Unit) {
    val active = tunnel.running
    val accent = if (active || empty) Amber else Muted
    Box(Modifier.fillMaxWidth().height(222.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.matchParentSize()) {
            val w = size.width
            val h = size.height
            val lines = Brush.verticalGradient(
                0f to Color.Transparent, .32f to accent.copy(alpha = .37f),
                .62f to accent.copy(alpha = .36f), 1f to Color.Transparent,
            )
            repeat(18) { i ->
                val y = i * h / 29
                val path = Path().apply {
                    moveTo(0f, .43f * h + y)
                    cubicTo(.19f*w, .42f*h+y, .11f*w, -.07f*h+y, .35f*w, .06f*h+y)
                    cubicTo(.87f*w, .34f*h+y, .57f*w, .66f*h+y, w, -.04f*h+y)
                }
                drawPath(path, lines, style = Stroke(.7.dp.toPx()))
            }
            val radius = 86.dp.toPx()
            drawCircle(Brush.radialGradient(listOf(accent.copy(alpha = .21f), Color.Transparent), radius = radius * 1.55f),
                radius * 1.55f)
            drawCircle(Ink.copy(alpha = .93f), radius)
            drawCircle(accent.copy(alpha = .25f), radius, style = Stroke(1.dp.toPx()))
            drawCircle(accent.copy(alpha = .5f), 74.dp.toPx(), style = Stroke(1.dp.toPx()))
        }
        val label = when {
            empty -> "Добавить профиль"
            active -> "Отключить VPN"
            else -> "Включить VPN"
        }
        Box(Modifier.size(124.dp).clip(CircleShape).background(if (active || empty) Amber else Color(0xFF31363A))
            .clickable(enabled = tunnel.phase != Phase.STOPPING, role = Role.Button, onClick = toggle),
            contentAlignment = Alignment.Center) {
            Glyph(if (empty) R.drawable.plus else R.drawable.power, if (active || empty) Ink else Amber, 50, label)
        }
        if (tunnel.phase == Phase.STARTING) CircularProgressIndicator(Modifier.size(148.dp), strokeWidth = 2.dp)
    }
}
