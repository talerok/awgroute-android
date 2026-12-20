package io.awgroute.domain

import kotlinx.coroutines.flow.StateFlow

/** Identifies the exact settings used for one start, without including any secrets. */
data class TunnelTarget(val profile: Profile, val routing: Routing)

val Settings.target: TunnelTarget? get() = selected?.let { TunnelTarget(it, routing) }

enum class Protection { STANDARD, ALWAYS_ON, LOCKDOWN }

enum class Contact { WAITING, RECENT, QUIET, CHECKING, OFFLINE, PARTIAL }

enum class Failure(val retryable: Boolean = false) {
    PERMISSION, SHUTDOWN, STORAGE, PROFILE, UNSUPPORTED, CERTIFICATE, RULE_URL, INVALID_RULES,
    INTERFACE(true), NETWORK(true), ENGINE(true), PEER_TIMEOUT(true)
}

sealed class Tunnel {
    data object Off : Tunnel()
    data object Starting : Tunnel()
    data class Active(
        val startedAt: Long,
        val contact: Contact = Contact.WAITING,
        val applied: TunnelTarget? = null,
        val protection: Protection = Protection.STANDARD,
    ) : Tunnel()
    data object WaitingNetwork : Tunnel()
    data class Blocked(val reason: Failure) : Tunnel()
    data class Retrying(val reason: Failure, val seconds: Int) : Tunnel()
    data object Stopping : Tunnel()
    data class Failed(val reason: Failure) : Tunnel()

    val running get() = this is Starting || this is Active || this is Retrying || this is WaitingNetwork || this is Blocked
    val managed get() = this is Active && protection != Protection.STANDARD
    val confirmed get() = this is Active && contact == Contact.RECENT
}

interface TunnelProfiles {
    val settings: StateFlow<Settings?>
    suspend fun load(): Settings
    suspend fun restoreIfCurrent(rejected: TunnelTarget, previous: TunnelTarget): Boolean = false
}

sealed interface StartResult {
    data object Started : StartResult
    data object Superseded : StartResult
    data class Failed(val reason: Failure) : StartResult
}

/** start replaces the current engine. stop releases all resources and must be idempotent. */
interface TunnelEngine {
    val protection: Protection get() = Protection.STANDARD
    suspend fun start(target: TunnelTarget): StartResult
    /** Null means the engine lost its peer, distinct from a peer with zero traffic. */
    suspend fun sample(): List<PeerStats>?
    suspend fun refresh(rebind: Boolean, peerMask: Long): Boolean = false
    suspend fun blockTraffic(): Boolean = false
    suspend fun stop()
}

enum class Event { START, ONLINE, OFFLINE, CHECK, RECOVER, ROLLBACK, BLOCK, PARTIAL, RETRY, STOP, FAILURE }

/** Only typed values may enter the diagnostic buffer. Never record throwable messages. */
data class Diagnostic(
    val elapsedMs: Long,
    val event: Event,
    val reason: Failure? = null,
    val retrySeconds: Int? = null,
)

// A rollback may never re-enable a blocked destination, restore a deleted
// profile, or turn a requested VPN route into a direct connection.
fun TunnelTarget.canRestore(previous: TunnelTarget): Boolean {
    if (this == previous) return false
    if (routing == previous.routing) return true
    if (profile != previous.profile) return false
    if (routing.fallback == Decision.REJECT || routing.rules.any { it.decision == Decision.REJECT }) return false
    return previous.routing.fallback != Decision.DIRECT && previous.routing.rules.none { it.decision == Decision.DIRECT }
}

val Tunnel.appliedProfile get() = (this as? Tunnel.Active)?.applied?.profile
