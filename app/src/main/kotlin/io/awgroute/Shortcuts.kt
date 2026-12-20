package io.awgroute

import android.app.*
import android.appwidget.*
import android.content.*
import android.content.res.ColorStateList
import android.net.VpnService
import android.os.Build
import android.util.SizeF
import android.util.TypedValue
import android.view.View
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.RemoteViews
import io.awgroute.domain.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

import io.awgroute.presentation.label

private fun vpnSettings(context: Context): PendingIntent = PendingIntent.getActivity(
    context, 4, Intent(android.provider.Settings.ACTION_VPN_SETTINGS), PendingIntent.FLAG_IMMUTABLE
)

private fun consent(context: Context): PendingIntent = PendingIntent.getActivity(
    context, 1, Intent(context, ConsentActivity::class.java), PendingIntent.FLAG_IMMUTABLE
)

class TunnelWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        render(context, context.graph.settings.value, context.graph.tunnel.value)
    }

    companion object {
        internal fun render(context: Context, settings: Settings?, tunnel: Tunnel) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, TunnelWidget::class.java))
            if (ids.isEmpty()) return
            val selected = tunnel.appliedProfile ?: settings?.selected
            val action = when {
                tunnel.managed -> vpnSettings(context)
                tunnel.running -> command(context, TunnelService.STOP)
                selected == null -> openApp(context)
                VpnService.prepare(context) != null || settings?.let { context.needsLocalAccess(it) } == true -> consent(context)
                else -> command(context, TunnelService.START)
            }
            val open = openApp(context)
            val connected = selected != null && tunnel.confirmed
            val status = when {
                selected == null -> context.getString(R.string.widget_status, context.getString(R.string.widget_no_profile))
                tunnel == Tunnel.Off -> context.getString(R.string.widget_off)
                else -> context.getString(R.string.widget_status, tunnel.label)
            }
            val statusColor = when {
                connected -> 0xFF86E6BB.toInt()
                tunnel is Tunnel.Failed -> 0xFFFF9E92.toInt()
                tunnel.running || tunnel == Tunnel.Stopping -> context.getColor(R.color.amber)
                else -> 0xFFC1C6CE.toInt()
            }
            val description = when {
                selected == null -> R.string.widget_no_profile
                tunnel.managed -> R.string.widget_vpn_settings
                tunnel.running -> R.string.widget_disable
                else -> R.string.widget_enable
            }

            fun layout(wide: Boolean, tall: Boolean) = RemoteViews(context.packageName, R.layout.widget).apply {
                val panel = if (connected) R.drawable.widget_bg_active else R.drawable.widget_bg
                val button = if (connected) R.drawable.widget_button_active else R.drawable.widget_button
                val lines = if (connected) 0xE6FFBD4B.toInt() else 0xAAACBDCE.toInt()
                val glyph = if (connected) 0xFF281C07.toInt() else context.getColor(R.color.amber)
                setInt(android.R.id.background, "setBackgroundResource", panel)
                setViewLayoutHeight(android.R.id.background, if (tall) 88f else -1f, TypedValue.COMPLEX_UNIT_DIP)
                setColorStateList(android.R.id.background, "setImageTintList", ColorStateList.valueOf(lines))
                setInt(R.id.switch_vpn, "setBackgroundResource", button)
                setImageViewResource(R.id.switch_vpn, if (selected == null) R.drawable.widget_plus else R.drawable.power)
                setColorStateList(R.id.switch_vpn, "setImageTintList", ColorStateList.valueOf(glyph))
                setTextViewText(R.id.name, selected?.name ?: context.getString(R.string.app_name))
                setTextViewText(R.id.status, status)
                setTextColor(R.id.status, statusColor)
                val timed = connected && wide
                setViewVisibility(R.id.elapsed, if (timed) View.VISIBLE else View.GONE)
                setChronometer(R.id.elapsed, (tunnel as? Tunnel.Active)?.startedAt ?: 0L, "│  %s", timed)
                setOnClickPendingIntent(R.id.open, open)
                setOnClickPendingIntent(R.id.switch_vpn, action)
                setContentDescription(R.id.switch_vpn, context.getString(description))
            }

            // Let the launcher choose independently for each instance and orientation.
            val wide = 270f * context.resources.configuration.fontScale.coerceAtLeast(1f)
            val views = RemoteViews(mapOf(
                SizeF(156f, 48f) to layout(wide = false, tall = false),
                SizeF(wide, 48f) to layout(wide = true, tall = false),
                SizeF(156f, 88f) to layout(wide = false, tall = true),
                SizeF(wide, 88f) to layout(wide = true, tall = true),
            ))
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
            combine(graph.settings, graph.tunnel) { s, t -> s to t }.collect { (s, t) ->
                qsTile?.apply {
                    state = when {
                        s == null || t == Tunnel.Stopping -> Tile.STATE_UNAVAILABLE
                        t.running -> Tile.STATE_ACTIVE
                        else -> Tile.STATE_INACTIVE
                    }
                    label = "AwgRoute"
                    subtitle = if (t.confirmed) t.appliedProfile?.name else t.label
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
            graph.tunnel.value.managed -> {
                if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(vpnSettings(this))
                else startActivityAndCollapse(Intent(android.provider.Settings.ACTION_VPN_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            graph.tunnel.value.running -> graph.command(TunnelService.STOP)
            graph.settings.value?.selected == null || VpnService.prepare(this) != null ||
                graph.settings.value?.let { needsLocalAccess(it) } == true -> {
                if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(consent(this))
                else startActivityAndCollapse(Intent(this, ConsentActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            else -> graph.command(TunnelService.START)
        }
    }
}
