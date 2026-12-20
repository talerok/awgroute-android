package io.awgroute.domain

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Shared across all service instances in the process. */
class EngineGuard {
    internal val mutex = Mutex()
    internal var unsafe = false
}

/**
 * One owner of the desired and observed state. Inputs and callbacks are confined
 * to the main dispatcher. A superseded request cannot publish its result.
 */
class TunnelReconciler(
    scope: CoroutineScope,
    private val profiles: TunnelProfiles,
    private val engine: TunnelEngine,
    private val recovery: TunnelRecovery,
    private val elapsed: () -> Long,
    private val networkPresent: () -> Boolean,
    private val publish: (Tunnel) -> Unit,
    private val record: (Diagnostic) -> Unit,
    private val finished: () -> Unit,
    private val ownership: EngineGuard = EngineGuard(),
    private val onTarget: suspend (TunnelTarget) -> Unit = {},
) {
    // Reference identity matters: STOP followed immediately by START is a new request.
    private class Request(val enabled: Boolean, val failure: Failure? = null)
    private val desired = MutableStateFlow<Request?>(null)
    private val policyGeneration = MutableStateFlow(0L)
    private var current: Tunnel = Tunnel.Off

    private var lastGood: TunnelTarget? = null
    private var closeFailed = false

    init {
        scope.launch {
            desired.filterNotNull().collectLatest { request ->
                if (request.enabled) {
                    ownership.mutex.withLock {
                        if (ownership.unsafe) disconnect(Failure.SHUTDOWN) else runSession(request)
                    }
                } else if (desired.value === request) {
                    val reason = if (closeFailed || ownership.unsafe) Failure.SHUTDOWN else request.failure
                    closeFailed = false
                    transition(reason?.let(Tunnel::Failed) ?: Tunnel.Off)
                    finished()
                }
            }
        }
    }

    fun connect() {
        if (desired.value?.enabled == true) return
        closeFailed = false
        transition(Tunnel.Starting)
        desired.value = Request(true)
    }

    fun reapply() {
        if (desired.value?.enabled == true) policyGeneration.value++
    }

    fun disconnect(reason: Failure? = null) {
        transition(Tunnel.Stopping)
        desired.value = Request(false, reason)
    }

    private suspend fun runSession(request: Request) {
        try {
            lastGood = null
            if (profiles.settings.value == null) {
                try {
                    profiles.load()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    disconnect(Failure.STORAGE)
                    return
                }
            }
            combine(profiles.settings.filterNotNull(), policyGeneration) { settings, generation ->
                settings.target to generation
            }.distinctUntilChanged().collectLatest { (target, _) ->
                if (desired.value !== request) return@collectLatest
                if (target == null) {
                    disconnect()
                } else {
                    transition(Tunnel.Starting)
                    try {
                        onTarget(target)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        disconnect(Failure.STORAGE)
                        return@collectLatest
                    }
                    if (desired.value === request) drive(request, target)
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            if (desired.value === request) disconnect(Failure.ENGINE)
        } finally {
            // A new service instance must never race shutdown of the process-wide Go engine.
            withContext(NonCancellable) {
                // A failed close must not kill the command collector. One
                // idempotent retry, then quarantine the process-wide engine.
                val failed = !closeEngine()
                if (failed) ownership.unsafe = !closeEngine()
                closeFailed = failed && desired.value?.enabled == false
            }
        }
    }

    private suspend fun closeEngine() = try {
        engine.stop()
        true
    } catch (_: Exception) {
        false
    } catch (_: LinkageError) {
        false
    }

    private suspend fun drive(request: Request, target: TunnelTarget) {
        var backoff = 1
        while (desired.value === request) {
            currentCoroutineContext().ensureActive()
            transition(Tunnel.Starting)
            recovery.startingSession(networkPresent())
            val result = try {
                engine.start(target)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                StartResult.Failed(Failure.ENGINE)
            }
            currentCoroutineContext().ensureActive()
            if (desired.value !== request || profiles.settings.value?.target != target) return
            val failure = when (result) {
                StartResult.Superseded -> continue
                is StartResult.Failed -> result.reason
                StartResult.Started -> {
                    val started = elapsed()
                    val mode = engine.protection
                    val effective = if (mode == Protection.LOCKDOWN) target.copy(routing = target.routing.lockedDown()) else target
                    val active = Tunnel.Active(started, applied = effective, protection = mode)
                    transition(active)
                    val cause = recovery.awaitRestart(elapsed, ::sample, engine::refresh) { contact ->
                        if (contact == Contact.RECENT) {
                            backoff = 1
                            lastGood = target
                        }
                        if (desired.value === request) transition(active.copy(contact = contact))
                    }
                    if (cause == null) {
                        record(Diagnostic(elapsed(), Event.RECOVER))
                        continue
                    }
                    cause
                }
            }
            val previous = lastGood
            if (failure == Failure.SHUTDOWN) {
                disconnect(failure)
                return
            }
            val replacement = previous != null && previous != target
            if (replacement && failure != Failure.PERMISSION && failure != Failure.UNSUPPORTED &&
                (!failure.retryable || backoff >= 4)
            ) {
                if (target.canRestore(previous)) {
                    val restored = try {
                        profiles.restoreIfCurrent(target, previous)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        false
                    }
                    if (restored) {
                        record(Diagnostic(elapsed(), Event.ROLLBACK, failure))
                        return
                    }
                }
                if (!failure.retryable && engine.blockTraffic()) {
                    transition(Tunnel.Blocked(failure))
                    return
                }
            }
            if (!failure.retryable) {
                disconnect(failure)
                return
            }
            transition(Tunnel.Retrying(failure, backoff))
            delay(backoff * 1_000L)
            if (!recovery.ready) transition(Tunnel.WaitingNetwork)
            recovery.awaitNetwork()
            backoff = (backoff * 2).coerceAtMost(60)
        }
    }

    private suspend fun sample() = try {
        engine.sample()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private fun transition(next: Tunnel) {
        if (current == next) return
        current = next
        val event = when (next) {
            Tunnel.Starting -> Event.START
            Tunnel.Off -> Event.STOP
            is Tunnel.Failed -> Event.FAILURE
            is Tunnel.Retrying -> Event.RETRY
            Tunnel.WaitingNetwork -> Event.OFFLINE
            is Tunnel.Blocked -> Event.BLOCK
            is Tunnel.Active -> when (next.contact) {
                Contact.RECENT -> Event.ONLINE
                Contact.OFFLINE -> Event.OFFLINE
                Contact.PARTIAL -> Event.PARTIAL
                Contact.CHECKING -> Event.CHECK
                else -> null
            }
            Tunnel.Stopping -> null
        }
        if (event != null) record(Diagnostic(elapsed(), event,
            (next as? Tunnel.Failed)?.reason ?: (next as? Tunnel.Retrying)?.reason ?: (next as? Tunnel.Blocked)?.reason,
            (next as? Tunnel.Retrying)?.seconds))
        publish(next)
    }
}
