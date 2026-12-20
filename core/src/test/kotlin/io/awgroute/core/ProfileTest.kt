package io.awgroute.core

import io.awgroute.domain.*
import java.util.Base64
import kotlin.test.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

class ProfileTest {
    private val secret = Base64.getEncoder().encodeToString(ByteArray(32) { it.toByte() })
    private val peer = Base64.getEncoder().encodeToString(ByteArray(32) { (it + 1).toByte() })
    private val conf = """
        [Interface]
        Address = 10.1.1.2/32
        Address = fd00::2/128
        PrivateKey = $secret
        DNS = 9.9.9.9, 1.1.1.1
        Jc = 4-6
        H1 = 4000000000-4000000001
        I1 = <b 0xf6><r 10>
        HeaderProtectionKey = $secret
        S1 = 12
        S2 = 15
        S3 = 16
        S4 = 13
        RekeyAfterTime = 100-120
        PostUp = ignored

        [Peer]
        PublicKey = $peer
        Endpoint = [2001:db8::1]:51820
        AllowedIPs = 0.0.0.0/0, ::/0
        PersistentKeepalive = 25-35
    """.trimIndent()

    @Test fun awg31PreservesTimingsAndIgnoresScripts() {
        val parsed = Conf.parse(conf)
        val awg = parsed.awg
        assertEquals(1, parsed.ignoredFields)
        assertFalse("ignored" in awg.toString())
        assertEquals("9.9.9.9", parsed.dns)
        assertEquals(2, awg.getValue("address").jsonArray.size)
        assertEquals(5, awg.getValue("jc").jsonPrimitive.int)
        assertEquals("100-120", awg.getValue("rekey_after_time").jsonPrimitive.content)
        assertEquals("4000000000-4000000001", awg.getValue("h1").jsonPrimitive.content)
        val first = awg.getValue("peers").jsonArray.single().jsonObject
        assertEquals("2001:db8::1", first.getValue("address").jsonPrimitive.content)
        assertEquals("25-35", first.getValue("persistent_keepalive_interval").jsonPrimitive.content)
        assertFalse(secret in parsed.toString())
    }

    @Test fun brokenProfilesFailBeforeStorageWithoutDisclosingSecrets() {
        listOf(
            conf.replace("S1 = 12", "S1 = 11"),
            conf.replace("100-120", "120-100"),
            conf.replace(":51820", ":65536"),
            conf.replace("[2001:db8::1]", "1.2.3.400"),
            conf.replace("[2001:db8::1]", "[example.org]"),
            conf.replace("10.1.1.2/32", "10.1.1.2/99"),
            conf.replace("::/0", "not-an-address"),
            conf.replace(secret, "wrong"),
            conf.substringBefore("[Peer]"),
            conf + "\nPublicKey = $peer",
        ).forEach {
            val failure = assertFailsWith<InvalidConfig> { Conf.parse(it) }
            assertFalse(secret in failure.toString())
        }
    }

    @Test fun localAccessFollowsPeersAndBypassRules() {
        val public = Conf.parse(conf).metadata("a", "Public")
        val local = Conf.parse(conf.replace("[2001:db8::1]", "10.0.2.2")).metadata("b", "Local")
        val settings = Settings(listOf(public, local), "a")
        assertFalse(settings.needsLan)
        assertTrue(settings.copy(selectedId = "b").needsLan)
        val lan = Rule(listOf(Matcher(Kind.IP_CIDR, listOf("192.168.0.0/16"))), Decision.DIRECT)
        assertTrue(settings.copy(routing = Routing(listOf(lan))).needsLan)
        assertFalse(settings.copy(routing = Routing(listOf(lan.copy(decision = Decision.VPN)))).needsLan)
    }

    @Test fun mandatoryDnsAndSniffPrecedeUserRulesAndRejectIsFailClosed() {
        val routing = Routing(listOf(Rule(listOf(
            Matcher(Kind.DOMAIN_SUFFIX, listOf(".example.org")),
            Matcher(Kind.PORT, listOf("443"))
        ), Decision.DIRECT)), fallback = Decision.REJECT)
        val json = BoxRenderer.render(Conf.parse(conf), routing, "/tmp/test").json
        val root = Json.parseToJsonElement(json.decodeToString()).jsonObject
        val rules = root.getValue("route").jsonObject.getValue("rules").jsonArray
        assertEquals("sniff", rules[0].jsonObject.getValue("action").jsonPrimitive.content)
        assertEquals("hijack-dns", rules[1].jsonObject.getValue("action").jsonPrimitive.content)
        assertEquals(JsonPrimitive(443), rules[2].jsonObject.getValue("port").jsonArray.single())
        assertTrue("domain_suffix" in rules[2].jsonObject)
        assertEquals("reject", rules.last().jsonObject.getValue("action").jsonPrimitive.content)
        assertFalse("experimental" in root)
    }

    @Test fun archiveAndMetadataStayConsistentEvenWhenWriteFails() = runBlocking {
        val vault = MemoryVault()
        val store = ProfileStore(vault)
        store.load()
        store.add("A", conf)
        val first = store.settings.value!!
        assertFalse(secret in first.toString())
        vault.failing = true
        assertFails { store.add("B", conf) }
        assertEquals(first, store.settings.value)
        assertEquals(first, ProfileStore(vault).load())
        vault.failing = false
        store.add("B", conf)
        assertNull(store.config("test", first.target!!))
        store.remove(store.settings.value!!.selectedId!!)
        assertEquals(first, store.settings.value)
        store.remove(first.selectedId!!)
        assertNull(store.config("test", first.target!!))
        assertEquals(Settings(), ProfileStore(vault).load())
    }

    @Test fun concurrentImportsAreSerialized() = runBlocking {
        val vault = MemoryVault()
        val store = ProfileStore(vault)
        store.load()
        coroutineScope {
            repeat(10) { launch(Dispatchers.Default) { store.add("profile $it", conf) } }
        }
        assertEquals(10, store.settings.value!!.profiles.size)
        assertEquals(store.settings.value, ProfileStore(vault).load())
    }

    @Test fun rollbackCannotReplaceNewerSelectionOrResurrectDeletedProfile() = runBlocking {
        val vault = MemoryVault()
        val store = ProfileStore(vault)
        store.load()
        store.add("A", conf)
        val a = store.settings.value!!.target!!
        store.add("B", conf)
        val b = store.settings.value!!.target!!
        assertTrue(store.restoreIfCurrent(b, a))
        assertEquals(a, ProfileStore(vault).load().target)
        assertFalse(store.restoreIfCurrent(b, a))
        store.remove(a.profile.id)
        assertFalse(store.restoreIfCurrent(b, a))
        assertEquals(b, store.settings.value!!.target)
    }

    private class MemoryVault : Vault {
        var failing = false
        var data: ByteArray? = null
        override fun read() = data?.copyOf()
        override fun write(data: ByteArray) {
            check(!failing)
            this.data = data.copyOf()
        }
    }
}
