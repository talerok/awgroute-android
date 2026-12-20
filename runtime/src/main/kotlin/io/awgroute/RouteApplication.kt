package io.awgroute

import android.app.Application
import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.net.VpnService
import android.content.Context
import android.content.Intent
import io.awgroute.core.*
import io.awgroute.domain.*
import io.awgroute.presentation.Client
import io.awgroute.presentation.InvalidField
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

val Context.graph get() = applicationContext as RouteApplication

/** Application-lifetime composition root. Android components never escape into view models. */
abstract class RouteApplication : Application(), Client {
    internal val store by lazy { ProfileStore(AndroidVault(this)) }
    private val documents by lazy { Documents(this) }
    protected val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    internal val engineDispatcher = Dispatchers.IO.limitedParallelism(1)
    private var recoveryChecked = false
    internal val sessionIntent by lazy { SessionIntentStore(this) }
    internal val engineOwnership = EngineGuard()
    private val status = MutableStateFlow<Tunnel>(Tunnel.Off)
    private val error = MutableStateFlow<String?>(null)
    private val unavailable = MutableStateFlow(false)
    private val events = MutableStateFlow<List<Diagnostic>>(emptyList())

    final override val settings get() = store.settings
    final override val tunnel = status.asStateFlow()
    final override val message = error.asStateFlow()
    final override val storageUnavailable = unavailable.asStateFlow()
    final override val diagnostics = events.asStateFlow()

    abstract fun homeIntent(): Intent
    internal fun publish(value: Tunnel) { status.value = value }
    internal fun record(event: Diagnostic) {
        events.update { (listOf(event) + it).take(40) }
        if (event.event == Event.ROLLBACK) notifyUser("Изменения отклонены. Возвращаем прежнюю конфигурацию")
    }
    final override fun notifyUser(message: String?) { error.value = message }

    override fun onCreate() {
        super.onCreate()
        load()
    }

    final override fun load() {
        unavailable.value = false
        io.launch {
            try {
                store.load()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                unavailable.value = settings.value == null
                notifyUser("Не удалось открыть хранилище профилей")
            }
        }
    }

    // Only the first foreground Activity may recover a lost process. A
    // service/shortcut command always takes precedence over this fallback.
    internal fun recoverOnForeground() {
        if (recoveryChecked) return
        recoveryChecked = true
        val initialGeneration = commandGeneration
        io.launch {
            val restore = runCatching {
                val id = sessionIntent.savedId() ?: return@runCatching false
                val last = getSystemService(ActivityManager::class.java)
                    .getHistoricalProcessExitReasons(packageName, 0, 1).firstOrNull()
                val interrupted = when (last?.reason) {
                    ApplicationExitInfo.REASON_LOW_MEMORY, ApplicationExitInfo.REASON_SIGNALED,
                    ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE,
                    ApplicationExitInfo.REASON_ANR -> true
                    else -> false
                }
                val data = store.load()
                interrupted && last?.processName == packageName && data.selectedId == id &&
                    VpnService.prepare(this@RouteApplication) == null && !needsLocalAccess(data)
            }.getOrDefault(false)
            withContext(Dispatchers.Main.immediate) {
                if (restore && commandGeneration == initialGeneration && tunnel.value == Tunnel.Off) {
                    command(TunnelService.RESTORE)
                }
            }
        }
    }

    private var commandGeneration = 0L
    internal fun commandReceived() { commandGeneration++ }

    final override fun stop() = command(TunnelService.STOP)
    fun command(action: String) {
        try {
            startForegroundService(Intent(this, TunnelService::class.java).setAction(action))
        } catch (_: Exception) {
            notifyUser("Откройте приложение и повторите подключение")
        }
    }

    final override suspend fun select(id: String) = withContext(Dispatchers.IO) { store.select(id) }
    final override suspend fun remove(id: String) = withContext(Dispatchers.IO) { store.remove(id) }
    final override suspend fun apply(routing: Routing) = withContext(Dispatchers.IO) { store.apply(routing) }
    final override suspend fun preset(preset: Preset) = withContext(Dispatchers.IO) {
        val text = assets.open("${preset.file}.json").bufferedReader().use { it.readText() }
        store.apply(RulesJson.decode(text))
    }

    final override suspend fun addProfile(uri: String?) = withContext(Dispatchers.IO) {
        val current = store.load()
        val name = if (uri == null) "Профиль ${current.profiles.size + 1}" else documents.name(uri)
        try {
            store.add(name, documents.read(uri, "profile.conf"))
        } catch (e: InvalidConfig) {
            throw InvalidField(e.field)
        }
    }

    final override suspend fun readRules(uri: String?) = withContext(Dispatchers.IO) {
        store.apply(RulesJson.decode(documents.read(uri, "rules.json")))
    }

    final override suspend fun writeRules(uri: String?) = withContext(Dispatchers.IO) {
        documents.write(uri, RulesJson.encode(checkNotNull(settings.value).routing))
    }

    protected fun prepareTransferFolder() {
        io.launch { runCatching { documents.folder().mkdirs() } }
    }
}
