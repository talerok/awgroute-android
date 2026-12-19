package io.awgroute.core

import io.awgroute.domain.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

/** Wire format shared with AwgRoute for macOS. No backend JSON is accepted. */
object RulesJson {
    @Serializable
    private data class Document(val rules: List<Entry>, val ruleSets: List<Remote> = emptyList(), val fallback: String)
    @Serializable
    private data class Entry(val decision: String, val matchers: List<Condition>)
    @Serializable
    private data class Condition(val kind: String, val values: List<JsonPrimitive> = emptyList())
    @Serializable
    private data class Remote(val tag: String, val url: String, val updateIntervalDays: Int = 7)

    private val names = mapOf(
        Kind.PRIVATE_ADDRESS to "privateAddress", Kind.IP_CIDR to "ipCIDR",
        Kind.DOMAIN_EXACT to "domainExact", Kind.DOMAIN_SUFFIX to "domainSuffix",
        Kind.DOMAIN_KEYWORD to "domainKeyword", Kind.PORT to "port", Kind.RULE_SET to "ruleSet",
    )
    private val format = Json { prettyPrint = true }

    fun decode(text: String): Routing {
        val dto = format.decodeFromString<Document>(text)
        val rules = dto.rules.map { rule ->
            val conditions = rule.matchers.map { condition ->
                val kind = names.entries.single { it.value == condition.kind }.key
                Matcher(kind, condition.values.map {
                    require(it != JsonNull && it.isString == (kind != Kind.PORT))
                    it.content
                })
            }
            Rule(conditions, Decision.valueOf(rule.decision.uppercase()))
        }
        val sets = dto.ruleSets.map { RuleSet(it.tag, it.url, it.updateIntervalDays) }
        return Routing(rules, sets, Decision.valueOf(dto.fallback.uppercase()))
    }

    fun encode(routing: Routing): String {
        val rules = routing.rules.map { rule ->
            Entry(rule.decision.name.lowercase(), rule.matchers.map { m ->
                Condition(names.getValue(m.kind), m.jsonValues())
            })
        }
        val sets = routing.sets.map { Remote(it.tag, it.url, it.days) }
        return format.encodeToString(Document(rules, sets, routing.fallback.name.lowercase()))
    }
}

internal fun Matcher.jsonValues() = values.map {
    if (kind == Kind.PORT) JsonPrimitive(it.toInt()) else JsonPrimitive(it)
}
