package io.awgroute

import android.app.StatusBarManager
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.core.view.WindowCompat
import io.awgroute.presentation.Request
import io.awgroute.ui.AwgRoute

class MainActivity : RouteActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        setContent { AwgRoute(model) }
    }

    override fun shortcut(request: Request) {
        when (request) {
            Request.WIDGET -> pinWidget()
            Request.TILE -> addTile()
            else -> Unit
        }
    }

    private fun pinWidget() {
        val manager = AppWidgetManager.getInstance(this)
        if (!manager.isRequestPinAppWidgetSupported ||
            !manager.requestPinAppWidget(ComponentName(this, TunnelWidget::class.java), null, null)
        ) graph.notifyUser("Удерживайте свободное место на рабочем столе и выберите «Виджеты»")
    }

    private fun addTile() {
        if (Build.VERSION.SDK_INT >= 33) {
            getSystemService(StatusBarManager::class.java).requestAddTileService(
                ComponentName(this, TunnelTile::class.java), "AwgRoute",
                Icon.createWithResource(this, R.drawable.mark), mainExecutor
            ) { result ->
                graph.notifyUser(when (result) {
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED -> "Плитка добавлена"
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> "Плитка уже добавлена"
                    else -> "Откройте редактирование шторки и добавьте AwgRoute"
                })
            }
        } else graph.notifyUser("Откройте редактирование шторки и добавьте AwgRoute")
    }
}
