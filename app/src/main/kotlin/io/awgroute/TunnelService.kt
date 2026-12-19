package io.awgroute

import android.app.*
import android.content.Intent
import android.net.*
import android.os.SystemClock
import io.awgroute.core.BoxConfig
import io.awgroute.domain.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

internal object NativeBox {
    init { System.loadLibrary("awgroute") }
    external fun start(fd: Int, config: ByteArray): Int
    external fun cancelStart()
    external fun stop()
    external fun lastHandshake(): Long
}

/** The engine dispatcher owns the TUN. Only startup cancellation may run concurrently. */
class TunnelService : VpnService() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observer: Job? = null
    @Volatile private var generation = 0L
    private var open = false // accessed only on graph.engine
    @Volatile private var starting = false
    private val notifications get() = getSystemService(NotificationManager::class.java)
    private val connectivity get() = getSystemService(ConnectivityManager::class.java)
    private val monitor = object : ConnectivityManager.NetworkCallback() {
        private var previous: Network? = null

        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)) return
            val changed = previous != null && previous != network
            previous = network
            if (changed) serviceScope.launch {
                if (observer?.isActive == true) graph.store.settings.value?.selected?.let(::restart)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        notifications.createNotificationChannel(
            NotificationChannel(CHANNEL, "VPN", NotificationManager.IMPORTANCE_LOW)
        )
        connectivity.registerDefaultNetworkCallback(monitor)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(ID, notification("AwgRoute", "Подготовка VPN"))
        when (intent?.action) {
            START -> connect()
            STOP -> disconnect()
            else -> disconnect()
        }
        return START_NOT_STICKY
    }

    private fun connect() {
        if (observer?.isActive == true) {
            showStatus()
            return
        }
        graph.tunnel.value = Tunnel(Phase.STARTING)
        observer = serviceScope.launch {
            try {
                withContext(Dispatchers.IO) { graph.store.load() }
                graph.store.settings.filterNotNull().map { it.selected to it.routing }
                    .distinctUntilChanged().collect { (profile, _) ->
                        if (profile == null) disconnect() else restart(profile)
                    }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                disconnect("Не удалось загрузить профиль")
            }
        }
    }

    private fun restart(profile: Profile) {
        val token = ++generation
        if (starting) NativeBox.cancelStart()
        graph.tunnel.value = Tunnel(Phase.STARTING)
        showStatus()
        graph.engine.launch {
            val result = try {
                val config = graph.store.config(noBackupFilesDir.resolve("rules.db").path)
                if (token != generation) {
                    config?.json?.fill(0)
                    return@launch
                }
                if (config == null) -1 else establish(profile, config, token)
            } catch (_: Exception) {
                -1
            } catch (_: LinkageError) {
                -2
            }
            serviceScope.launch status@{
                if (token != generation) return@status
                if (result != 0) {
                    disconnect(when (result) {
                        2, 3 -> "Движок отклонил профиль или правила"
                        4 -> "Не удалось запустить VPN. Проверьте профиль и доступ к наборам правил"
                        5 -> "Не удалось проверить сертификат сервера правил"
                        6 -> "Сервер отклонил загрузку правил. Проверьте ссылку"
                        7 -> "Не удалось определить адрес сервера правил"
                        8 -> "Ошибка загрузки набора правил. Проверьте сеть и формат файла"
                        -2 -> "Движок недоступен для этого устройства"
                        else -> "Не удалось создать VPN. Проверьте разрешение"
                    })
                } else {
                    graph.tunnel.value = Tunnel(Phase.ACTIVE, SystemClock.elapsedRealtime())
                    showStatus()
                    while (token == generation) {
                        delay(if (graph.tunnel.value.handshake == 0L) 3000 else 30000)
                        if (token != generation) break
                        val stamp = withContext(graph.engineDispatcher) {
                            NativeBox.lastHandshake()
                        }
                        if (token == generation && stamp != graph.tunnel.value.handshake) {
                            graph.tunnel.value = graph.tunnel.value.copy(handshake = stamp)
                            showStatus()
                        }
                    }
                }
            }
        }
    }

    private fun establish(profile: Profile, config: BoxConfig, token: Long): Int {
        try {
            check(prepare(this) == null)
            // Exclude only the engine UID. Capture both address families, including DNS.
            val tun = Builder().setSession(profile.name)
                .setConfigureIntent(openApp(this))
                .setMtu(config.mtu)
                .addAddress(BoxConfig.ADDRESS, 30)
                .addAddress(BoxConfig.ADDRESS_V6, 126)
                .addRoute("0.0.0.0", 0).addRoute("::", 0)
                .addDnsServer(BoxConfig.DNS)
                .addDisallowedApplication(packageName)
                .setMetered(false)
                .establish() ?: return -1
            return tun.use {
                // Android swaps in the new interface before the previous one is closed.
                closeBox()
                val backend = NativeBox
                starting = true
                if (token != generation) return -1
                backend.start(it.fd, config.json).also { code -> open = code == 0 }
            }
        } finally {
            starting = false
            config.json.fill(0)
        }
    }

    private fun closeBox() {
        if (open) {
            NativeBox.stop()
            open = false
        }
    }

    private fun disconnect(failure: String? = null) {
        val token = ++generation
        if (starting) NativeBox.cancelStart()
        observer?.cancel()
        observer = null
        graph.tunnel.value = Tunnel(Phase.STOPPING)
        graph.engine.launch {
            closeBox()
            serviceScope.launch {
                if (generation == token) {
                    graph.tunnel.value = if (failure == null) Tunnel() else Tunnel(Phase.FAILED, failure = failure)
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
        }
    }

    override fun onRevoke() {
        serviceScope.launch { disconnect("Разрешение VPN отозвано") }
    }

    override fun onDestroy() {
        generation++
        if (starting) NativeBox.cancelStart()
        connectivity.unregisterNetworkCallback(monitor)
        serviceScope.cancel()
        graph.engine.launch { closeBox() }
        if (graph.tunnel.value.phase != Phase.FAILED) graph.tunnel.value = Tunnel()
        super.onDestroy()
    }

    private fun showStatus() {
        val name = graph.store.settings.value?.selected?.name ?: "AwgRoute"
        notifications.notify(ID, notification(name, graph.tunnel.value.label))
    }

    private fun notification(name: String, status: String): Notification {
        val stop = PendingIntent.getService(this, 2, Intent(this, TunnelService::class.java).setAction(STOP),
            PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.mark)
            .setContentTitle(name).setContentText(status).setContentIntent(openApp(this))
            .setOngoing(true).setOnlyAlertOnce(true).setVisibility(Notification.VISIBILITY_PRIVATE)
            .addAction(Notification.Action.Builder(null, "Отключить", stop).build()).build()
    }

    companion object {
        const val START = "io.awgroute.START"
        const val STOP = "io.awgroute.STOP"
        private const val CHANNEL = "tunnel"
        private const val ID = 7
    }
}
