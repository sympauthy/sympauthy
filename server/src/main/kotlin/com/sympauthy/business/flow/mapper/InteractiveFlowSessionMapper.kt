package com.sympauthy.business.flow.mapper

import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.exception.internalBusinessExceptionOf
import com.sympauthy.business.flow.model.CancelledInteractiveFlowSession
import com.sympauthy.business.flow.model.CompletedInteractiveFlowSession
import com.sympauthy.business.flow.model.FailedInteractiveFlowSession
import com.sympauthy.business.flow.model.InteractiveFlowHandBack
import com.sympauthy.business.flow.model.InteractiveFlowPurpose
import com.sympauthy.business.flow.model.InteractiveFlowRedirectType
import com.sympauthy.business.flow.model.InteractiveFlowSession
import com.sympauthy.business.flow.model.InteractiveFlowSessionStatus
import com.sympauthy.business.flow.model.InteractiveFlowType
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.model.interactiveFlowSessionExpiredExceptionOf
import com.sympauthy.business.flow.model.status
import com.sympauthy.data.model.InteractiveFlowSessionEntity
import com.sympauthy.platform.monitoring.telemetry.manager.SpanReference
import jakarta.inject.Singleton
import java.net.URI
import java.time.LocalDateTime
import java.util.UUID

/**
 * Handle the mapping from the [InteractiveFlowSessionEntity] to the subclasses of the sealed
 * [InteractiveFlowSession]. The status of the session is checked to determine the appropriate subclass
 * to map to:
 * - [FailedInteractiveFlowSession] if the [InteractiveFlowSessionEntity.errorDate] is not null, or if the
 *   session has expired.
 * - [CancelledInteractiveFlowSession] if the [InteractiveFlowSessionEntity.cancelDate] is not null.
 * - [CompletedInteractiveFlowSession] if the [InteractiveFlowSessionEntity.completeDate] is not null.
 *   A completed and a cancelled session are refused without the hand-back they return the end-user through.
 * - [OnGoingInteractiveFlowSession] otherwise.
 *
 * If the content of the [InteractiveFlowSessionEntity] is not valid, according to the status of the
 * session, an internal [BusinessException] "mapper.interactive_flow_session.invalid_property" is thrown.
 */
@Singleton
class InteractiveFlowSessionMapper {

    fun toOnGoingInteractiveFlowSession(entity: InteractiveFlowSessionEntity): OnGoingInteractiveFlowSession {
        return OnGoingInteractiveFlowSession(
            id = entity.id ?: throw invalidBusinessException("id"),
            purposes = purposes(entity.purposes, "purposes"),
            flowType = flowType(entity),
            initiatingClientId = entity.initiatingClientId,
            uiLocales = entity.uiLocales.toList(),
            flowId = entity.flowId,
            expirationDate = entity.expirationDate,
            startedBy = SpanReference.ofOrNull(entity.startedByTraceId, entity.startedBySpanId),
            handBack = handBack(entity),
            sessionDate = entity.sessionDate,
            version = entity.version,
            userId = entity.userId,
            signedUp = entity.signedUp,
            completedPurposes = purposes(entity.completedPurposes, "completedPurposes"),
            mfaPassedDate = entity.mfaPassedDate,
        )
    }

    fun toCompletedInteractiveFlowSession(entity: InteractiveFlowSessionEntity): CompletedInteractiveFlowSession {
        return CompletedInteractiveFlowSession(
            id = entity.id ?: throw invalidBusinessException("id"),
            purposes = purposes(entity.purposes, "purposes"),
            flowType = flowType(entity),
            initiatingClientId = entity.initiatingClientId,
            uiLocales = entity.uiLocales.toList(),
            flowId = entity.flowId,
            expirationDate = entity.expirationDate,
            startedBy = SpanReference.ofOrNull(entity.startedByTraceId, entity.startedBySpanId),
            handBack = handBack(entity) ?: throw invalidBusinessException("redirectUri"),
            sessionDate = entity.sessionDate,
            userId = entity.userId ?: throw invalidBusinessException("userId"),
            signedUp = entity.signedUp,
            completedPurposes = purposes(entity.completedPurposes, "completedPurposes"),
            mfaPassedDate = entity.mfaPassedDate,
            completeDate = entity.completeDate ?: throw invalidBusinessException("completeDate"),
        )
    }

