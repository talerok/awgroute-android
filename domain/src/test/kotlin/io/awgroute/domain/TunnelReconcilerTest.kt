package io.awgroute.domain

import kotlin.test.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class TunnelReconcilerTest {
    private val a = Profile("a", "secret name", "private endpoint")
    private val b = Profile("b", "second", "another endpoint")
    private val config = Settings(listOf(a, b), a.id)
    private val repository = object : TunnelProfiles {
        override val settings = MutableStateFlow<Settings?>(config)
        override suspend fun load() = checkNotNull(settings.value)
        override suspend fun restoreIfCurrent(rejected: TunnelTarget, previous: TunnelTarget): Boolean {
            val current = checkNotNull(settings.value)
            if (current.target != rejected || previous.profile !in current.profiles) return false
            settings.value = current.copy(selectedId = previous.profile.id, routing = previous.routing)
            return true
        }
    }
    private val recovery = TunnelRecovery()
    private val starts = mutableListOf<TunnelTarget>()
    private val states = mutableListOf<Tunnel>()
    private val events = mutableListOf<Diagnostic>()
    private var stops = 0
    private var closeFailures = 0
    private var finished = 0
    private var result: suspend () -> StartResult = { StartResult.Started }
    private var stats: PeerStats? = PeerStats(1, 100)
    private val engine = object : TunnelEngine {
        override suspend fun start(target: TunnelTarget): StartResult {
            starts += target
            return result()
        }
        override suspend fun stop() {
            if (++stops <= closeFailures) throw java.io.IOException()
        }
        override suspend fun blockTraffic() = true
        override suspend fun sample() = stats?.let(::listOf)
    }

    private fun TestScope.controller(): TunnelReconciler {
        recovery.networkChanged(1, true)
        return TunnelReconciler(backgroundScope, repository, engine, recovery, { currentTime },
            { true }, states::add, events::add, { finished++ })
    }

    @Test fun oneStartPerEffectiveProfileAndNoSecretsInDiagnostics() = runTest {
        val c = controller()
        c.connect()
        c.connect()
        runCurrent()
        assertTrue(states.last().confirmed)
        repository.settings.value = config.copy(profiles = listOf(a))
        runCurrent()
        assertEquals(1, starts.size)
        repository.settings.value = config.copy(selectedId = b.id)
        runCurrent()
        repository.settings.value = config.copy(selectedId = b.id, routing = Routing(fallback = Decision.DIRECT))
        runCurrent()
        assertEquals(listOf(a, b, b), starts.map { it.profile })
        assertEquals(Decision.DIRECT, starts.last().routing.fallback)
        repository.settings.value = Settings()
        runCurrent()
        assertEquals(Tunnel.Off, states.last())
        assertEquals(1, stops)
        assertFalse(events.toString().contains(a.name))
        assertFalse(events.toString().contains(a.endpoint))
    }

    @Test fun transientFailuresBackOffAndStopCancelsRetry() = runTest {
        val c = controller()
        result = { StartResult.Failed(Failure.NETWORK) }
        c.connect()
        runCurrent()
        for (seconds in listOf(1, 2, 4, 8, 16, 32, 60, 60)) {
            assertEquals(Tunnel.Retrying(Failure.NETWORK, seconds), states.last())
            advanceTimeBy(seconds * 1000L)
            runCurrent()
        }
        c.disconnect()
        advanceTimeBy(120_000)
        assertEquals(9, starts.size)
        assertEquals(Tunnel.Off, states.last())
        assertEquals(1, finished)
    }

    @Test fun offlineRetryWaitsForNetworkAndCanBeSuperseded() = runTest {
        val c = controller()
        result = { StartResult.Failed(Failure.INTERFACE) }
        c.connect()
        runCurrent()
        recovery.networkLost(1)
        advanceTimeBy(10_000)
        assertEquals(1, starts.size)
        assertEquals(Tunnel.WaitingNetwork, states.last())
        result = { StartResult.Started }
        recovery.networkChanged(2, true)
        runCurrent()
        assertTrue(states.last().confirmed)
        assertEquals(2, starts.size)
        c.disconnect(Failure.PERMISSION)
        advanceTimeBy(5_000)
        assertEquals(Tunnel.Failed(Failure.PERMISSION), states.last())
    }

    @Test fun newProfileCancelsBlockedStartBeforeOpeningNext() = runTest {
        var cancelled = false
        result = { try { awaitCancellation() } finally { cancelled = true } }
        val c = controller()
        c.connect()
        runCurrent()
        result = { assertTrue(cancelled); StartResult.Started }
        repository.settings.value = config.copy(selectedId = b.id)
        runCurrent()
        assertTrue(states.last().confirmed)
        assertEquals(listOf(a, b), starts.map { it.profile })
        assertEquals(0, finished)
    }

    @Test fun permanentFailureStopsAndDoesNotRetry() = runTest {
        val c = controller()
        result = { StartResult.Failed(Failure.PROFILE) }
        c.connect()
        advanceTimeBy(90_000)
        assertEquals(Tunnel.Failed(Failure.PROFILE), states.last())
        assertEquals(1, starts.size)
        assertEquals(1, stops)
        assertEquals(1, finished)
    }

    @Test fun rapidStopStartCannotPublishOldStop() = runTest {
        val c = controller()
        c.connect()
        runCurrent()
        c.disconnect()
        c.connect()
        runCurrent()
        assertEquals(2, starts.size)
        assertEquals(1, stops)
        assertEquals(0, finished)
        assertTrue(states.last().confirmed)
    }

    @Test fun staleTransportOnWakeRestartsButManualStopWins() = runTest {
        val c = controller()
        c.connect()
        runCurrent()
        recovery.powerChanged(false, true, currentTime)
        runCurrent()
        recovery.powerChanged(true, false, currentTime)
        advanceTimeBy(2_000)
        assertEquals(2, starts.size)
        recovery.networkChanged(4, true)
        advanceTimeBy(500)
        c.disconnect()
        advanceTimeBy(5_000)
        assertEquals(2, starts.size)
        assertEquals(Tunnel.Off, states.last())
    }

    @Test fun failedNativeStatusRestartsAndResetsBackoffOnFirstReply() = runTest {
        stats = null
        controller().connect()
        runCurrent()
        assertEquals(Tunnel.Retrying(Failure.ENGINE, 1), states.last())
        advanceTimeBy(1_001)
        assertEquals(Tunnel.Retrying(Failure.ENGINE, 2), states.last())
        stats = PeerStats(10, 40)
        advanceTimeBy(2_000)
        assertTrue(states.last().confirmed)
        stats = null
        advanceTimeBy(30_000)
        assertEquals(Tunnel.Retrying(Failure.ENGINE, 1), states.last())
    }

    @Test fun intermittentTrafficDoesNotTriggerContinuousTransmissionTimeout() {
        val peer = PeerActivity()
        peer.observe(PeerStats(1, 10), 0)
        peer.observe(PeerStats(1, 10, 100), 30_000)
        peer.observe(PeerStats(1, 10, 200), 180_000)
        assertFalse(peer.unanswered)
        for (i in 1..3) peer.observe(PeerStats(1, 10, 200L + i), 180_000 + i * 30_000L)
        assertTrue(peer.unanswered)
        peer.observe(PeerStats(1, 11, 203), 300_000)
        assertFalse(peer.unanswered)
    }

    @Test fun replacementServiceWaitsForPreviousNativeShutdown() = runTest {
        val owner = EngineGuard()
        val closing = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val firstScope = CoroutineScope(backgroundScope.coroutineContext + Job(backgroundScope.coroutineContext.job))
        val old = object : TunnelEngine by engine {
            override suspend fun stop() {
                closing.complete(Unit)
                release.await()
                stops++
            }
        }
        fun session(scope: CoroutineScope, backend: TunnelEngine) = TunnelReconciler(
            scope, repository, backend, TunnelRecovery().apply { networkChanged(1, true) },
            { currentTime }, { true }, states::add, events::add, { finished++ }, owner,
        )
        session(firstScope, old).connect()
        runCurrent()
        firstScope.cancel()
        closing.await()
        try {
            session(backgroundScope, engine).connect()
            runCurrent()
            assertEquals(1, starts.size)
        } finally {
            release.complete(Unit)
        }
        runCurrent()
        assertEquals(1, stops)
        assertEquals(2, starts.size)
        assertTrue(states.last().confirmed)
    }

    @Test fun profileChangeDuringBackoffCancelsScheduledStart() = runTest {
        result = { StartResult.Failed(Failure.NETWORK) }
        controller().connect()
        runCurrent()
        result = { StartResult.Started }
        repository.settings.value = config.copy(selectedId = b.id)
        advanceTimeBy(65_000)
        assertEquals(listOf(a, b), starts.map { it.profile })
        assertTrue(states.last().confirmed)
    }

    @Test fun failedCloseDoesNotKillCommandLoop() = runTest {
        val c = controller()
        closeFailures = 1
        c.connect()
        runCurrent()
        c.disconnect()
        runCurrent()
        assertEquals(Tunnel.Failed(Failure.SHUTDOWN), states.last())
        assertEquals(1, finished)
        c.connect()
        runCurrent()
        assertEquals(2, starts.size)
        assertTrue(states.last().confirmed)
    }

    @Test fun unsafeEngineCannotBeStartedAfterFailedCleanup() = runTest {
        val c = controller()
        closeFailures = 2
        c.connect()
        runCurrent()
        c.disconnect()
        runCurrent()
        c.connect()
        runCurrent()
        assertEquals(1, starts.size)
        assertEquals(Tunnel.Failed(Failure.SHUTDOWN), states.last())
        assertEquals(2, finished)
    }

    @Test fun rejectedReplacementRestoresConfirmedProfileOnce() = runTest {
        val c = controller()
        c.connect()
        runCurrent()
        result = { if (starts.last().profile == b) StartResult.Failed(Failure.PROFILE) else StartResult.Started }
        repository.settings.value = config.copy(selectedId = b.id)
        runCurrent()
        assertEquals(listOf(a,b,a), starts.map { it.profile })
        assertEquals(a, states.last().appliedProfile)
        assertEquals(1, events.count { it.event == Event.ROLLBACK })
        assertEquals(0, finished)
    }

    @Test fun stricterRulesAreNeverRolledBackToPermissiveOnes() = runTest {
        val c = controller()
        c.connect()
        runCurrent()
        result = { StartResult.Failed(Failure.INVALID_RULES) }
        repository.settings.value = config.copy(routing = Routing(fallback = Decision.REJECT))
        runCurrent()
        assertEquals(Tunnel.Blocked(Failure.INVALID_RULES), states.last())
        assertEquals(Decision.REJECT, repository.settings.value?.routing?.fallback)
        assertEquals(0, finished)
        c.disconnect()
        runCurrent()
        assertEquals(1, stops)
    }

    @Test fun stickyRestoreRequiresMatchingIntentAndLockdownForbidsDirect() {
        assertTrue(Launch.RESTORE.shouldConnect(a.id, a.id))
        assertFalse(Launch.RESTORE.shouldConnect(b.id, a.id))
        assertFalse(Launch.RESTORE.shouldConnect(a.id, null))
        assertFalse(Launch.REVOKED.shouldConnect(a.id, a.id))
        assertTrue(Launch.ALWAYS_ON.shouldConnect(a.id, null))
        assertFalse(Launch.ALWAYS_ON.shouldConnect(null, null))
        val direct = Rule(listOf(Matcher(Kind.PRIVATE_ADDRESS)), Decision.DIRECT)
        val routing = Routing(listOf(direct), fallback = Decision.DIRECT)
        assertEquals(Decision.REJECT, routing.lockedDown().rules.single().decision)
        assertEquals(Decision.REJECT, routing.lockedDown().fallback)
        assertEquals(Decision.DIRECT, routing.fallback)
    }
}
