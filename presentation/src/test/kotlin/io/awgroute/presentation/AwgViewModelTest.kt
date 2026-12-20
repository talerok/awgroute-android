package io.awgroute.presentation

import androidx.lifecycle.viewModelScope
import io.awgroute.domain.*
import kotlin.test.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class AwgViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val client = FakeClient()
    private lateinit var model: AwgViewModel

    @BeforeTest fun prepare() {
        Dispatchers.setMain(dispatcher)
        model = AwgViewModel(client)
    }

    @AfterTest fun finish() {
        model.viewModelScope.cancel()
        Dispatchers.resetMain()
    }

    @Test fun actionsFollowLatestConnectionAndDoNotReplay() = runTest(dispatcher) {
        model.toggle()
        assertEquals(Request.PROFILE, model.effects.first())
        client.settings.value = Settings(listOf(Profile("p", "profile", "host")), "p")
        model.toggle()
        assertEquals(Request.CONNECT, model.effects.first())
        client.tunnel.value = Tunnel.Retrying(Failure.NETWORK, 4)
        model.toggle()
        client.tunnel.value = Tunnel.Stopping
        model.toggle()
        model.exportRules()
        assertEquals(Request.WRITE_RULES, model.effects.first())
        assertEquals(1, client.stops)
        runCurrent()
        assertEquals(Tunnel.Stopping, model.state.value.tunnel)
    }

    @Test fun systemManagedVpnOpensSettingsInsteadOfStopping() = runTest(dispatcher) {
        client.tunnel.value = Tunnel.Active(0, protection = Protection.LOCKDOWN)
        model.toggle()
        assertEquals(Request.VPN_SETTINGS, model.effects.first())
        assertEquals(0, client.stops)
    }

    @Test fun failedImportDoesNotExposeContentOrException() = runTest(dispatcher) {
        model.addProfile("content://private")
        runCurrent()
        val message = assertNotNull(model.state.value.message)
        assertFalse("private" in message)
        model.dismiss()
        runCurrent()
        assertNull(model.state.value.message)
    }

    private class FakeClient : Client {
        override val settings = MutableStateFlow<Settings?>(Settings())
        override val storageUnavailable = MutableStateFlow(false)
        override val tunnel = MutableStateFlow<Tunnel>(Tunnel.Off)
        override val message = MutableStateFlow<String?>(null)
        override val diagnostics = MutableStateFlow(emptyList<Diagnostic>())
        var stops = 0
        override fun notifyUser(message: String?) { this.message.value = message }
        override fun load() = Unit
        override fun stop() { stops++ }
        override suspend fun select(id: String) = Unit
        override suspend fun remove(id: String) = Unit
        override suspend fun apply(routing: Routing) = Unit
        override suspend fun preset(preset: Preset) = Unit
        override suspend fun addProfile(uri: String?): Int = error("private: $uri")
        override suspend fun readRules(uri: String?) = Unit
        override suspend fun writeRules(uri: String?) = Unit
    }
}