    fun toCancelledInteractiveFlowSession(entity: InteractiveFlowSessionEntity): CancelledInteractiveFlowSession {
        return CancelledInteractiveFlowSession(
            id = entity.id ?: throw invalidBusinessException("id"),
            purposes = purposes(entity.purposes, "purposes"),
            flowType = flowType(entity),
            initiatingClientId = entity.initiatingClientId,
            uiLocales = entity.uiLocales.toList(),
            flowId = entity.flowId,
            expirationDate = entity.expirationDate,
            startedBy = SpanReference.ofOrNull(entity.startedByTraceId, entity.startedBySpanId),
            handBack = handBack(entity) ?: throw invalidBusinessException("redirectUri"),
            userId = entity.userId,
            cancelDate = entity.cancelDate ?: throw invalidBusinessException("cancelDate"),
        )
    }

    fun toFailedInteractiveFlowSession(entity: InteractiveFlowSessionEntity): FailedInteractiveFlowSession {
        return FailedInteractiveFlowSession(
            id = entity.id ?: throw invalidBusinessException("id"),
            purposes = purposes(entity.purposes, "purposes"),
            flowType = flowType(entity),
            initiatingClientId = entity.initiatingClientId,
            uiLocales = entity.uiLocales.toList(),
            flowId = entity.flowId,
            expirationDate = entity.expirationDate,
            startedBy = SpanReference.ofOrNull(entity.startedByTraceId, entity.startedBySpanId),
            handBack = handBack(entity),
            errorDetailsId = entity.errorDetailsId ?: throw invalidBusinessException("errorDetailsId"),
            errorDescriptionId = entity.errorDescriptionId,
            errorValues = entity.errorValues,
            errorDate = entity.errorDate ?: throw invalidBusinessException("errorDate")
        )
    }

    fun toExpiredInteractiveFlowSession(entity: InteractiveFlowSessionEntity): FailedInteractiveFlowSession {
        val expired = interactiveFlowSessionExpiredExceptionOf(entity.expirationDate)
        return FailedInteractiveFlowSession(
            id = entity.id ?: throw invalidBusinessException("id"),
            purposes = purposes(entity.purposes, "purposes"),
            flowType = flowType(entity),
            initiatingClientId = entity.initiatingClientId,
            uiLocales = entity.uiLocales.toList(),
            flowId = entity.flowId,
            errorDetailsId = expired.detailsId,
            errorDescriptionId = expired.descriptionId,
            errorValues = expired.values,
            expirationDate = entity.expirationDate,
            startedBy = SpanReference.ofOrNull(entity.startedByTraceId, entity.startedBySpanId),
            handBack = handBack(entity),
            errorDate = entity.expirationDate,
            statusAtExpiry = toStatus(entity),
        )
    }

    fun toInteractiveFlowSession(entity: InteractiveFlowSessionEntity): InteractiveFlowSession {
        return when {
            entity.errorDate != null -> toFailedInteractiveFlowSession(entity)
            entity.expirationDate.isBefore(LocalDateTime.now()) -> toExpiredInteractiveFlowSession(entity)
            entity.cancelDate != null -> toCancelledInteractiveFlowSession(entity)
            entity.completeDate != null -> toCompletedInteractiveFlowSession(entity)
            else -> toOnGoingInteractiveFlowSession(entity)
        }
    }

    /**
     * What became of the session [entity], read from its terminal columns with **expiry evaluated last**.
     *
     * This is not the order [toInteractiveFlowSession] walks, and [InteractiveFlowSessionStatus] carries why
     * the two differ. Read this where the question is what happened to the session; read the projection where
     * the question is what to do with it now.
     */
    fun toStatus(entity: InteractiveFlowSessionEntity): InteractiveFlowSessionStatus = when {
        entity.errorDate != null -> InteractiveFlowSessionStatus.FAILED
        entity.cancelDate != null -> InteractiveFlowSessionStatus.CANCELLED
        entity.completeDate != null -> InteractiveFlowSessionStatus.COMPLETED
        entity.expirationDate.isBefore(LocalDateTime.now()) -> InteractiveFlowSessionStatus.EXPIRED
        else -> InteractiveFlowSessionStatus.ONGOING
    }

