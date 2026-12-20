package io.awgroute.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.awgroute.domain.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*

data class ScreenState(
    val settings: Settings? = null,
    val storageUnavailable: Boolean = false,
    val tunnel: Tunnel = Tunnel.Off,
    val message: String? = null,
    val diagnostics: List<Diagnostic> = emptyList(),
)

enum class Request { CONNECT, PROFILE, READ_RULES, WRITE_RULES, VPN_SETTINGS, WIDGET, TILE }

/** The UI receives immutable state. Requests requiring an Activity are consumed once. */
interface Controls {
    val state: StateFlow<ScreenState>
    fun retryLoad()
    fun dismiss()
    fun toggle()
    fun importProfile()
    fun select(id: String)
    fun remove(id: String)
    fun apply(routing: Routing)
    fun preset(preset: Preset)
    fun importRules()
    fun exportRules()
    fun vpnSettings()
    fun pinWidget()
    fun addTile()
    fun importFromFolder(rules: Boolean)
    fun saveToFolder()
}

interface Client {
    val settings: StateFlow<Settings?>
    val storageUnavailable: StateFlow<Boolean>
    val tunnel: StateFlow<Tunnel>
    val message: StateFlow<String?>
    val diagnostics: StateFlow<List<Diagnostic>>
    fun notifyUser(message: String?)
    fun load()
    fun stop()
    suspend fun select(id: String)
    suspend fun remove(id: String)
    suspend fun apply(routing: Routing)
    suspend fun preset(preset: Preset)
    suspend fun addProfile(uri: String?): Int
    suspend fun readRules(uri: String?)
    suspend fun writeRules(uri: String?)
}

class AwgViewModel(private val client: Client) : ViewModel(), Controls {
    private val requests = Channel<Request>(Channel.BUFFERED)
    val effects = requests.receiveAsFlow()

    override val state = combine(
        client.settings, client.storageUnavailable, client.tunnel, client.message, client.diagnostics,
    ) { settings, unavailable, tunnel, message, events ->
        ScreenState(settings, unavailable, tunnel, message, events)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, ScreenState())

    private fun request(value: Request) {
        viewModelScope.launch { requests.send(value) }
    }

    override fun toggle() {
        when {
            client.tunnel.value.managed -> vpnSettings()
            client.tunnel.value.running -> client.stop()
            client.tunnel.value == Tunnel.Stopping -> return
            client.settings.value?.selected == null -> importProfile()
            else -> request(Request.CONNECT)
        }
    }

    override fun dismiss() = client.notifyUser(null)
    override fun retryLoad() = client.load()
    override fun importProfile() = request(Request.PROFILE)
    override fun importRules() = request(Request.READ_RULES)
    override fun exportRules() = request(Request.WRITE_RULES)
    override fun vpnSettings() = request(Request.VPN_SETTINGS)
    override fun pinWidget() = request(Request.WIDGET)
    override fun addTile() = request(Request.TILE)
    override fun select(id: String) = update { client.select(id) }
    override fun remove(id: String) = update { client.remove(id) }
    override fun apply(routing: Routing) = update { client.apply(routing) }
    override fun preset(preset: Preset) = update { client.preset(preset) }
    override fun importFromFolder(rules: Boolean) = if (rules) readRules(null) else addProfile(null)
    override fun saveToFolder() = writeRules(null)

    fun addProfile(uri: String?) = update("Не удалось импортировать .conf. Проверьте файл и лимит 256 КБ") {
        val ignored = client.addProfile(uri)
        client.notifyUser(if (ignored == 0) "Профиль добавлен" else "Пропущено полей: $ignored")
    }

    fun readRules(uri: String?) = update("Проверьте правила, адреса HTTPS и имена наборов") {
        client.readRules(uri)
        client.notifyUser("Правила импортированы")
    }

    fun writeRules(uri: String?) = update("Не удалось сохранить правила") {
        client.writeRules(uri)
        client.notifyUser(if (uri == null) "Файл rules-export.json сохранён" else "Правила сохранены")
    }

    private fun update(error: String = "Не удалось сохранить изменения", action: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: InvalidField) {
                client.notifyUser("Проверьте поле ${e.field} в профиле")
            } catch (_: Exception) {
                client.notifyUser(error)
            }
        }
    }
}

class InvalidField(val field: String) : IllegalArgumentException()
