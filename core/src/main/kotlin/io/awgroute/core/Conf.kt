package io.awgroute.core

import io.awgroute.domain.isAddress
import io.awgroute.domain.isDomain
import io.awgroute.domain.isNetwork
import io.awgroute.domain.isLocalHost
import io.awgroute.domain.Profile
import java.util.Base64
import kotlinx.serialization.json.*

class InvalidConfig(val field: String) : IllegalArgumentException(field)

// Never expose source text or keys in toString(), exceptions or UI state.
internal class ParsedProfile(
    val endpoint: String,
    val mtu: Int,
    val dns: String,
    val awg: JsonObject,
    val ignoredFields: Int,
) {
    fun metadata(id: String, name: String): Profile {
        val local = awg.getValue("peers").jsonArray.any {
            isLocalHost(it.jsonObject.getValue("address").jsonPrimitive.content)
        }
        return Profile(id, name, endpoint, local)
    }
}

internal object Conf {
    private val scalars = setOf("jc", "jmin", "jmax", "s1", "s2", "s3", "s4")
    private val timings = listOf("content_padding_addition", "rekey_after_time", "rekey_timeout",
        "reject_after_time", "keepalive_timeout", "max_handshake_attempts")

    private class Section {
        val fields = mutableMapOf<String, String>()
        fun take(key: String) = fields.remove(key.lowercase())?.takeIf { it.isNotBlank() }
        fun required(key: String) = take(key) ?: throw InvalidConfig(key)
        fun networks(key: String) = required(key).split(',').map {
            it.trim().also { value -> if (!isNetwork(value, true)) throw InvalidConfig(key) }
        }
        fun key(name: String, optional: Boolean = false): String? {
            val value = take(name) ?: if (optional) return null else throw InvalidConfig(name)
            val bytes = runCatching { Base64.getDecoder().decode(value) }.getOrNull()
            if (bytes?.size != 32 || value.length != 44) throw InvalidConfig(name)
            return value
        }
    }

    private fun bounds(value: String, key: String, max: Int = 65535): IntRange {
        val parts = value.split('-').map { it.trim().toIntOrNull() ?: throw InvalidConfig(key) }
        if (parts.size > 2 || parts.first() !in 0..parts.last() || parts.last() > max) throw InvalidConfig(key)
        return parts.first()..parts.last()
    }

    private fun Section.scalar(key: String) = take(key)?.let {
        val range = bounds(it, key)
        range.first + (range.last - range.first) / 2
    }

    private fun Section.timing(key: String) = take(key)?.let {
        val range = bounds(it, key)
        if (range.first == range.last) range.first.toString() else "${range.first}-${range.last}"
    }

    fun parse(text: String): ParsedProfile {
        val iface = Section()
        val peers = mutableListOf<Section>()
        var current: Section? = null
        for (raw in text.removePrefix("\uFEFF").lineSequence()) {
            val line = raw.substringBefore('#').substringBefore(';').trim()
            if (line.isEmpty()) continue
            when (line.lowercase()) {
                "[interface]" -> {
                    if (current != null) throw InvalidConfig("Interface")
                    current = iface
                }
                "[peer]" -> {
                    if (current == null || peers.size >= 64) throw InvalidConfig("Interface / Peer")
                    current = Section().also { peers.add(it) }
                }
                else -> {
                    if (current == null || '=' !in line || line.any { it.isISOControl() && it != '\t' }) {
                        throw InvalidConfig("INI")
                    }
                    val name = line.substringBefore('=').trim().lowercase()
                    val value = line.substringAfter('=').trim()
                    val previous = current.fields[name]
                    if (previous != null && name !in listOf("address", "allowedips", "dns")) {
                        throw InvalidConfig("INI")
                    }
                    current.fields[name] = if (previous == null) value else "$previous,$value"
                }
            }
        }
        if (peers.isEmpty()) throw InvalidConfig("Peer")
        val mtu = iface.scalar("MTU") ?: 1376
        if (mtu !in 1280..9000) throw InvalidConfig("MTU")
        val dns = iface.take("DNS")?.split(',')?.map(String::trim)?.firstOrNull(::isAddress) ?: "1.1.1.1"
        val endpoint = peers.first().fields["endpoint"] ?: throw InvalidConfig("Endpoint")
        val awg = buildJsonObject {
            put("type", "awg")
            put("tag", "vpn")
            put("address", JsonArray(iface.networks("Address").map(::JsonPrimitive)))
            put("private_key", iface.key("PrivateKey"))
            put("mtu", mtu)
            iface.scalar("ListenPort")?.let { put("listen_port", it) }
            val header = iface.key("HeaderProtectionKey", optional = true)
            header?.let { put("header_protection_key", it) }
            for (key in scalars) {
                val n = iface.scalar(key)
                if (header != null && key.startsWith('s') && (n ?: 0) < 12) throw InvalidConfig("S1–S4 ≥ 12")
                n?.let { put(key, it) }
            }
            for (i in 1..5) {
                if (i <= 4) iface.take("h$i")?.let { value ->
                    val limits = value.split('-').map { it.trim().toUIntOrNull() ?: throw InvalidConfig("H$i") }
                    if (limits.size > 2 || limits.first() > limits.last()) throw InvalidConfig("H$i")
                    put("h$i", limits.joinToString("-"))
                }
                iface.take("i$i")?.let { put("i$i", it) }
            }
            timings.forEach { name -> iface.timing(name.replace("_", ""))?.let { put(name, it) } }
            put("peers", JsonArray(peers.map(::peer)))
        }
        return ParsedProfile(endpoint, mtu, dns, awg, iface.fields.size + peers.sumOf { it.fields.size })
    }

    private fun peer(section: Section) = buildJsonObject {
        val raw = section.required("Endpoint")
        val hostPart = raw.substringBeforeLast(':', "")
        val host = hostPart.removeSurrounding("[", "]")
        val port = raw.substringAfterLast(':').toIntOrNull()
        if (port == null || port !in 1..65535 ||
            (':' in host) != (host != hostPart) ||
            (!isAddress(host) && (!isDomain(host) || host.all { it.isDigit() || it == '.' }))
        ) throw InvalidConfig("Endpoint")
        put("address", host)
        put("port", port)
        put("public_key", section.key("PublicKey"))
        section.key("PresharedKey", optional = true)?.let { put("preshared_key", it) }
        put("allowed_ips", JsonArray(section.networks("AllowedIPs").map(::JsonPrimitive)))
        section.timing("PersistentKeepalive")?.let { put("persistent_keepalive_interval", it) }
    }
}
