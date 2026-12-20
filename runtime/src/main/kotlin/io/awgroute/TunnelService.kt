package io.awgroute

import android.app.*
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.SystemClock
import io.awgroute.domain.*
import io.awgroute.presentation.label
import io.awgroute.runtime.R
import kotlinx.coroutines.*

class TunnelService : VpnService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val recovery = TunnelRecovery()
    private val monitor by lazy { RecoveryMonitor(this, recovery) }
    private val notifications get() = getSystemService(NotificationManager::class.java)
    private lateinit var engine: AndroidTunnelEngine
    private lateinit var reconciler: TunnelReconciler

    private var latestStartId = 0
    private var generation = 0L
    private var launchReason = Launch.USER
    private var restorePending = false

    override fun onCreate() {
        super.onCreate()
        notifications.createNotificationChannel(
            NotificationChannel(CHANNEL, "VPN", NotificationManager.IMPORTANCE_LOW)
        )
        monitor.start()
        engine = AndroidTunnelEngine(this, graph.store, graph.engineDispatcher)
        reconciler = TunnelReconciler(
            scope, graph.store, engine,
            recovery, SystemClock::elapsedRealtime, monitor::hasNetwork,
            publish = { state ->
                graph.publish(state)
                if (state.running) notifications.notify(ID, notification(state.label))
            },
            record = graph::record,
            finished = ::finishSession,
            ownership = graph.engineOwnership,
            onTarget = { target ->
                val reason = launchReason
                val saved = if (restorePending) graph.sessionIntent.savedId() else null
                val launch = if (restorePending) Launch.RESTORE else Launch.USER
                if (!launch.shouldConnect(target.profile.id, saved)) {
                    reconciler.disconnect()
                } else {
                    restorePending = false
                    graph.sessionIntent.save(target.profile.id, reason)
                }
            },
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        graph.commandReceived()
        latestStartId = startId
        startForeground(ID, notification(graph.tunnel.value.takeIf { it.running }?.label ?: "Подготовка VPN"))
        if (intent?.action == POLICY && graph.tunnel.value.running) {
            if (engine.protection != protectionMode && graph.tunnel.value is Tunnel.Active) reconciler.reapply()
            return START_STICKY
        }
        val reason = when {
            intent?.action == STOP -> Launch.STOP
            intent?.action == START -> Launch.USER
            intent?.action == SERVICE_INTERFACE || isAlwaysOn -> Launch.ALWAYS_ON
            intent == null || intent.action == RESTORE -> Launch.RESTORE
            else -> Launch.STOP
        }
        if (reason == Launch.STOP && isAlwaysOn && graph.tunnel.value.running) {
            graph.notifyUser("Отключите постоянную VPN в настройках Android")
            return START_STICKY
        }
        dispatch(reason)
        return if (reason == Launch.STOP) START_NOT_STICKY else START_STICKY
    }

    private fun dispatch(reason: Launch) {
        generation++
        launchReason = reason
        restorePending = reason == Launch.RESTORE
        when {
            reason == Launch.REVOKED -> reconciler.disconnect(Failure.PERMISSION)
            reason == Launch.STOP -> reconciler.disconnect()
            prepare(this) != null -> reconciler.disconnect(Failure.PERMISSION)
            else -> reconciler.connect()
        }
    }

    private fun finishSession() {
        val token = generation
        val id = latestStartId
        val reason = if (launchReason == Launch.REVOKED) Launch.REVOKED else Launch.STOP
        scope.launch {
            try {
                graph.sessionIntent.save(null, reason)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                graph.notifyUser("Не удалось сохранить отключение VPN")
            }
            if (generation == token && stopSelfResult(id)) stopForeground(STOP_FOREGROUND_REMOVE)
        }
    }

    override fun onRevoke() {
        scope.launch {
            graph.commandReceived()
            dispatch(Launch.REVOKED)
        }
    }

    override fun onDestroy() {
        monitor.stop()
        scope.cancel()
        if (graph.tunnel.value !is Tunnel.Failed) graph.publish(Tunnel.Off)
        super.onDestroy()
    }

    private fun notification(status: String): Notification {
        val name = graph.tunnel.value.appliedProfile?.name ?: "AwgRoute"
        val stop = PendingIntent.getService(this, 2, Intent(this, TunnelService::class.java).setAction(STOP),
            PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.vpn_status)
            .setContentTitle(name).setContentText(if (isLockdownEnabled) "$status · Блокировка без VPN" else status).setContentIntent(openApp(this))
            .setOngoing(true).setOnlyAlertOnce(true).setVisibility(Notification.VISIBILITY_PRIVATE)
            .apply { if (!isAlwaysOn) addAction(Notification.Action.Builder(null, "Отключить", stop).build()) }
            .build()
    }

    companion object {
        private const val POLICY = "android.net.action.VPN_MANAGER_EVENT"
        const val RESTORE = "io.awgroute.RESTORE"
        const val START = "io.awgroute.START"
        const val STOP = "io.awgroute.STOP"
        private const val CHANNEL = "tunnel"
        private const val ID = 7
    }
}

fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(
    context, 0, context.graph.homeIntent(), PendingIntent.FLAG_IMMUTABLE
)
