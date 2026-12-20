package io.awgroute.core

import io.awgroute.domain.*
import kotlinx.serialization.json.*

class BoxConfig internal constructor(val mtu: Int, val json: ByteArray) {
    companion object {
        const val ADDRESS = "172.19.0.1"
        const val DNS = "172.19.0.2"
        const val ADDRESS_V6 = "fdfe:dcba:9876::1"
    }
}

internal object BoxRenderer {
    private val localResolver = buildJsonObject { put("server", "local") }

    fun render(profile: ParsedProfile, routing: Routing, cache: String): BoxConfig {
        val root = buildJsonObject {
            putJsonObject("log") { put("disabled", true) }
            putJsonObject("dns") {
                putJsonArray("servers") {
                    addJsonObject {
                        put("type", "udp")
                        put("tag", "remote")
                        put("server", profile.dns)
                        put("detour", "vpn")
                    }
                    addJsonObject { put("type", "local"); put("tag", "local") }
                }
                put("final", "remote")
                put("strategy", "prefer_ipv4")
                put("reverse_mapping", true)
            }
            putJsonArray("inbounds") {
                addJsonObject {
                    put("type", "tun")
                    put("mtu", profile.mtu)
                    putJsonArray("address") {
                        add("${BoxConfig.ADDRESS}/30")
                        add("${BoxConfig.ADDRESS_V6}/126")
                    }
                    put("stack", "gvisor")
                }
            }
            putJsonArray("outbounds") { addJsonObject { put("type", "direct"); put("tag", "direct") } }
            putJsonArray("endpoints") { add(profile.awg) }
            put("route", route(routing))
            if (routing.sets.isNotEmpty()) putJsonObject("experimental") {
                putJsonObject("cache_file") { put("enabled", true); put("path", cache) }
            }
        }
        return BoxConfig(profile.mtu, root.toString().encodeToByteArray())
    }

    private fun route(routing: Routing) = buildJsonObject {
        put("auto_detect_interface", true)
        put("default_domain_resolver", localResolver)
        putJsonArray("rules") {
            addJsonObject { put("action", "sniff") }
            addJsonObject { put("protocol", "dns"); put("action", "hijack-dns") }
            for (rule in routing.rules) addJsonObject {
                for (matcher in rule.matchers) {
                    val key = when (matcher.kind) {
                        Kind.PRIVATE_ADDRESS -> "ip_is_private"
                        Kind.DOMAIN_EXACT -> "domain"
                        Kind.IP_CIDR -> "ip_cidr"
                        else -> matcher.kind.name.lowercase()
                    }
                    if (matcher.kind == Kind.PRIVATE_ADDRESS) put(key, true)
                    else put(key, JsonArray(matcher.jsonValues()))
                }
                if (rule.decision == Decision.REJECT) put("action", "reject")
                else put("outbound", rule.decision.name.lowercase())
            }
            if (routing.fallback == Decision.REJECT) addJsonObject { put("action", "reject") }
        }
        put("final", if (routing.fallback == Decision.DIRECT) "direct" else "vpn")
        putJsonArray("rule_set") {
            for (set in routing.sets) addJsonObject {
                put("type", "remote")
                put("tag", set.tag)
                put("url", set.url)
                put("format", if (set.url.substringBefore('?').endsWith(".srs")) "binary" else "source")
                putJsonObject("http_client") { put("domain_resolver", localResolver) }
                if (set.days > 0) put("update_interval", "${set.days}d")
            }
        }
    }
}
