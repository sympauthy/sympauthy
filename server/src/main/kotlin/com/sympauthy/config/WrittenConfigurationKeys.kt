package com.sympauthy.config

import io.micronaut.context.env.Environment
import io.micronaut.context.env.EnvironmentPropertySource
import io.micronaut.context.env.KubernetesEnvironmentPropertySource
import io.micronaut.context.env.PropertySource
import io.micronaut.context.env.SystemPropertiesPropertySource
import jakarta.inject.Inject
import jakarta.inject.Singleton

/**
 * The keys written in the files the environment read, as those files spell them: the ones the server
 * ships, and the ones a deployment wrote itself.
 *
 * A rule about a key rather than about a value reads them from here
 * (`docs/standards/config-layer-code-standard.md`), since a properties class binds a key written
 * with no value under it to null, and a key the operator hyphenated to the same field as the one
 * they spelt with an underscore. [under] reads every file, and [underDeploymentFiles] only the
 * deployment's.
 *
 * The environment's own two sources, `System.env` and `System.properties`, are left out, as that
 * standard leaves a key set outside the file uncovered. Micronaut reads `System.env` through a
 * source of another type once it deduces the `k8s` environment, which is left out as well.
 */
@Singleton
class WrittenConfigurationKeys(
    @Inject private val environment: Environment
) {
    val sources: List<PropertySource>
        get() = environment.propertySources
            .filterNot {
                it is SystemPropertiesPropertySource ||
                    it is EnvironmentPropertySource ||
                    it is KubernetesEnvironmentPropertySource
            }

    /**
     * Every key written under [prefix], which includes its trailing separator, so that `claims.` does
     * not answer for a domain merely beginning with the same letters.
     *
     * The index an entry of a list was addressed by is dropped, so that one list a deployment wrote is
     * one key however their file spells it: a YAML file holds the entries in the value of one key, and
     * a properties file writes a key per entry.
     *
     * The files the server ships are read too, so a rule that would refuse a line one of them writes
     * reads [underDeploymentFiles] instead.
     */
    fun under(prefix: String): Set<String> = keysUnder(sources, prefix)

    /**
     * Every key written under [prefix] in a file the deployment wrote itself, leaving out the files the server
     * ships, since a line the server ships is accepted while the feature it configures is off
     * (`docs/standards/config-layer-code-standard.md`).
     *
     * A file the server ships is one whose origin is a bare file name its own classpath holds. Micronaut gives a
     * file it finds in one of its config locations only its name for an origin, whether it found it on the
     * classpath or in a `config` directory beside the server, and a file a deployment names through
     * `micronaut.config.files` a `file:` origin, however the deployment spelt the path.
     */
    fun underDeploymentFiles(prefix: String): Set<String> = keysUnder(sources.filterNot(::isShipped), prefix)

    private fun isShipped(source: PropertySource): Boolean {
        val location = source.origin.location()
        return ':' !in location && WrittenConfigurationKeys::class.java.classLoader.getResource(location) != null
    }

    private fun keysUnder(sources: List<PropertySource>, prefix: String): Set<String> = sources
        .flatten()
        .filter { it.startsWith(prefix) }
        .mapTo(mutableSetOf()) { INDEX.replace(it, "") }

    private companion object {

        val INDEX = Regex("""\[\d+]$""")
    }
}
