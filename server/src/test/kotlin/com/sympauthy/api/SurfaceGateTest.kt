package com.sympauthy.api

import com.sympauthy.business.scope.AdminScope
import com.sympauthy.business.scope.BuiltInClientScope
import com.sympauthy.compiledClassesOf
import com.sympauthy.security.SecurityRule.CLIENT_SSF_STREAM_READ
import com.sympauthy.security.SecurityRule.HAS_STATE
import com.sympauthy.security.SecurityRule.IS_CLIENT
import com.sympauthy.security.SecurityRule.IS_USER
import io.micronaut.http.annotation.Controller
import io.micronaut.http.annotation.HttpMethodMapping
import io.micronaut.security.annotation.Secured
import io.micronaut.security.rules.SecurityRule.IS_ANONYMOUS
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.lang.reflect.Method

/**
 * Holds the gate of every route a controller declares to the surface its prefix names, and every route
 * gated otherwise, or on no surface, to the gate listed here for it.
 *
 * It also holds every route on a surface to the package of that surface, so that the package a reader opens
 * is the surface the route answers on.
 */
class SurfaceGateTest {

    private val surfaces = mapOf(
        "$ADMIN_SURFACE" to AdminScope.entries.map { "SCOPE_${it.scope}" }.toSet(),
        "$CLIENT_SURFACE" to BuiltInClientScope.entries.map { "SCOPE_${it.scope}" }.toSet(),
        "$FLOW_SURFACE" to setOf(HAS_STATE),
        "$USER_SURFACE" to setOf(IS_USER),
        "$OAUTH2_SURFACE" to setOf(IS_ANONYMOUS),
        "$OPENID_SURFACE" to setOf(IS_ANONYMOUS),
        "$SSF_SURFACE" to setOf(CLIENT_SSF_STREAM_READ),
    )

    /**
     * The routes on a surface gated otherwise than it admits, each with its gate. Why is the documentation of
     * the controller declaring it.
     */
    private val departures = mapOf(
        "$CLIENT_SURFACE/users/{userId}/claims" to setOf(IS_CLIENT),
        "$FLOW_SURFACE/providers/{providerId}/callback" to setOf(IS_ANONYMOUS),
        "$OPENID_SURFACE/userinfo" to setOf(IS_USER),
    )

    private val outsideSurfaces = mapOf(
        "/.well-known/openid-configuration" to setOf(IS_ANONYMOUS),
        "/.well-known/public.jwk" to setOf(IS_ANONYMOUS),
        "/.well-known/ssf-configuration" to setOf(IS_ANONYMOUS),
        "/openapi.yml" to setOf(IS_ANONYMOUS),
        "/version" to setOf(IS_ANONYMOUS),
        "/flow/{path:[^\\.]*}" to emptySet(),
        "/admin" to setOf(IS_ANONYMOUS),
        "/admin/{path:[^\\.]*}" to setOf(IS_ANONYMOUS),
        "/swagger-ui" to setOf(IS_ANONYMOUS),
        "/branding/tokens.css" to setOf(IS_ANONYMOUS),
        "/branding/icon" to setOf(IS_ANONYMOUS),
        "/branding/logo" to setOf(IS_ANONYMOUS),
        "/branding/logo-dark" to setOf(IS_ANONYMOUS),
        "/branding/logo.png" to setOf(IS_ANONYMOUS),
        "/branding/logo-dark.png" to setOf(IS_ANONYMOUS),
        "/branding/brand.json" to setOf(IS_ANONYMOUS),
    )

    /**
     * The package each surface's controllers are declared in, the packages under it included.
     */
    private val surfacePackages = mapOf(
        "com.sympauthy.api.admin" to ADMIN_SURFACE,
        "com.sympauthy.api.client" to CLIENT_SURFACE,
        "com.sympauthy.api.flow" to FLOW_SURFACE,
        "com.sympauthy.api.user" to USER_SURFACE,
        "com.sympauthy.api.oauth2" to OAUTH2_SURFACE,
        "com.sympauthy.api.openid" to OPENID_SURFACE,
        "com.sympauthy.api.ssf" to SSF_SURFACE,
    )

    private val routes: List<Route> by lazy {
        compiledClassesOf("com.sympauthy")
            .filter { it.isAnnotationPresent(Controller::class.java) }
            .flatMap(::routesOf)
    }

    @Test
    fun `Every route is gated as its surface admits, or as the list naming it says`() {
        assertTrue(routes.isNotEmpty(), "no controller declares a route, so this test reads nothing")

        val misgated = routes.mapNotNull { route ->
            val departure = departures[route.path]
            val outside = outsideSurfaces[route.path]
            val admitted = surfaces.entries.firstOrNull { route.path.isUnder(it.key) }?.value
            when {
                departure != null -> if (route.gate == departure) null else
                    "$route is listed as a departure gated on $departure"
                admitted == null -> when (outside) {
                    null -> "$route is on no surface, and is not listed outside one"
                    route.gate -> null
                    else -> "$route is listed outside the surfaces gated on $outside"
                }
                route.gate.isNotEmpty() && admitted.containsAll(route.gate) -> null
                else -> "$route is not gated on one of its surface's $admitted"
            }
        }
        assertEquals(emptyList<String>(), misgated)
    }

    @Test
    fun `Every route is declared in the package of its surface, unless it is listed outside the surfaces`() {
        val misplaced = routes.filter { it.path !in outsideSurfaces }.mapNotNull { route ->
            val surface = surfaces.keys.firstOrNull { route.path.isUnder(it) }
            val packageSurface = surfacePackages.entries
                .firstOrNull { route.packageName.isInPackage(it.key) }
                ?.value
            if (surface == packageSurface) null else
                "$route is declared in ${route.packageName}, the package of ${packageSurface ?: "no surface"}"
        }
        assertEquals(emptyList<String>(), misplaced)
    }

    @Test
    fun `Every listed route is declared by a controller`() {
        val unused = (departures.keys + outsideSurfaces.keys).filter { path -> routes.none { it.path == path } }
        assertEquals(emptyList<String>(), unused)
    }

    private fun routesOf(controller: Class<*>): List<Route> {
        val prefix = controller.getAnnotation(Controller::class.java).value.removeSuffix("/")
        val classGate = controller.getAnnotation(Secured::class.java)
        return controller.declaredMethods.flatMap { method ->
            val gate = (method.getAnnotation(Secured::class.java) ?: classGate)?.value?.toSet().orEmpty()
            mappingsOf(method).map { (httpMethod, path) ->
                Route(httpMethod, "$prefix${path.removeSuffix("/")}".ifEmpty { "/" }, gate, controller.packageName)
            }
        }
    }

    private fun mappingsOf(method: Method): List<Pair<String, String>> = method.annotations
        .filter { it.annotationClass.java.isAnnotationPresent(HttpMethodMapping::class.java) }
        .map { mapping ->
            val path = mapping.annotationClass.java.getMethod("value").invoke(mapping) as String
            mapping.annotationClass.java.simpleName.uppercase() to path
        }

    private fun String.isUnder(prefix: String) = this == prefix || startsWith("$prefix/")

    private fun String.isInPackage(name: String) = this == name || startsWith("$name.")

    private data class Route(
        val method: String,
        val path: String,
        val gate: Set<String>,
        val packageName: String
    ) {
        override fun toString() = "$method $path (gated on $gate)"
    }
}
