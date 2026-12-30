package com.sympauthy.config

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The rule against patterns this test writes out itself, so that what it holds is the rule and not the
 * server's current configuration classes. The patterns below are shaped like the real ones — a literal,
 * an id the operator chooses, a list, a map — and are otherwise this test's own.
 */
class DeclaredConfigurationKeysTest {

    private val keys = DeclaredConfigurationKeys(
        listOf(
            "advanced.keys-generation-strategy",
            "audiences.*.token-audience",
            "clients.*.allowed-scopes",
            "clients.*.default-scopes",
            "clients.*.uris.**",
            "clients.*.webhooks.authorization.on-failure",
            "rules.user[*].name",
            "rules.user[*].scopes",
            "templates.clients.*.authorization-flow",
            "ui.display-name"
        ).map(::DeclaredConfigurationKey)
    )

    @Test
    fun `answersFor - Answer for a key under a prefix a pattern declares`() {
        assertTrue(keys.answersFor("ui.display-name"))
        assertTrue(keys.answersFor("ui.mail.background-color"))
    }

    @Test
    fun `answersFor - Answer for a key under a misspelt prefix as well`() {
        assertTrue(keys.answersFor("client.admin.allowed-scopes"))
        assertTrue(keys.answersFor("audience.default.token-audience"))
    }

    @Test
    fun `answersFor - Disown a key under a prefix resembling none of them`() {
        assertFalse(keys.answersFor("micronaut.server.port"))
        assertFalse(keys.answersFor("my-vars.root"))
    }

    @Test
    fun `findUnboundKeys - Refuse a section under a misspelt prefix key by key`() {
        assertEquals(
            listOf("client.admin.allowed-scopes"),
            keys.findUnboundKeys("client.admin.allowed-scopes", listOf("openid"))
        )
        assertEquals("clients.admin.allowed-scopes", keys.nearestKeyOrNull("client.admin.allowed-scopes"))
    }

    @Test
    fun `findUnboundKeys - Bind a key matching a pattern entire`() {
        assertEquals(emptyList<String>(), keys.findUnboundKeys("advanced.keys-generation-strategy", "auto-increment"))
    }

    @Test
    fun `findUnboundKeys - Match a key hyphenated`() {
        assertEquals(emptyList<String>(), keys.findUnboundKeys("advanced.keysGenerationStrategy", "auto-increment"))
    }

    @Test
    fun `findUnboundKeys - Match an id the operator chose to the star that stands for it`() {
        assertEquals(emptyList<String>(), keys.findUnboundKeys("clients.admin.allowed-scopes", listOf("openid")))
    }

    @Test
    fun `findUnboundKeys - Bind a key that is a prefix of a pattern`() {
        assertEquals(emptyList<String>(), keys.findUnboundKeys("audiences.default", emptyMap<String, Any>()))
        assertEquals(emptyList<String>(), keys.findUnboundKeys("templates.clients", emptyMap<String, Any>()))
    }

    @Test
    fun `findUnboundKeys - Bind a key under a map whatever it names`() {
        assertEquals(emptyList<String>(), keys.findUnboundKeys("clients.admin.uris.sign-in", "/sign-in"))
        assertEquals(emptyList<String>(), keys.findUnboundKeys("clients.admin.uris.sign-in.fragment", "#top"))
    }

    @Test
    fun `findUnboundKeys - Report a key no pattern declares as unbound`() {
        assertEquals(
            listOf("ui.mail.background-color"),
            keys.findUnboundKeys("ui.mail.background-color", "#ffffff")
        )
    }

    @Test
    fun `findUnboundKeys - Read a key the operator indexed as the entry it names`() {
        assertEquals(emptyList<String>(), keys.findUnboundKeys("rules.user[0].name", "admins"))
        assertEquals(emptyList<String>(), keys.findUnboundKeys("clients.admin.allowed-scopes[0]", "openid"))
    }

    @Test
    fun `findUnboundKeys - Read the entries of a list from the value the key holds`() {
        val rules = listOf(
            mapOf("name" to "admins", "scopes" to listOf("admin:users:read")),
            mapOf("nmae" to "readers", "scopes" to listOf("openid"))
        )

        assertEquals(listOf("rules.user[1].nmae"), keys.findUnboundKeys("rules.user", rules))
    }

    @Test
    fun `findUnboundKeys - Bind a list of entries written as a map to nothing`() {
        assertEquals(listOf("rules.user.name"), keys.findUnboundKeys("rules.user.name", "admins"))
    }

    @Test
    fun `findUnboundKeys - Bind an index written where no list is to nothing`() {
        assertEquals(
            listOf("clients.admin[0].allowed-scopes"),
            keys.findUnboundKeys("clients.admin[0].allowed-scopes", listOf("openid"))
        )
        assertEquals(
            listOf("audiences.default[0].token-audience"),
            keys.findUnboundKeys("audiences.default[0].token-audience", "default")
        )
    }

    @Test
    fun `findUnboundKeys - Read an index too long to be a number as an index all the same`() {
        assertEquals(emptyList<String>(), keys.findUnboundKeys("rules.user[99999999999].name", "admins"))
    }

    @Test
    fun `findUnboundKeys - Read an entry naming nothing under it as a key of its own`() {
        val rules = listOf(mapOf("nmae" to emptyMap<String, Any>()))

        assertEquals(listOf("rules.user[0].nmae"), keys.findUnboundKeys("rules.user", rules))
    }

    @Test
    fun `findUnboundKeys - Read no key of its own in a list of values`() {
        assertEquals(
            emptyList<String>(),
            keys.findUnboundKeys("clients.admin.allowed-scopes", listOf("openid", "profile"))
        )
    }

    @Test
    fun `nearestKeyOrNull - Answer a key sharing a word with a declared one by that one`() {
        assertEquals(
            "templates.clients.default.authorization-flow",
            keys.nearestKeyOrNull("templates.clients.default.flow")
        )
    }

    @Test
    fun `nearestKeyOrNull - Correct a misspelt segment where it was written`() {
        assertEquals("audiences.default.token-audience", keys.nearestKeyOrNull("audiences.default.token-audence"))
        assertEquals("clients.admin.allowed-scopes", keys.nearestKeyOrNull("clients.admin.allowd-scopes"))
        assertEquals("rules.user[1].name", keys.nearestKeyOrNull("rules.user[1].nmae"))
    }

    @Test
    fun `nearestKeyOrNull - Keep the index a corrected entry was written with`() {
        assertEquals("rules.user[0].name", keys.nearestKeyOrNull("rules.usr[0].name"))
    }

    @Test
    fun `nearestKeyOrNull - Answer the same one of two keys equally near every time`() {
        assertEquals("clients.admin.allowed-scopes", keys.nearestKeyOrNull("clients.admin.scopes"))
    }

    @Test
    fun `nearestKeyOrNull - Answer a segment the server split into several by all of them`() {
        assertEquals(
            "clients.admin.webhooks.authorization.on-failure",
            keys.nearestKeyOrNull("clients.admin.authorization-webhook.on-failure")
        )
    }

    @Test
    fun `nearestKeyOrNull - Answer nothing for a key resembling none of the segments that replaced it`() {
        assertNull(keys.nearestKeyOrNull("clients.admin.callback.url"))
    }

    @Test
    fun `nearestKeyOrNull - Answer nothing for a key nothing resembles`() {
        assertNull(keys.nearestKeyOrNull("ui.mail.background-color"))
    }

    @Test
    fun `nearestKeyOrNull - Answer nothing for a key needing a second correction to bind`() {
        assertNull(keys.nearestKeyOrNull("templates.clints.default.flow"))
    }
}