    /**
     * The session [entity] as the subclass [status] names, rather than as [toInteractiveFlowSession] would
     * project it.
     *
     * [InteractiveFlowSessionStatus.EXPIRED] maps to an [OnGoingInteractiveFlowSession]: an abandoned session
     * still carries its user, its completed purposes and the date it started, and a reader asking which
     * purpose it stalled on is asking about exactly that session. Handing it over as a
     * [FailedInteractiveFlowSession] instead would drop all three.
     */
    fun toInteractiveFlowSessionAs(
        entity: InteractiveFlowSessionEntity,
        status: InteractiveFlowSessionStatus
    ): InteractiveFlowSession = when (status) {
        InteractiveFlowSessionStatus.ONGOING,
        InteractiveFlowSessionStatus.EXPIRED -> toOnGoingInteractiveFlowSession(entity)

        InteractiveFlowSessionStatus.COMPLETED -> toCompletedInteractiveFlowSession(entity)
        InteractiveFlowSessionStatus.CANCELLED -> toCancelledInteractiveFlowSession(entity)
        InteractiveFlowSessionStatus.FAILED -> toFailedInteractiveFlowSession(entity)
    }

    /**
     * The identifier of the session [entity], refusing a row that has none.
     */
    fun toId(entity: InteractiveFlowSessionEntity): UUID = entity.id ?: throw invalidBusinessException("id")

    /**
     * The flow the session [entity] runs, refusing a column naming none.
     */
    fun toFlowType(entity: InteractiveFlowSessionEntity): InteractiveFlowType = flowType(entity)

    /**
     * The purposes the session [entity] carries, read from its own column, in the order it carries them.
     */
    fun toPurposes(entity: InteractiveFlowSessionEntity): List<InteractiveFlowPurpose> =
        purposes(entity.purposes, "purposes")

    /**
     * The purposes the session [entity] has resolved, read from its own column.
     *
     * For a reader that has to answer for any status: [CancelledInteractiveFlowSession] and
     * [FailedInteractiveFlowSession] carry no completed-purpose list, and a session in either state is one
     * somebody is asking how far it got.
     */
    fun toCompletedPurposes(entity: InteractiveFlowSessionEntity): List<InteractiveFlowPurpose> =
        purposes(entity.completedPurposes, "completedPurposes")

    /**
     * The purposes the column [property] holds, one per element of [purposes].
     */
    private fun purposes(purposes: Array<String>, property: String) = purposes.map { purpose(it, property) }

    /**
     * The purpose [purpose] names, refusing the column [property] where it names none.
     */
    private fun purpose(purpose: String, property: String): InteractiveFlowPurpose {
        return try {
            InteractiveFlowPurpose.valueOf(purpose)
        } catch (e: IllegalArgumentException) {
            throw invalidBusinessException(property, e)
        }
    }

    /**
     * The flow the session [entity] names, refusing the column where it names none.
     */
    private fun flowType(entity: InteractiveFlowSessionEntity): InteractiveFlowType {
        return try {
            InteractiveFlowType.valueOf(entity.flowType)
        } catch (e: IllegalArgumentException) {
            throw invalidBusinessException("flowType", e)
        }
    }

    /**
     * Where the session [entity] hands the end-user back to, or null where it holds neither the URI nor its
     * type. A row holding one without the other is refused.
     */
    private fun handBack(entity: InteractiveFlowSessionEntity): InteractiveFlowHandBack? {
        if (entity.redirectUri == null && entity.redirectType == null) return null
        val redirectUri = entity.redirectUri ?: throw invalidBusinessException("redirectUri")
        val redirectType = entity.redirectType ?: throw invalidBusinessException("redirectType")
        return InteractiveFlowHandBack(
            uri = try {
                URI.create(redirectUri)
            } catch (e: IllegalArgumentException) {
                throw invalidBusinessException("redirectUri", e)
            },
            type = try {
                InteractiveFlowRedirectType.valueOf(redirectType)
            } catch (e: IllegalArgumentException) {
                throw invalidBusinessException("redirectType", e)
            },
            returnState = entity.returnState
        )
    }

    private fun invalidBusinessException(
        invalidProperty: String,
        cause: Throwable? = null
    ): BusinessException {
        return internalBusinessExceptionOf(
            detailsId = "mapper.interactive_flow_session.invalid_property",
            throwable = cause,
            values = arrayOf("property" to invalidProperty)
        )
    }
}
