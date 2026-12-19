package io.awgroute.domain

import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import kotlinx.coroutines.flow.StateFlow

data class Profile(val id: String, val name: String, val endpoint: String, val localPeer: Boolean = false)
enum class Decision { VPN, DIRECT, REJECT }
enum class Kind { PRIVATE_ADDRESS, IP_CIDR, DOMAIN_SUFFIX, DOMAIN_KEYWORD, DOMAIN_EXACT, RULE_SET, PORT }

fun isAddress(value: String): Boolean {
    if (':' in value) {
        // Only numeric literals may reach InetAddress. Never resolve a profile during import.
        return value.matches(Regex("[a-fA-F0-9:.]{2,45}")) &&
            runCatching { InetAddress.getByName(value) is Inet6Address }.getOrDefault(false)
    }
    val parts = value.split('.')
    return parts.size == 4 && parts.all {
        it.toIntOrNull()?.let { n -> n in 0..255 && n.toString() == it } == true
    }
}

fun isNetwork(value: String, requirePrefix: Boolean = false): Boolean {
    val host = value.substringBefore('/')
    if (!isAddress(host)) return false
    if ('/' !in value) return !requirePrefix
    val bits = value.substringAfter('/').toIntOrNull() ?: return false
    return bits in 0..(if (':' in host) 128 else 32)
}

fun isDomain(value: String): Boolean = value.length in 1..253 &&
    value.split('.').all { it.matches(Regex("[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?")) }

fun isLocalHost(host: String): Boolean {
    if (!isAddress(host)) return host.endsWith(".local", ignoreCase = true)
    val ip = InetAddress.getByName(host)
    return ip.isSiteLocalAddress || ip.isLinkLocalAddress ||
        (ip is Inet6Address && ip.address.first().toInt() and 0xfe == 0xfc)
}

data class Matcher(val kind: Kind, val values: List<String> = emptyList()) {
    init {
        require((kind == Kind.PRIVATE_ADDRESS) == values.isEmpty())
        require(values.all { value ->
            value.isNotBlank() && value.length <= 512 && when (kind) {
                Kind.IP_CIDR -> isNetwork(value)
                Kind.PORT -> value.toIntOrNull() in 1..65535
                Kind.DOMAIN_EXACT -> isDomain(value)
                Kind.DOMAIN_SUFFIX -> isDomain(value.removePrefix("."))
                else -> value.none { it.isISOControl() }
            }
        })
    }
}

data class Rule(val matchers: List<Matcher>, val decision: Decision) {
    init {
        require(matchers.isNotEmpty() && matchers.distinctBy { it.kind }.size == matchers.size)
    }
}

data class RuleSet(val tag: String, val url: String, val days: Int) {
    init {
        require(tag.matches(Regex("[a-zA-Z0-9._-]{1,128}")) && days in 0..3650)
        val uri = URI.create(url)
        require(uri.scheme == "https" && uri.host != null && uri.userInfo == null && uri.fragment == null)
    }
}

data class Routing(
    val rules: List<Rule> = emptyList(),
    val sets: List<RuleSet> = emptyList(),
    val fallback: Decision = Decision.VPN,
) {
    init {
        val tags = sets.map { it.tag }.toSet()
        require(tags.size == sets.size)
        rules.flatMap { it.matchers }.filter { it.kind == Kind.RULE_SET }.forEach {
            require(tags.containsAll(it.values))
        }
    }
}

enum class Preset(val file: String) {
    ALL("empty"), RUSSIA("ru-routing"), ADS("ad-blocking"), COMBINED("full-clash-style")
}

data class Settings(
    val profiles: List<Profile> = emptyList(),
    val selectedId: String? = null,
    val routing: Routing = Routing(),
) {
    val selected: Profile? get() = profiles.firstOrNull { it.id == selectedId }
    val needsLan: Boolean get() = selected?.localPeer == true || routing.rules.any { rule ->
        rule.decision == Decision.DIRECT && rule.matchers.any {
            it.kind == Kind.PRIVATE_ADDRESS ||
                (it.kind == Kind.IP_CIDR && it.values.any { cidr -> isLocalHost(cidr.substringBefore('/')) })
        }
    }
    init {
        require(profiles.map { it.id }.distinct().size == profiles.size)
        require(if (profiles.isEmpty()) selectedId == null else selected != null)
    }

    fun without(id: String): Settings {
        val remaining = profiles.filterNot { it.id == id }
        return copy(profiles = remaining, selectedId = if (id == selectedId) remaining.firstOrNull()?.id else selectedId)
    }
}

enum class Phase { OFF, STARTING, ACTIVE, STOPPING, FAILED }
data class Tunnel(val phase: Phase = Phase.OFF, val startedAt: Long = 0, val failure: String? = null, val handshake: Long = 0) {
    val running get() = phase == Phase.ACTIVE || phase == Phase.STARTING
}

interface Controls {
    val settings: StateFlow<Settings?>
    val storageUnavailable: StateFlow<Boolean>
    fun retryLoad()
    val tunnel: StateFlow<Tunnel>
    val message: StateFlow<String?>
    fun dismiss()
    fun toggle()
    fun importProfile()
    fun select(id: String)
    fun remove(id: String)
    fun apply(routing: Routing)
    fun preset(preset: Preset)
    fun importRules()
    fun exportRules()
    fun pinWidget()
    fun addTile()
}
