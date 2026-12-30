package com.sympauthy.config

import io.micronaut.context.ApplicationContext
import io.micronaut.context.env.Environment
import io.micronaut.context.env.KubernetesEnvironmentPropertySource
import io.micronaut.context.env.PropertySource
import io.micronaut.context.env.yaml.YamlPropertySourceLoader
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

/**
 * No bean is instantiated for these: an environment is built and started, which is what reads a property
 * source, and nothing is asked of a database. One built for an `under` case reads only the source the case
 * names; one built for an `underDeploymentFiles` case reads the files the `default` environment ships beside
 * it, and no `config` directory but [directory], which holds only the files the case writes.
 */
class WrittenConfigurationKeysTest {

    @TempDir
    lateinit var directory: Path

    private fun keysUnder(prefix: String, source: PropertySource): Set<String> {
        val builder = ApplicationContext.builder().deduceEnvironment(false).propertySources(source)
            .overrideConfigLocations("classpath:/", "file:$directory/")
        return builder.build().use { context ->
            context.environment.start()
            WrittenConfigurationKeys(context.environment, directory).under(prefix)
        }
    }

    /**
     * Run [block] over the keys of an environment running `default` and [environments], reading [source] and the
     * files in [directory] the way Micronaut reads a `config` directory beside the server.
     */
    private fun <T> withDefaultEnvironment(
        source: PropertySource? = null,
        environments: List<String> = emptyList(),
        block: (WrittenConfigurationKeys) -> T
    ): T {
        val builder = ApplicationContext.builder().deduceEnvironment(false)
            .environments("default", *environments.toTypedArray())
            .overrideConfigLocations("classpath:/", "file:$directory/")
        source?.let { builder.propertySources(it) }
        return builder.build().use { context ->
            context.environment.start()
            block(WrittenConfigurationKeys(context.environment, directory))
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

    /**
     * Every machine running the tests sets `PATH` at least, so the source holds a variable to leave out.
     */
    @Test
    fun `under - Leave out the environment variables Micronaut reads on Kubernetes`() {
        val builder = ApplicationContext.builder().deduceEnvironment(false).environments(Environment.KUBERNETES)
        builder.build().use { context ->
            context.environment.start()
            val variables = context.environment.propertySources.single { it is KubernetesEnvironmentPropertySource }
            val keys = WrittenConfigurationKeys(context.environment).under("")

            assertTrue(variables.any())
            assertTrue(variables.none { it in keys })
        }
    }

    @Test
    fun `underDeploymentFiles - Leave out every key the default environment ships`() {
        withDefaultEnvironment { keys ->
            assertTrue(keys.under("").isNotEmpty())
            assertEquals(emptySet<String>(), keys.underDeploymentFiles(""))
        }
    }

    @Test
    fun `underDeploymentFiles - Return a key a deployment wrote in a config directory, named as a shipped file is`() {
        Files.writeString(directory.resolve("application-prod.yml"), "auth:\n  token:\n    refresh-expiration: 7d\n")

        val keys = withDefaultEnvironment(environments = listOf("prod")) {
            it.underDeploymentFiles("auth.token.")
        }

        assertEquals(setOf("auth.token.refresh-expiration"), keys)
    }

    @Test
    fun `under - Return a key a deployment wrote in a config directory, in a file named as a shipped one`() {
        Files.writeString(directory.resolve("application-default.yml"), "auth:\n  bogus-key: x\n")

        val keys = withDefaultEnvironment { it.under("auth.") }

        assertTrue("auth.bogus-key" in keys)
    }

    @Test
    fun `underDeploymentFiles - Return a key a deployment wrote in a config directory named as a shipped file`() {
        Files.writeString(directory.resolve("application.yml"), "auth:\n  token:\n    refresh-expiration: 7d\n")

        val keys = withDefaultEnvironment { it.underDeploymentFiles("auth.token.") }

        assertEquals(setOf("auth.token.refresh-expiration"), keys)
    }

    @Test
    fun `sources - Name a file of the config directory named as a shipped one by its path`() {
        Files.writeString(directory.resolve("application-default.yml"), "auth:\n  bogus-key: x\n")

        val locations = withDefaultEnvironment { keys ->
            keys.sources.filter { "auth.bogus-key" in it }.map { it.origin.location() }
        }

        assertEquals(listOf("file:${directory.resolve("application-default.yml")}"), locations)
    }

    /**
     * The source stands for the one Micronaut reads off `micronaut.config.files`, which names the file by the
     * path the deployment wrote.
     */
    @Test
    fun `sources - List once a file of the config directory the deployment also names by its path`() {
        val file = directory.resolve("application.yml")
        Files.writeString(file, "auth:\n  bogus-key: x\n")
        val source = PropertySource.of(
            "$file", mapOf<String, Any>("auth.bogus-key" to "x"), PropertySource.Origin.of("file:$file")
        )

        val locations = withDefaultEnvironment(source = source) { keys ->
            keys.sources.filter { "auth.bogus-key" in it }.map { it.origin.location() }
        }

        assertEquals(listOf("file:$file"), locations)
    }

    /**
     * Micronaut names a source it reads off `micronaut.config.files` by the path exactly as the deployment wrote
     * it, and gives it a `file:` origin.
     */
    @Test
    fun `underDeploymentFiles - Return a key a deployment wrote in a file it named by a relative path`() {
        val source = PropertySource.of(
            "application-prod.yml",
            mapOf<String, Any>("auth.token.refresh-expiration" to "7d"),
            PropertySource.Origin.of("file:application-prod.yml")
        )

        val keys = withDefaultEnvironment(source = source) { it.underDeploymentFiles("auth.token.") }

        assertEquals(setOf("auth.token.refresh-expiration"), keys)
    }
}
