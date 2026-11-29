package com.sympauthy.config

import io.micronaut.context.env.Environment
import io.micronaut.context.env.EnvironmentPropertySource
import io.micronaut.context.env.PropertySource
import io.micronaut.context.env.SystemPropertiesPropertySource
import jakarta.inject.Inject
import jakarta.inject.Singleton

/**
 * The keys a deployment wrote, as its files spell them.
 *
 * A rule about a key rather than about a value reads them from here
 * (`docs/standards/config-layer-code-standard.md`), since a properties class binds a key written
 * with no value under it to null, and a key the operator hyphenated to the same field as the one
 * they spelt with an underscore.
 *
 * The environment's own two sources, `System.env` and `System.properties`, are left out, as that
 * standard leaves a key set outside the file uncovered.
 */
@Singleton
class WrittenConfigurationKeys(
    @Inject private val environment: Environment
) {
    val sources: List<PropertySource>
        get() = environment.propertySources
            .filterNot { it is SystemPropertiesPropertySource || it is EnvironmentPropertySource }

    /**
     * Every key written under [prefix], which includes its trailing separator, so that `claims.` does
     * not answer for a domain merely beginning with the same letters.
     *
     * The index an entry of a list was addressed by is dropped, so that one list a deployment wrote is
     * one key however their file spells it: a YAML file holds the entries in the value of one key, and
     * a properties file writes a key per entry.
     */
    fun under(prefix: String): Set<String> = keysUnder(sources, prefix)

    /**
     * Every key written under [prefix] in a file the deployment wrote itself, leaving out the files the server
     * ships.
     *
     * A line the server ships is accepted while the feature it configures is off, since a deployment cannot
     * remove it, so a rule refusing a key written beside a feature that is off reads this rather than [under]
     * (`docs/standards/config-layer-code-standard.md`). Micronaut names a file it reads off the classpath for an
     * environment `application` or `application-<environment>`, and a file a deployment names by its path.
     */
    fun underDeploymentFiles(prefix: String): Set<String> = keysUnder(
        sources.filterNot { it.name == SHIPPED_NAME || it.name.startsWith("$SHIPPED_NAME-") },
        prefix
    )

    private fun keysUnder(sources: List<PropertySource>, prefix: String): Set<String> = sources
        .flatten()
        .filter { it.startsWith(prefix) }
        .mapTo(mutableSetOf()) { INDEX.replace(it, "") }

    private companion object {

        val INDEX = Regex("""\[\d+]$""")

        const val SHIPPED_NAME = "application"
    }
}
