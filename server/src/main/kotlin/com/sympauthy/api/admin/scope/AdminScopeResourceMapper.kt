package com.sympauthy.api.admin.scope

import com.sympauthy.business.claim.Claim
import com.sympauthy.business.scope.Scope
import com.sympauthy.business.scope.ScopeType
import com.sympauthy.business.scope.isEnabled
import com.sympauthy.business.scope.origin
import com.sympauthy.platform.util.wireName
import jakarta.inject.Singleton

@Singleton
class AdminScopeResourceMapper {

    fun toResource(scope: Scope, claims: List<Claim>): AdminScopeResource {
        return AdminScopeResource(
            id = scope.scope,
            type = scope.type.wireName,
            origin = scope.origin.wireName,
            enabled = scope.isEnabled,
            claims = if (scope.type == ScopeType.CONSENTABLE) claims.map { it.id } else null
        )
    }
}
