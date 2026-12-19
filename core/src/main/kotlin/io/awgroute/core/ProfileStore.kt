package io.awgroute.core

import io.awgroute.domain.*
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

interface Vault {
    fun read(): ByteArray?
    fun write(data: ByteArray)
}

/** The caller uses an IO dispatcher. Only immutable metadata reaches observers. */
class ProfileStore(private val vault: Vault) {
    @Serializable
    private class Saved(val id: String, val name: String, val source: String)
    @Serializable
    private class Archive(val profiles: List<Saved>, val selected: String?, val routing: String)

    private val lock = Mutex()
    private val state = MutableStateFlow<Settings?>(null)
    val settings = state.asStateFlow()
    private var sources: Map<String, String> = emptyMap()

    suspend fun load(): Settings = lock.withLock {
        state.value?.let { return it }
        val bytes = vault.read() ?: return Settings().also { state.value = it }
        val archive = try {
            Json.decodeFromString<Archive>(bytes.decodeToString())
        } finally {
            bytes.fill(0)
        }
        val profiles = archive.profiles.map { Conf.parse(it.source).metadata(it.id, it.name) }
        val restored = Settings(profiles, archive.selected, RulesJson.decode(archive.routing))
        sources = archive.profiles.associate { it.id to it.source }
        state.value = restored
        restored
    }

    suspend fun add(name: String, source: String): Int = lock.withLock {
        val current = checkNotNull(state.value)
        val parsed = Conf.parse(source)
        val id = UUID.randomUUID().toString()
        val profile = parsed.metadata(id, name)
        val next = current.copy(profiles = current.profiles + profile, selectedId = id)
        persist(next, sources + (id to source))
        parsed.ignoredFields
    }

    suspend fun select(id: String) = lock.withLock {
        persist(checkNotNull(state.value).copy(selectedId = id), sources)
    }

    suspend fun remove(id: String) = lock.withLock {
        persist(checkNotNull(state.value).without(id), sources - id)
    }

    suspend fun apply(routing: Routing) = lock.withLock {
        persist(checkNotNull(state.value).copy(routing = routing), sources)
    }

    suspend fun config(cache: String): BoxConfig? = lock.withLock {
        val current = checkNotNull(state.value)
        val id = current.selectedId ?: return null
        BoxRenderer.render(Conf.parse(sources.getValue(id)), current.routing, cache)
    }

    private fun persist(next: Settings, configs: Map<String, String>) {
        val saved = next.profiles.map { Saved(it.id, it.name, configs.getValue(it.id)) }
        val archive = Archive(saved, next.selectedId, RulesJson.encode(next.routing))
        val data = Json.encodeToString(archive).encodeToByteArray()
        try {
            require(data.size <= 4 * 1024 * 1024)
            vault.write(data)
        } finally {
            data.fill(0)
        }
        sources = configs
        state.value = next
    }
}
