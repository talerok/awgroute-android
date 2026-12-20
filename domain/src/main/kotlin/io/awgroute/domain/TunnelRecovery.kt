package io.awgroute.domain

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest

/** Snapshot for one engine generation. No endpoint addresses or keys leave the backend. */
data class PeerStats(val handshake: Long, val received: Long, val sent: Long = 0) {
    fun advancedSince(previous: PeerStats) =
        received > previous.received || handshake > previous.handshake
}

/**
 * Confined to the service's main dispatcher. Network and power signals continue
 * across engine generations. Each watch owns its own sample history.
 */
class TunnelRecovery {
    private enum class Action { MONITOR, WAIT_FOR_NETWORK, CHECK, RESTART }

    private var network: Long? = null
    private var online = false
    private var idle = false
    private var screenOffAt: Long? = null
    private var pending = Action.MONITOR

    private data class Signal(val action: Action, val handle: Long?, val validated: Boolean)
    private var validated = false
    private val action = MutableStateFlow(Signal(Action.WAIT_FOR_NETWORK, null, false))
    val ready get() = online && !idle

    private fun publish() {
        action.value = Signal(if (ready) pending else Action.WAIT_FOR_NETWORK, network, validated)
    }

    // Network identity is retained across onLost, which can be followed by the same handle.
    fun networkChanged(handle: Long, available: Boolean, validated: Boolean = true) {
        this.validated = validated
        if (network != null && network != handle) pending = Action.RESTART
        else if (network != null && !online && available) requestCheck()
        network = handle
        online = available
        publish()
    }

    fun networkLost(handle: Long) {
        if (network == handle) {
            online = false
            publish()
        }
    }

    fun powerChanged(interactive: Boolean, inIdle: Boolean, now: Long) {
        if (inIdle) requestCheck()
        // Maintenance windows during Doze are not a user wake-up.
        idle = inIdle || (idle && !interactive)
        if (!interactive) {
            if (screenOffAt == null) screenOffAt = now
        } else {
            screenOffAt?.let { if (now - it >= LONG_SLEEP_MS) requestCheck() }
            screenOffAt = null
        }
        publish()
    }

    private fun requestCheck() {
        if (pending != Action.RESTART) pending = Action.CHECK
    }

    fun startingSession(hasDefaultNetwork: Boolean) {
        // The first capabilities callback may arrive after startCommand. An
        // existing default network is not a restoration in that case.
        val available = if (network == null) hasDefaultNetwork else online
        pending = if (available && !idle) Action.MONITOR else Action.CHECK
        publish()
    }

    suspend fun awaitNetwork() {
        action.first { it.action != Action.WAIT_FOR_NETWORK }
    }

    /** Null requests a fresh session after an unsupported or failed transport refresh. */
    suspend fun awaitRestart(
        elapsed: () -> Long,
        sample: suspend () -> List<PeerStats>?,
        refresh: suspend (Boolean, Long) -> Boolean = { _, _ -> false },
        report: (Contact) -> Unit,
    ): Failure? = coroutineScope {
        val restart = CompletableDeferred<Failure?>()
        val health = TunnelHealthMonitor()
        suspend fun readStats(): List<PeerStats>? {
            val value = sample()
            if (!value.isNullOrEmpty()) return value
            restart.complete(Failure.ENGINE)
            return null
        }
        val job = launch {
            action.collectLatest { next ->
                when (next.action) {
                    Action.WAIT_FOR_NETWORK -> report(Contact.OFFLINE)
                    Action.MONITOR -> {
                        var quietDelay = 3_000L
                        while (true) {
                            val stats = readStats() ?: return@collectLatest
                            val contact = health.observe(stats, elapsed())
                            if (health.unanswered) {
                                report(Contact.CHECKING)
                                if (!refresh(true, stats.probeMask())) {
                                    restart.complete(Failure.PEER_TIMEOUT)
                                    return@collectLatest
                                }
                                delay(8_000L)
                                val checked = readStats() ?: return@collectLatest
                                if (!checked.progressSince(stats)) {
                                    restart.complete(Failure.PEER_TIMEOUT)
                                    return@collectLatest
                                }
                                continue
                            }
                            report(contact)
                            if (contact == Contact.WAITING) {
                                delay(quietDelay)
                                quietDelay = (quietDelay * 2).coerceAtMost(30_000L)
                            } else delay(30_000L)
                        }
                    }
                    Action.CHECK, Action.RESTART -> {
                        report(Contact.CHECKING)
                        val before = readStats() ?: return@collectLatest
                        // A new network handle cancels and restarts this delay,
                        // even when the previous action was also RESTART.
                        delay(if (next.validated) 1_500L else 3_000L)
                        val now = readStats() ?: return@collectLatest
                        val moving = now.progressSince(before)
                        val changed = next.action == Action.RESTART
                        val mask = now.probeMask()
                        if (changed || (!moving && mask != 0L)) {
                            if (!refresh(changed, mask)) {
                                restart.complete(null)
                                return@collectLatest
                            }
                            if (mask != 0L) {
                                delay(6_000L)
                                val probe = readStats() ?: return@collectLatest
                                if (!probe.progressSince(now)) {
                                    if (changed || !refresh(true, mask)) {
                                        restart.complete(Failure.PEER_TIMEOUT)
                                        return@collectLatest
                                    }
                                    delay(8_000L)
                                    val rebound = readStats() ?: return@collectLatest
                                    if (!rebound.progressSince(probe)) {
                                        restart.complete(Failure.PEER_TIMEOUT)
                                        return@collectLatest
                                    }
                                }
                            }
                        }
                        pending = Action.MONITOR
                        publish()
                    }
                }
            }
        }
        val reason = restart.await()
        job.cancelAndJoin()
        reason
    }

    companion object {
        const val LONG_SLEEP_MS = 90_000L
    }
}
