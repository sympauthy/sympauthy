package com.sympauthy.business.audit

import com.sympauthy.business.securitycontext.ObservedPlace
import com.sympauthy.data.audit.AuditEventEntity
import io.micronaut.context.annotation.Value
import io.micronaut.json.tree.JsonNode
import io.micronaut.serde.ObjectMapper
import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.time.ZoneOffset
import java.util.*

/**
 * Writes a recorded event as the OCSF 1.9.0 event `docs/design/audit.md` shapes: every attribute OCSF requires or
 * recommends for the event's class that the server knows a value for, each `_id` beside its caption, and nothing
 * OCSF's class has no place for.
 */
@Singleton
class AuditEventMapper(
    @Inject private val objectMapper: ObjectMapper,
    @param:Value("\${micronaut.application.version}") private val version: String
) {

    /**
     * [event] as the record writes it: the OCSF event it is, built once, as the document the collector is sent and as
     * the row keeping that document beside the columns copied out of it, which the administration API reads the record
     * by.
     */
    fun toWrittenAuditEvent(event: AuditEvent): WrittenAuditEvent {
        val ocsfEvent = toOcsfEvent(event)
        val document = objectMapper.writeValueToTree(ocsfEvent)
        val user = ocsfEvent.user
        val isClient = user?.typeId == AuditUserType.SERVICE.typeId
        return WrittenAuditEvent(
            document = document,
            entity = AuditEventEntity(
                id = event.id,
                creationDate = event.time,
                event = objectMapper.writeValueAsString(document),
                traceId = event.trace?.traceId,
                spanId = event.trace?.spanId,
                activity = event.activity.name,
                failure = event.failure?.name,
                aboutUserId = user?.takeUnless { isClient }?.uid?.let(UUID::fromString),
                aboutClientId = user?.takeIf { isClient }?.uid,
                actorClientId = ocsfEvent.actor?.application?.uid,
                clientId = ocsfEvent.service?.uid,
                address = ocsfEvent.srcEndpoint?.ip
            )
        )
    }

    internal fun toOcsfEvent(event: AuditEvent): OcsfEvent {
        val activity = event.activity
        val ocsfClass = activity.ocsfClass
        val isAuthentication = ocsfClass == OcsfClass.AUTHENTICATION
        val carriesAuthFactor = activity == AuditActivity.ENABLE_MFA_FACTORS ||
            activity == AuditActivity.DISABLE_MFA_FACTORS || activity == AuditActivity.LOGON
        return OcsfEvent(
            metadata = OcsfMetadata(
                uid = event.id.toString(),
                correlationUid = event.correlationId.toString(),
                version = OCSF_VERSION,
                profiles = emptyList(),
                product = OcsfProduct(name = PRODUCT_NAME, vendorName = PRODUCT_NAME, version = version)
            ),
            time = event.time.toInstant(ZoneOffset.UTC).toEpochMilli(),
            categoryUid = ocsfClass.categoryUid,
            categoryName = ocsfClass.categoryName,
            classUid = ocsfClass.classUid,
            className = ocsfClass.className,
            activityId = activity.activityId,
            activityName = activity.activityName,
            typeUid = activity.typeUid,
            typeName = activity.typeName,
            severityId = if (event.failure == null) INFORMATIONAL_ID else LOW_ID,
            severity = if (event.failure == null) INFORMATIONAL else LOW,
            statusId = if (event.failure == null) SUCCESS_ID else FAILURE_ID,
            status = if (event.failure == null) SUCCESS else FAILURE,
            statusDetail = event.failure?.statusDetail,
            user = event.user?.takeIf { ocsfClass != OcsfClass.ENTITY_MANAGEMENT }?.let(::toOcsfUser),
            actor = event.actor?.takeIf { event.failure == null }?.let(::toOcsfActor),
            service = event.service?.takeIf { isAuthentication }?.let { OcsfService(uid = it.uid, name = it.name) },
            authProtocolId = event.authProtocol?.takeIf { isAuthentication }?.protocolId,
            authProtocol = event.authProtocol?.takeIf { isAuthentication }?.protocolName,
            accountSwitchTypeId = IMPERSONATE_ID.takeIf { activity == AuditActivity.ACCOUNT_SWITCH },
            accountSwitchType = IMPERSONATE.takeIf { activity == AuditActivity.ACCOUNT_SWITCH },
            isMfa = event.isMfa?.takeIf { activity == AuditActivity.LOGON },
            session = event.sessionId?.takeIf { isAuthentication }?.let { OcsfSession(uid = it.toString()) },
            privileges = event.privileges?.takeIf {
                activity == AuditActivity.ASSIGN_PRIVILEGES || activity == AuditActivity.REMOVE_PRIVILEGES
            },
            authFactors = event.authFactor?.takeIf { carriesAuthFactor }?.let { listOf(toOcsfAuthFactor(it)) },
            entity = event.invitationId?.takeIf { ocsfClass == OcsfClass.ENTITY_MANAGEMENT }?.let {
                OcsfManagedEntity(uid = it.toString(), typeId = OTHER_ID, type = INVITATION)
            },
            srcEndpoint = event.place?.let(::toOcsfNetworkEndpoint),
            httpRequest = event.place?.userAgent?.let { OcsfHttpRequest(userAgent = it) },
            unmapped = event.changes
                ?.takeIf { activity == AuditActivity.UPDATE_USER && !it.isEmpty }
                ?.let(::toOcsfUnmapped)
        )
    }

    private fun toOcsfUser(user: AuditUser): OcsfUser = OcsfUser(
        uid = user.uid,
        name = user.name,
        typeId = user.type.typeId,
        type = user.type.typeName,
        hasMfa = user.hasMfa
    )

    private fun toOcsfAuthFactor(factor: AuditAuthFactor): OcsfAuthFactor = OcsfAuthFactor(
        factorTypeId = factor.factorTypeId,
        factorType = factor.factorType,
        isTotp = factor.isTotp
    )

    private fun toOcsfActor(actor: AuditActor): OcsfActor = OcsfActor(
        user = actor.user?.let(::toOcsfUser),
        application = actor.application?.let { OcsfApplication(uid = it.uid, name = it.name) }
    )

    /**
     * The address of [place], with the country, the region's code and the city its edges placed it in, and
     * neither the region's name, the time zone nor the postal code.
     */
    private fun toOcsfNetworkEndpoint(place: ObservedPlace): OcsfNetworkEndpoint {
        val geo = place.geo
        val location = if (geo?.countryCode != null || geo?.regionCode != null || geo?.city != null) {
            OcsfLocation(country = geo.countryCode, region = geo.regionCode, city = geo.city)
        } else {
            null
        }
        return OcsfNetworkEndpoint(ip = place.ipAddress, location = location)
    }

    private fun toOcsfUnmapped(changes: AuditUserChanges): OcsfUnmapped = OcsfUnmapped(
        claimsChanged = changes.claimsChanged.takeIf { it.isNotEmpty() },
        claimsValidated = changes.claimsValidated.takeIf { it.isNotEmpty() },
        providerLinked = changes.providerLinked,
        providerUnlinked = changes.providerUnlinked
    )

    companion object {
        const val OCSF_VERSION = "1.9.0"
        const val PRODUCT_NAME = "SympAuthy"

        private const val INFORMATIONAL_ID = 1
        private const val INFORMATIONAL = "Informational"
        private const val LOW_ID = 2
        private const val LOW = "Low"
        private const val SUCCESS_ID = 1
        private const val SUCCESS = "Success"
        private const val FAILURE_ID = 2
        private const val FAILURE = "Failure"
        private const val IMPERSONATE_ID = 2
        private const val IMPERSONATE = "Impersonate"
        private const val OTHER_ID = 99
        private const val INVITATION = "invitation"
    }
}

/**
 * An event as the record writes it: [document], the OCSF event it is, and [entity], the row keeping that document.
 */
data class WrittenAuditEvent(
    val document: JsonNode,
    val entity: AuditEventEntity
)
