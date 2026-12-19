package io.awgroute

import android.Manifest
import android.app.StatusBarManager
import android.appwidget.AppWidgetManager
import android.content.*
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.core.view.WindowCompat
import androidx.activity.result.contract.ActivityResultContracts.*
import io.awgroute.core.RulesJson
import io.awgroute.domain.*
import io.awgroute.ui.AwgRoute
import kotlinx.coroutines.*
import androidx.lifecycle.lifecycleScope

internal fun Context.needsLocalAccess(settings: Settings): Boolean {
    if (Build.VERSION.SDK_INT < 37 ||
        checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED
    ) return false
    return settings.needsLan
}

class ConsentActivity : ComponentActivity() {
    private val localPermission = registerForActivityResult(RequestPermission()) { allowed ->
        if (allowed) prepareVpn() else {
            graph.message.value = "Для локального сервера или прямого доступа к LAN нужно разрешение на локальную сеть"
            finish()
        }
    }

    private fun prepareVpn() {
        val intent = VpnService.prepare(this)
        if (intent == null) startTunnel() else request.launch(intent)
    }

    private val request = registerForActivityResult(StartActivityForResult()) {
        if (it.resultCode == RESULT_OK) startTunnel() else {
            graph.message.value = "Android не разрешил запуск VPN"
            finish()
        }
    }

    private fun startTunnel() {
        graph.command(TunnelService.START)
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return
        lifecycleScope.launch {
            val settings = withContext(Dispatchers.IO) { runCatching { graph.store.load() }.getOrNull() }
            if (settings?.selected == null) {
                startActivity(Intent(this@ConsentActivity, MainActivity::class.java))
                finish()
            } else if (Build.VERSION.SDK_INT >= 37 && needsLocalAccess(settings)) {
                localPermission.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
            } else prepareVpn()
        }
    }
}

class MainActivity : ComponentActivity(), Controls {
    override val settings get() = graph.store.settings
    override val storageUnavailable get() = graph.storageUnavailable
    override fun retryLoad() = graph.load()
    override val tunnel get() = graph.tunnel
    override val message get() = graph.message
    override fun dismiss() { message.value = null }

    private val notifications = registerForActivityResult(RequestPermission()) { requestConsent() }
    private val lan = registerForActivityResult(RequestPermission()) { allowed ->
        if (!allowed) message.value = "Без разрешения Android блокирует доступ к локальной сети"
    }
    private val profilePicker = registerForActivityResult(OpenDocument()) { uri ->
        if (uri != null) graph.perform("Не удалось импортировать .conf. Лимит файла 256 КБ") {
            val name = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
                ?.substringBeforeLast('.')?.filterNot(Char::isISOControl)?.trim()?.take(64)
                ?.takeIf(String::isNotBlank) ?: "Профиль"
            graph.store.load()
            val ignored = graph.store.add(name, read(uri))
            message.value = if (ignored == 0) "Добавлен профиль «$name»" else "Неизвестных полей пропущено: $ignored"
        }
    }
    private val rulesPicker = registerForActivityResult(OpenDocument()) { uri ->
        if (uri != null) graph.perform("Проверьте правила, адреса HTTPS и имена наборов") {
            graph.store.apply(RulesJson.decode(read(uri)))
            message.value = "Правила импортированы"
        }
    }
    private val rulesWriter = registerForActivityResult(CreateDocument("application/json")) { uri ->
        if (uri != null) graph.perform("Не удалось сохранить правила") {
            val json = RulesJson.encode(checkNotNull(settings.value).routing)
            checkNotNull(contentResolver.openOutputStream(uri, "wt")).use { it.write(json.encodeToByteArray()) }
            message.value = "Правила сохранены"
        }
    }

    private fun read(uri: Uri): String {
        require(uri.scheme == ContentResolver.SCHEME_CONTENT)
        val max = 256 * 1024
        val bytes = ByteArray(max + 1)
        var size = 0
        try {
            checkNotNull(contentResolver.openInputStream(uri)).use { stream ->
                while (size <= max) {
                    val count = stream.read(bytes, size, bytes.size - size)
                    if (count < 0) break
                    require(count > 0)
                    size += count
                }
            }
            require(size <= max)
            return bytes.decodeToString(endIndex = size, throwOnInvalidSequence = true)
        } finally {
            bytes.fill(0)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        setContent { AwgRoute(this) }
        lifecycleScope.launch {
            settings.collect { current ->
                if (Build.VERSION.SDK_INT >= 37 && current != null && tunnel.value.running &&
                    needsLocalAccess(current) && lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
                ) lan.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
            }
        }
    }

    override fun toggle() {
        when {
            tunnel.value.running -> graph.command(TunnelService.STOP)
            settings.value?.selected == null -> importProfile()
            Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED -> notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
            else -> requestConsent()
        }
    }

    private fun requestConsent() = startActivity(Intent(this, ConsentActivity::class.java))

    override fun importProfile() = profilePicker.launch(arrayOf("*/*"))
    override fun importRules() = rulesPicker.launch(arrayOf("*/*"))
    override fun exportRules() = rulesWriter.launch("rules.json")
    override fun select(id: String) = update { graph.store.select(id) }
    override fun remove(id: String) = update { graph.store.remove(id) }
    override fun apply(routing: Routing) = update { graph.store.apply(routing) }
    override fun preset(preset: Preset) = update {
        val text = assets.open("${preset.file}.json").bufferedReader().use { it.readText() }
        graph.store.apply(RulesJson.decode(text))
    }

    private fun update(action: suspend () -> Unit) = graph.perform("Не удалось сохранить изменения", action)

    override fun pinWidget() {
        val manager = AppWidgetManager.getInstance(this)
        if (!manager.isRequestPinAppWidgetSupported ||
            !manager.requestPinAppWidget(ComponentName(this, TunnelWidget::class.java), null, null)
        ) message.value = "Удерживайте свободное место на рабочем столе и выберите «Виджеты»"
    }

    override fun addTile() {
        if (Build.VERSION.SDK_INT >= 33) {
            getSystemService(StatusBarManager::class.java).requestAddTileService(
                ComponentName(this, TunnelTile::class.java), "AwgRoute",
                Icon.createWithResource(this, R.drawable.mark), mainExecutor
            ) { result ->
                message.value = when (result) {
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED -> "Плитка добавлена"
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> "Плитка уже добавлена"
                    else -> "Откройте редактирование шторки и добавьте AwgRoute"
                }
            }
        } else message.value = "Откройте редактирование шторки и добавьте AwgRoute"
    }
}
