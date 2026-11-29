package com.sympauthy.config

import io.micronaut.context.ApplicationContext
import io.micronaut.context.env.PropertySource
import io.micronaut.context.env.yaml.YamlPropertySourceLoader
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * No bean is instantiated for these: the environment is built with the one source the case names and
 * started, which is what reads a property source, and nothing is asked of a database.
 */
class WrittenConfigurationKeysTest {

    private fun keysUnder(prefix: String, source: PropertySource): Set<String> {
        val builder = ApplicationContext.builder().deduceEnvironment(false).propertySources(source)
        return builder.build().use { context ->
            context.environment.start()
            WrittenConfigurationKeys(context.environment).under(prefix)
        }
    }

    /**
     * The keys under [prefix] the deployment's own files wrote, with [source] read as one of them beside the
     * `default` environment the server ships.
     */
    private fun deploymentKeysUnder(prefix: String, source: PropertySource? = null): Set<String> =
        withDefaultEnvironment(source) { it.underDeploymentFiles(prefix) }

    private fun <T> withDefaultEnvironment(source: PropertySource?, block: (WrittenConfigurationKeys) -> T): T {
        val builder = ApplicationContext.builder().deduceEnvironment(false).environments("default")
        source?.let { builder.propertySources(it) }
        return builder.build().use { context ->
            context.environment.start()
            block(WrittenConfigurationKeys(context.environment))
        }
    }

    private fun yaml(contents: String) = PropertySource.of(
        "test", YamlPropertySourceLoader().read("test", contents.trimIndent().byteInputStream())
    )

    @Test
    fun `under - Return a key written with nothing under it`() {
        val source = yaml(
            """
            claims:
              sub:
                enabled:
            """
        )

        assertEquals(setOf("claims.sub.enabled"), keysUnder("claims.", source))
    }

    @Test
    fun `under - Return a key as the file spells it`() {
        val source = yaml(
            """
            claims:
              updated-at:
                type: string
            """
        )

        assertEquals(setOf("claims.updated-at.type"), keysUnder("claims.", source))
    }

    @Test
    fun `under - Return one key for a list a file wrote entry by entry`() {
        val source = PropertySource.of(
            "test",
            mapOf(
                "claims.sub.published-in[0]" to "id-token",
                "claims.sub.published-in[1]" to "userinfo"
            )
        )

        assertEquals(
            setOf("claims.sub.published-in"),
            keysUnder("claims.", source)
        )
    }

    @Test
    fun `under - Return one key for a list a file wrote whole`() {
        val source = yaml(
            """
            claims:
              sub:
                published-in:
                  - id-token
            """
        )

        assertEquals(
            setOf("claims.sub.published-in"),
            keysUnder("claims.", source)
        )
    }

    @Test
    fun `under - Leave out a key written under a prefix merely beginning with the same letters`() {
        val source = yaml(
            """
            claims:
              email:
                type: email
            templates:
              claims:
                default:
                  enabled: "true"
            """
        )

        assertEquals(setOf("claims.email.type"), keysUnder("claims.", source))
    }

    @Test
    fun `underDeploymentFiles - Leave out a key the default environment ships`() {
        val shipped = withDefaultEnvironment(null) { it.under("auth.token.") }

        assertTrue("auth.token.refresh-expiration" in shipped)
        assertEquals(emptySet<String>(), deploymentKeysUnder("auth.token."))
    }

    @Test
    fun `underDeploymentFiles - Return a key a deployment wrote beside one the default environment ships`() {
        val source = yaml(
            """
            auth:
              token:
                refresh-expiration: 7d
            """
        )

        assertEquals(setOf("auth.token.refresh-expiration"), deploymentKeysUnder("auth.token.", source))
    }
}
