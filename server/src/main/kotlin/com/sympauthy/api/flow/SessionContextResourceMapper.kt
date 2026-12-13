package com.sympauthy.api.flow

import com.sympauthy.business.flow.InteractiveFlowSession
import jakarta.inject.Inject
import jakarta.inject.Singleton

@Singleton
class SessionContextResourceMapper(
    @Inject private val clientMapper: ClientReferenceResourceMapper
) {

    /**
     * The context of [session], or an empty one where the state resolved to no session.
     */
    suspend fun toResource(session: InteractiveFlowSession?): SessionContextResource {
        if (session == null) return SessionContextResource()
        return SessionContextResource(
            client = clientMapper.toResourceOrNull(session),
            uiLocales = session.uiLocales.takeIf { it.isNotEmpty() },
            passkey = session.passkeyUsable
        )
    }
}
