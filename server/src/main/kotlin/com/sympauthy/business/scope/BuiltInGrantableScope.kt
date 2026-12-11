package com.sympauthy.business.scope

/**
 * Enumeration of built-in grantable scopes that are not admin scopes.
 *
 * These scopes are always available and cannot be configured or disabled via YAML configuration.
 * Scopes marked as [autoGranted] are granted on the request alone: automatically granted when requested, never
 * granted by the authorization webhook to a request that did not name them, and refused at startup in a user
 * scope granting rule.
 *
 * @see BuiltInGrantableScopeId for the string constants used in configuration and token claims.
 */
enum class BuiltInGrantableScope(
    val scope: String,
    val publishedIn: Set<ScopePublicationPlace>,
    val autoGranted: Boolean
) {
    OPENID(
        BuiltInGrantableScopeId.OPENID,
        publishedIn = setOf(ScopePublicationPlace.DISCOVERY),
        autoGranted = true
    ),

    /**
     * Asks for a refresh token, as OpenID Connect Core §11 defines it. Granted on the request alone, and only
     * where the client can be issued one; see `docs/design/security.md`.
     */
    OFFLINE_ACCESS(
        BuiltInGrantableScopeId.OFFLINE_ACCESS,
        publishedIn = setOf(ScopePublicationPlace.DISCOVERY),
        autoGranted = true
    );
}

/**
 * Return true if the scope id belongs to a [BuiltInGrantableScope].
 */
fun String.isBuiltInGrantableScope(): Boolean = BuiltInGrantableScope.entries.any { it.scope == this }

/**
 * Return true if the scope id belongs to a [BuiltInGrantableScope] that is [BuiltInGrantableScope.autoGranted],
 * so granted on the request alone.
 */
fun String.isAutoGrantedScope(): Boolean = BuiltInGrantableScope.entries.any { it.autoGranted && it.scope == this }

object BuiltInGrantableScopeId {
    const val OPENID = "openid"
    const val OFFLINE_ACCESS = "offline_access"
}
