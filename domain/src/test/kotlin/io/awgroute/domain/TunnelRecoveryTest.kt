package io.awgroute.domain

import kotlin.test.*
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class TunnelRecoveryTest {
    private val recovery = TunnelRecovery()
    private var stats = PeerStats(100, 40)
    private var restarts = 0
    private var contact = Contact.WAITING

    private fun TestScope.start(online: Boolean = true, initialCallback: Boolean = true) = backgroundScope.launch {
        if (online && initialCallback) recovery.networkChanged(1, available = true)
        recovery.startingSession(hasDefaultNetwork = online)
        recovery.awaitRestart({ currentTime }, { listOf(stats) }) { contact = it }
        restarts++
    }.also { runCurrent() }

    @Test fun delayedFirstCallbackDoesNotRestartANewSession() = runTest {
        start(initialCallback = false)
        recovery.networkChanged(1, true)
        advanceTimeBy(4_000)
        assertEquals(0, restarts)
        assertEquals(Contact.RECENT, contact)
    }

    @Test fun wakingOnTheSameNetworkRecoversOnce() = runTest {
        start()
        recovery.powerChanged(false, false, currentTime)
        advanceTimeBy(120_000)
        recovery.powerChanged(true, false, currentTime)
        runCurrent()
        assertEquals(Contact.CHECKING, contact)
        recovery.powerChanged(true, false, currentTime)
        recovery.networkChanged(1, true)
        advanceTimeBy(5_000)
        assertEquals(1, restarts)
    }

    @Test fun deepIdleWaitsForWakeEvenDuringMaintenance() = runTest {
        start()
        recovery.powerChanged(false, true, currentTime)
        runCurrent()
        recovery.powerChanged(false, false, currentTime)
        advanceTimeBy(4_000)
        assertEquals(Contact.OFFLINE, contact)
        assertEquals(0, restarts)
        recovery.powerChanged(true, false, currentTime)
        advanceTimeBy(2_000)
        assertEquals(1, restarts)
    }

    @Test fun incomingPacketsKeepAnExistingSessionAlive() = runTest {
        start()
        recovery.networkChanged(1, false)
        runCurrent()
        recovery.networkChanged(1, true)
        advanceTimeBy(900)
        stats = stats.copy(received = 80)
        advanceTimeBy(2_000)
        assertEquals(Contact.RECENT, contact)
        assertEquals(0, restarts)
    }

    @Test fun networkLossDuringCheckDefersRestartUntilRestored() = runTest {
        start()
        recovery.networkLost(1)
        recovery.networkChanged(1, true)
        advanceTimeBy(500)
        recovery.networkLost(1)
        advanceTimeBy(8_000)
        assertEquals(0, restarts)
        recovery.networkChanged(1, true)
        advanceTimeBy(2_000)
        assertEquals(1, restarts)
    }

    @Test fun oldNetworkLossDoesNotHideTheNewNetwork() = runTest {
        start()
        recovery.networkChanged(2, false)
        advanceTimeBy(4_000)
        assertEquals(0, restarts)
        recovery.networkChanged(2, true)
        recovery.networkLost(1)
        advanceTimeBy(2_000)
        assertEquals(1, restarts)
    }

    @Test fun stopCancelsPendingRecovery() = runTest {
        val job = start()
        recovery.networkChanged(2, true)
        advanceTimeBy(600)
        job.cancel()
        advanceTimeBy(5_000)
        assertEquals(0, restarts)
    }

    @Test fun shortLockAndInactivityAloneDoNotCauseReconnects() = runTest {
        start()
        assertEquals(Contact.RECENT, contact)
        recovery.powerChanged(false, false, currentTime)
        advanceTimeBy(10_000)
        recovery.powerChanged(true, false, currentTime)
        advanceTimeBy(200_000)
        assertEquals(Contact.QUIET, contact)
        assertFalse(Tunnel.Active(0, contact).confirmed)
        assertEquals(0, restarts)
        stats = stats.copy(handshake = 111)
        advanceTimeBy(31_000)
        assertEquals(Contact.RECENT, contact)
    }

    @Test fun offlineStartWaitsForConnectivity() = runTest {
        stats = PeerStats(0, 0)
        start(online = false)
        advanceTimeBy(5_000)
        assertEquals(Contact.OFFLINE, contact)
        recovery.networkChanged(3, true)
        advanceTimeBy(2_000)
        assertEquals(0, restarts)
        assertEquals(Contact.WAITING, contact)
    }

    @Test fun rapidHandoverDebouncesFromMostRecentNetwork() = runTest {
        start()
        recovery.networkChanged(2, true)
        advanceTimeBy(1400)
        recovery.networkChanged(3, true)
        advanceTimeBy(1499)
        assertEquals(0, restarts)
        advanceTimeBy(2)
        assertEquals(1, restarts)
    }

    @Test fun silentWakeIsProbedBeforeReplacingTransport() = runTest {
        val calls = mutableListOf<Boolean>()
        recovery.networkChanged(1, true)
        backgroundScope.launch {
            recovery.awaitRestart({ currentTime }, { listOf(stats) }, { rebind, mask ->
                assertEquals(1L, mask)
                calls += rebind
                if (rebind) stats = stats.copy(received = 80)
                true
            }) { contact = it }
            restarts++
        }
        runCurrent()
        recovery.powerChanged(false, true, currentTime)
        runCurrent()
        recovery.powerChanged(true, false, currentTime)
        advanceTimeBy(16_000)
        assertEquals(listOf(false, true), calls)
        assertEquals(0, restarts)
        assertEquals(Contact.RECENT, contact)
    }

    @Test fun initiallyIdlePeerDoesNotTriggerRestartsOrFrequentPolling() = runTest {
        var samples = 0
        recovery.networkChanged(1, true)
        backgroundScope.launch {
            recovery.awaitRestart({ currentTime }, { samples++; listOf(PeerStats(0, 0)) }) { contact = it }
            restarts++
        }
        advanceTimeBy(600_000)
        assertTrue(samples in 20..26)
        assertEquals(Contact.WAITING, contact)
        assertEquals(0, restarts)
    }

    @Test fun trafficFromOnePeerCannotConfirmAnother() {
        val health = TunnelHealthMonitor()
        repeat(5) { tick ->
            contact = health.observe(listOf(PeerStats(10, tick+1L), PeerStats(0, 0, tick+1L)), tick * 30_000L)
        }
        assertEquals(Contact.PARTIAL, contact)
        assertFalse(Tunnel.Active(0, contact).confirmed)
        assertFalse(health.unanswered)
    }
}
