package io.awgroute.core

import io.awgroute.domain.*
import kotlin.test.*

class RulesTest {
    @Test fun allBundledMacPresetsRoundTrip() {
        for (preset in Preset.entries) {
            val text = checkNotNull(javaClass.getResource("/${preset.file}.json")).readText()
            val routing = RulesJson.decode(text)
            assertEquals(routing, RulesJson.decode(RulesJson.encode(routing)))
        }
    }

    @Test fun cannotReferenceAnUnknownSetOrInjectBackendOptions() {
        val invalid = listOf(
            """{"fallback":"vpn","rules":[{"decision":"direct","matchers":[{"kind":"ruleSet","values":["missing"]}]}]}""",
            """{"fallback":"direct","rules":[],"experimental":{"clash_api":{}}}""",
            """{"fallback":"direct","rules":[{"decision":"vpn","matchers":[]}]}""",
            """{"fallback":"direct","rules":[],"ruleSets":[{"url":"http://example.org/a","tag":"a"}]}""",
        )
        invalid.forEach { assertFails { RulesJson.decode(it) } }
    }

    @Test fun portValuesAreNumbersAsInMacOS() {
        val text = """{"fallback":"vpn","rules":[{"decision":"reject","matchers":[{"kind":"port","values":[80,443]}]}]}"""
        val rules = RulesJson.decode(text)
        assertEquals(listOf("80", "443"), rules.rules.single().matchers.single().values)
        assertEquals(rules, RulesJson.decode(RulesJson.encode(rules)))
    }

    @Test fun invalidNetworksAndDuplicateMatchersCannotSilentlyReplaceARule() {
        val matcher = Matcher(Kind.PRIVATE_ADDRESS)
        assertFails { Rule(listOf(matcher, matcher), Decision.DIRECT) }
        listOf("10.0.0.0/33", "bad/24", "2001:db8::/129", "1.1.1.256").forEach {
            assertFails { Matcher(Kind.IP_CIDR, listOf(it)) }
        }
        assertFails { Matcher(Kind.PORT, listOf("0")) }
        assertTrue(isNetwork("2001:db8::/64"))
    }
}
