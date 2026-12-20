package io.awgroute

import android.net.VpnService
import android.net.ConnectivityManager
import java.net.NetworkInterface
import android.os.ParcelFileDescriptor
import io.awgroute.core.BoxConfig
import io.awgroute.core.ProfileStore
import io.awgroute.domain.*
import kotlin.coroutines.resume
import kotlinx.coroutines.*

internal val VpnService.protectionMode: Protection
    get() = when {
        isLockdownEnabled -> Protection.LOCKDOWN
        isAlwaysOn -> Protection.ALWAYS_ON
        else -> Protection.STANDARD
    }

internal object NativeBox {
    init { System.loadLibrary("awgroute") }
    external fun validate(config: ByteArray): Int
    external fun start(service: VpnService, fd: Int, config: ByteArray): Int
    external fun updateInterface(name: String, index: Int, mtu: Int, notify: Boolean): Boolean
    external fun refresh(mode: Int, mask: Long): Boolean
    external fun cancelStart()
    external fun stop(): Int
    external fun peerStats(): LongArray
}

/**
 * The service owns the Android descriptor. Go takes its own dup. Retaining
 * this descriptor until replacement or stop keeps the VPN route installed
 * during a transient backend failure. Only cancelStart may run concurrently.
 */
internal class AndroidTunnelEngine(
    private val service: VpnService,
    private val profiles: ProfileStore,
    private val dispatcher: CoroutineDispatcher,
) : TunnelEngine {
    private var tun: ParcelFileDescriptor? = null
    private var open = false
    private var shutdownFailed = false
    override var protection = Protection.STANDARD
        private set

    override suspend fun start(target: TunnelTarget): StartResult = withContext(dispatcher) {
        try {
            protection = service.protectionMode
            val config = profiles.config(service.noBackupFilesDir.resolve("rules.db").path, target, protection == Protection.LOCKDOWN)
                ?: return@withContext StartResult.Superseded
            try {
                ensureActive()
                if (NativeBox.validate(config.json) != 0) StartResult.Failed(Failure.PROFILE)
                else establish(target, config)
            } finally {
                config.json.fill(0)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: SecurityException) {
            StartResult.Failed(Failure.PERMISSION)
        } catch (_: LinkageError) {
            StartResult.Failed(Failure.UNSUPPORTED)
        } catch (_: IllegalArgumentException) {
            StartResult.Failed(Failure.PROFILE)
        } catch (_: Exception) {
            StartResult.Failed(if (shutdownFailed) Failure.SHUTDOWN else Failure.INTERFACE)
        }
    }

    private suspend fun establish(target: TunnelTarget, config: BoxConfig): StartResult {
        if (VpnService.prepare(service) != null) return StartResult.Failed(Failure.PERMISSION)
        if (profiles.settings.value?.target != target) return StartResult.Superseded
        // Stop the old packet reader while its interface is still up. Keep
        // the route until Android swaps in a fresh TUN for the new session.
        stopNative()
        currentCoroutineContext().ensureActive()
        val next = service.Builder().setSession(target.profile.name)
            .setConfigureIntent(openApp(service))
            .setMtu(config.mtu)
            .addAddress(BoxConfig.ADDRESS, 30)
            .addAddress(BoxConfig.ADDRESS_V6, 126)
            .addRoute("0.0.0.0", 0).addRoute("::", 0)
            .addDnsServer(BoxConfig.DNS)
            .addDisallowedApplication(service.packageName)
            .setMetered(false)
            .establish() ?: return StartResult.Failed(Failure.INTERFACE)
        val previous = tun
        tun = next
        previous?.close()
        currentCoroutineContext().ensureActive()
        return startNative(next.fd, config.json)
    }

    private suspend fun startNative(fd: Int, json: ByteArray): StartResult {
        val native = NativeBox
        val code = suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { native.cancelStart() }
            if (continuation.isActive) {
                val result = native.start(service, fd, json)
                open = result == 0
                continuation.resume(result)
            }
        }
        if (code == 0) {
            updateInterface(notify = false)
            return StartResult.Started
        }
        return StartResult.Failed(when (code) {
            2, 3, 4 -> Failure.PROFILE
            5 -> Failure.CERTIFICATE
            6 -> Failure.RULE_URL
            7, 9 -> Failure.NETWORK
            8 -> Failure.INVALID_RULES
            else -> Failure.ENGINE
        })
    }

    override suspend fun sample(): List<PeerStats>? = withContext(dispatcher) {
        if (protection != service.protectionMode) {
            stopNative()
            return@withContext null
        }
        val raw = NativeBox.peerStats()
        if (raw.isEmpty() || raw.size % 3 != 0) return@withContext null
        List(raw.size / 3) { i -> PeerStats(raw[i * 3], raw[i * 3 + 1], raw[i * 3 + 2]) }
    }

    override suspend fun refresh(rebind: Boolean, peerMask: Long) = withContext(dispatcher) {
        if (!open) return@withContext false
        val mode = when {
            !rebind -> 0
            updateInterface(notify = true) -> 2 // interface callback already resets sing-box
            else -> 1 // same interface, replace UDP sockets and clear stale connections
        }
        NativeBox.refresh(mode, peerMask)
    }

    private fun updateInterface(notify: Boolean): Boolean {
        val manager = service.getSystemService(ConnectivityManager::class.java)
        val link = manager.getLinkProperties(manager.activeNetwork) ?: return false
        val name = link.interfaceName ?: return false
        val index = try {
            NetworkInterface.getByName(name)?.index ?: return false
        } catch (_: java.net.SocketException) {
            return false
        }
        return NativeBox.updateInterface(name, index, link.mtu, notify)
    }

    override suspend fun blockTraffic() = withContext(dispatcher) {
        stopNative()
        tun != null
    }

    private fun stopNative() {
        if (open) {
            shutdownFailed = NativeBox.stop() != 0
            open = false
        }
        check(!shutdownFailed)
    }

    override suspend fun stop() = withContext(dispatcher) {
        try {
            stopNative()
        } finally {
            tun?.close()
            tun = null
        }
    }
}
