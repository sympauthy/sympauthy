package com.sympauthy.business.flow.mapper

import com.sympauthy.business.flow.model.InteractiveFlowSessionSecurityContext
import com.sympauthy.data.model.flow.InteractiveFlowSessionSecurityContextEntity
import jakarta.inject.Singleton

/**
 * Handle the mapping from the [InteractiveFlowSessionSecurityContextEntity] to the
 * [InteractiveFlowSessionSecurityContext] business model.
 *
 * The row's `fingerprint` is deliberately left behind: it is the key a place is deduplicated on and it
 * belongs to that write path, not to anything reading the observation back.
 */
@Singleton
class InteractiveFlowSessionSecurityContextMapper {

    fun toInteractiveFlowSessionSecurityContext(
        entity: InteractiveFlowSessionSecurityContextEntity
    ): InteractiveFlowSessionSecurityContext {
        return InteractiveFlowSessionSecurityContext(
            sessionId = entity.sessionId,
            ip = entity.ip,
            userAgent = entity.userAgent,
            countryCode = entity.countryCode,
            regionCode = entity.regionCode,
            region = entity.region,
            city = entity.city,
            timeZone = entity.timeZone,
            firstSeenDate = entity.firstSeenDate,
            lastSeenDate = entity.lastSeenDate,
            observationCount = entity.observationCount,
            provenDate = entity.provenDate,
        )
    }
}
