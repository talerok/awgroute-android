package io.awgroute

import android.app.Application
import android.content.Context
import android.content.Intent
import io.awgroute.core.*
import io.awgroute.domain.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

internal val Context.graph get() = applicationContext as AwgApp

class AwgApp : Application() {
    internal val store by lazy { ProfileStore(AndroidVault(this)) }
    internal val tunnel = MutableStateFlow(Tunnel())
    internal val message = MutableStateFlow<String?>(null)
    internal val storageUnavailable = MutableStateFlow(false)
    internal val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    internal val engineDispatcher = Dispatchers.IO.limitedParallelism(1)
    internal val engine = CoroutineScope(SupervisorJob() + engineDispatcher)

    override fun onCreate() {
        super.onCreate()
        load()
        io.launch {
            combine(store.settings, tunnel) { settings, state -> settings to state }
                .collect { (settings, state) ->
                    runCatching { TunnelWidget.render(this@AwgApp, settings, state) }
                }
        }
    }

    internal fun load() {
        storageUnavailable.value = false
        perform("Не удалось открыть хранилище профилей") {
            try {
                store.load()
            } finally {
                storageUnavailable.value = store.settings.value == null
            }
        }
    }

    internal fun perform(error: String, action: suspend () -> Unit) {
        io.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: InvalidConfig) {
                message.value = "Проверьте поле ${e.field} в профиле"
            } catch (_: Exception) {
                message.value = error
            }
        }
    }

    internal fun command(action: String) {
        try {
            startForegroundService(Intent(this, TunnelService::class.java).setAction(action))
        } catch (_: Exception) {
            message.value = "Откройте приложение и повторите подключение"
        }
    }
}
