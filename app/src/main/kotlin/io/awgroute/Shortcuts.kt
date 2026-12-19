package io.awgroute

import android.app.*
import android.appwidget.*
import android.content.*
import android.net.VpnService
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.RemoteViews
import io.awgroute.domain.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

internal val Tunnel.label get() = when (phase) {
    Phase.ACTIVE -> if (handshake == 0L) "Ждём ответ" else "VPN включён"
    Phase.OFF -> "Отключено"
    Phase.STARTING -> "Подключение…"
    Phase.STOPPING -> "Отключение…"
    Phase.FAILED -> "Ошибка VPN"
}

internal fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(
    context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
)

private fun consent(context: Context): PendingIntent = PendingIntent.getActivity(
    context, 1, Intent(context, ConsentActivity::class.java), PendingIntent.FLAG_IMMUTABLE
)

class TunnelWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        render(context, context.graph.store.settings.value, context.graph.tunnel.value)
    }

    companion object {
        internal fun render(context: Context, settings: Settings?, tunnel: Tunnel) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, TunnelWidget::class.java))
            if (ids.isEmpty()) return
            val selected = settings?.selected
            val action = when {
                tunnel.running -> command(context, TunnelService.STOP)
                selected == null -> openApp(context)
                VpnService.prepare(context) != null || context.needsLocalAccess(settings) -> consent(context)
                else -> command(context, TunnelService.START)
            }
            val views = RemoteViews(context.packageName, R.layout.widget).apply {
                setTextViewText(R.id.name, selected?.name ?: "AwgRoute")
                setTextViewText(R.id.status, "●  " + if (selected == null) "Добавить профиль" else tunnel.label)
                setTextColor(R.id.status, when (tunnel.phase) {
                    Phase.ACTIVE -> if (tunnel.handshake > 0) 0xFF79E1B7.toInt() else 0xFFFFC453.toInt()
                    Phase.FAILED -> 0xFFFF9B93.toInt()
                    else -> 0xFFABB4BC.toInt()
                })
                setOnClickPendingIntent(R.id.open, openApp(context))
                setOnClickPendingIntent(R.id.switch_vpn, action)
                setContentDescription(R.id.switch_vpn, if (tunnel.running) "Отключить VPN" else "Включить VPN")
            }
            manager.updateAppWidget(ids, views)
        }

        private fun command(context: Context, action: String) = PendingIntent.getForegroundService(
            context, 3, Intent(context, TunnelService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE
        )
    }
}

class TunnelTile : TileService() {
    private var observer: Job? = null

    override fun onStartListening() {
        super.onStartListening()
        observer?.cancel()
        observer = CoroutineScope(Dispatchers.Main.immediate).launch {
            combine(graph.store.settings, graph.tunnel) { s, t -> s to t }.collect { (s, t) ->
                qsTile?.apply {
                    state = when {
                        s == null || t.phase == Phase.STOPPING -> Tile.STATE_UNAVAILABLE
                        t.running -> Tile.STATE_ACTIVE
                        else -> Tile.STATE_INACTIVE
                    }
                    label = "AwgRoute"
                    subtitle = if (t.phase == Phase.ACTIVE && t.handshake > 0) s?.selected?.name else t.label
                    contentDescription = "AwgRoute, ${t.label}"
                    updateTile()
                }
            }
        }
    }

    override fun onStopListening() {
        observer?.cancel()
        super.onStopListening()
    }

    override fun onDestroy() {
        observer?.cancel()
        super.onDestroy()
    }

    override fun onClick() {
        super.onClick()
        if (isLocked) unlockAndRun { toggle() } else toggle()
    }

    // The PendingIntent overload is unavailable before API 34.
    @android.annotation.SuppressLint("StartActivityAndCollapseDeprecated")
    @Suppress("DEPRECATION")
    private fun toggle() {
        when {
            graph.tunnel.value.running -> graph.command(TunnelService.STOP)
            graph.store.settings.value?.selected == null || VpnService.prepare(this) != null ||
                graph.store.settings.value?.let { needsLocalAccess(it) } == true -> {
                if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(consent(this))
                else startActivityAndCollapse(Intent(this, ConsentActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            else -> graph.command(TunnelService.START)
        }
    }
}
