package com.sympauthy.business.audit

import com.sympauthy.business.securitycontext.ObservedPlace
import com.sympauthy.business.securitycontext.SecurityContextGeo
import io.micronaut.json.tree.JsonNode
import io.micronaut.serde.ObjectMapper
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.time.LocalDateTime
import java.util.*

class AuditEventMapperTest {

    private val objectMapper = ObjectMapper.getDefault()

    private val mapper = AuditEventMapper(objectMapper, "1.2.3")

    private val userId = UUID.randomUUID()

    private val user = AuditUser(
        uid = userId.toString(),
        name = "ada@example.com",
        type = AuditUserType.USER,
        hasMfa = true
    )

    private val actor = AuditActor(user = user, application = AuditApplication(uid = "web", name = "Web"))

    private fun event(
        activity: AuditActivity,
        failure: AuditFailure? = null,
        user: AuditUser? = this.user,
        actor: AuditActor? = this.actor,
        place: ObservedPlace? = null
    ) = AuditEvent(
        id = UUID.randomUUID(),
        correlationId = UUID.randomUUID(),
        time = LocalDateTime.of(2026, 12, 11, 9, 30),
        activity = activity,
        failure = failure,
        user = user,
        actor = actor,
        place = place,
        trace = null
    )

    private fun json(event: AuditEvent): JsonNode = mapper.toWrittenAuditEvent(event).document

    @Test
    fun `toWrittenAuditEvent - Copy out what the event is about, who acted, the client it concerns and the address`() {
        val logon = event(
            AuditActivity.LOGON,
            place = ObservedPlace(ipAddress = "203.0.113.42", userAgent = null, geo = null)
        ).copy(service = AuditService("mobile", "Mobile"))

        val entity = mapper.toWrittenAuditEvent(logon).entity

        assertEquals(logon.id, entity.id)
        assertEquals(logon.time, entity.creationDate)
        assertEquals("LOGON", entity.activity)
        assertNull(entity.failure)
        assertEquals(userId, entity.aboutUserId)
        assertNull(entity.aboutClientId)
        assertEquals("web", entity.actorClientId)
        assertEquals("mobile", entity.clientId)
        assertEquals("203.0.113.42", entity.address)
        assertEquals(objectMapper.writeValueAsString(json(logon)), entity.event)
    }

    @Test
    fun `toWrittenAuditEvent - Name the client a failed client authentication is about, and no actor`() {
        val failed = event(
            AuditActivity.LOGON,
            failure = AuditFailure.INVALID_CREDENTIALS,
            user = AuditUser(uid = "backend", name = null, type = AuditUserType.SERVICE, hasMfa = null)
        ).copy(service = AuditService("backend", "Backend"))

        val entity = mapper.toWrittenAuditEvent(failed).entity

        assertEquals("INVALID_CREDENTIALS", entity.failure)
        assertNull(entity.aboutUserId)
        assertEquals("backend", entity.aboutClientId)
        assertNull(entity.actorClientId)
        assertEquals("backend", entity.clientId)
    }

    @Test
    fun `toWrittenAuditEvent - Name no client an event of another class concerns`() {
        val update = event(AuditActivity.UPDATE_USER).copy(service = AuditService("web", "Web"))

        assertNull(mapper.toWrittenAuditEvent(update).entity.clientId)
    }

    @Test
    fun `toWrittenAuditEvent - Write every id beside its caption`() {
        val document = json(
            event(AuditActivity.LOGON)
                .copy(service = AuditService("web", "Web"), authProtocol = AuditAuthProtocol.OPENID)
        )

        listOf(
            "category_uid" to 3, "category_name" to "Identity & Access Management",
            "class_uid" to 3002, "class_name" to "Authentication",
            "activity_id" to 1, "activity_name" to "Logon",
            "type_uid" to 300_201L, "type_name" to "Authentication: Logon",
            "severity_id" to 1, "severity" to "Informational",
            "status_id" to 1, "status" to "Success",
            "auth_protocol_id" to 4, "auth_protocol" to "OpenID"
        ).forEach { (name, value) ->
            assertEquals(value, document.get(name)?.value, name)
        }
        assertEquals(1, document.get("user")?.get("type_id")?.value)
        assertEquals("User", document.get("user")?.get("type")?.value)
    }

    @Test
    fun `toWrittenAuditEvent - Write a client as a user of the type Service`() {
        val document = json(
            event(
                AuditActivity.LOGON,
                failure = AuditFailure.INVALID_CREDENTIALS,
                user = AuditUser(uid = "backend", name = null, type = AuditUserType.SERVICE, hasMfa = null),
                actor = null
            )
        )

        assertEquals(4, document.get("user")?.get("type_id")?.value)
        assertEquals("Service", document.get("user")?.get("type")?.value)
    }

    @Test
    fun `toOcsfEvent - Write a success as informational, with no detail`() {
        val ocsf = mapper.toOcsfEvent(event(AuditActivity.LOGON))

        assertEquals(1, ocsf.severityId)
        assertEquals("Informational", ocsf.severity)
        assertEquals(1, ocsf.statusId)
        assertEquals("Success", ocsf.status)
        assertNull(ocsf.statusDetail)
    }

    @Test
    fun `toOcsfEvent - Write a failure as low, with its detail and no actor`() {
        val ocsf = mapper.toOcsfEvent(event(AuditActivity.LOGON, failure = AuditFailure.ACCOUNT_DISABLED))

        assertEquals(2, ocsf.severityId)
        assertEquals("Low", ocsf.severity)
        assertEquals(2, ocsf.statusId)
        assertEquals("Failure", ocsf.status)
        assertEquals("ACCOUNT_DISABLED", ocsf.statusDetail)
        assertNull(ocsf.actor)
    }

    @Test
    fun `toOcsfEvent - Write a failure carrying no detail with none`() {
        val ocsf = mapper.toOcsfEvent(event(AuditActivity.LOGON, failure = AuditFailure.OTHER))

        assertEquals("Failure", ocsf.status)
        assertNull(ocsf.statusDetail)
    }

    @Test
    fun `toOcsfEvent - Name the schema version, no profile, and the product`() {
        val event = event(AuditActivity.LOGON)

        val metadata = mapper.toOcsfEvent(event).metadata

        assertEquals(event.id.toString(), metadata.uid)
        assertEquals(event.correlationId.toString(), metadata.correlationUid)
        assertEquals("1.9.0", metadata.version)
        assertEquals(emptyList<String>(), metadata.profiles)
        assertEquals(OcsfProduct(name = "SympAuthy", vendorName = "SympAuthy", version = "1.2.3"), metadata.product)
    }

    @Test
    fun `toOcsfEvent - Write the event's time in milliseconds since the epoch, as UTC`() {
        val ocsf = mapper.toOcsfEvent(event(AuditActivity.LOGON))

        assertEquals(1_796_981_400_000L, ocsf.time)
    }

    @Test
    fun `toOcsfEvent - Carry the service, the protocol and the session on an Authentication event`() {
        val sessionId = UUID.randomUUID()
        val logon = event(AuditActivity.LOGON).copy(
            service = AuditService("web", "Web"),
            authProtocol = AuditAuthProtocol.OAUTH2,
            isMfa = true,
            sessionId = sessionId
        )

        val ocsf = mapper.toOcsfEvent(logon)

        assertEquals(OcsfService(uid = "web", name = "Web"), ocsf.service)
        assertEquals(6, ocsf.authProtocolId)
        assertEquals("OAUTH 2.0", ocsf.authProtocol)
        assertEquals(true, ocsf.isMfa)
        assertEquals(OcsfSession(uid = sessionId.toString()), ocsf.session)
        assertNull(ocsf.accountSwitchTypeId)
    }

    @Test
    fun `toOcsfEvent - Write an Account Switch as an impersonation`() {
        val ocsf = mapper.toOcsfEvent(event(AuditActivity.ACCOUNT_SWITCH))

        assertEquals(2, ocsf.accountSwitchTypeId)
        assertEquals("Impersonate", ocsf.accountSwitchType)
    }

    @Test
    fun `toOcsfEvent - Leave the attributes of an Authentication event off a User Management one`() {
        val update = event(AuditActivity.UPDATE_USER).copy(
            service = AuditService("web", "Web"),
            authProtocol = AuditAuthProtocol.OPENID,
            isMfa = true,
            sessionId = UUID.randomUUID()
        )

        val ocsf = mapper.toOcsfEvent(update)

        assertNull(ocsf.service)
        assertNull(ocsf.authProtocolId)
        assertNull(ocsf.isMfa)
        assertNull(ocsf.session)
    }

    @Test
    fun `toOcsfEvent - Carry what an Update changed, in unmapped`() {
        val update = event(AuditActivity.UPDATE_USER).copy(
            changes = AuditUserChanges(claimsChanged = listOf("nickname"), providerLinked = "discord")
        )

        val ocsf = mapper.toOcsfEvent(update)

        assertEquals(
            OcsfUnmapped(claimsChanged = listOf("nickname"), claimsValidated = null, providerLinked = "discord"),
            ocsf.unmapped
        )
    }

    @Test
    fun `toOcsfEvent - Leave unmapped off an Update that changed nothing`() {
        val update = event(AuditActivity.UPDATE_USER).copy(changes = AuditUserChanges())

        assertNull(mapper.toOcsfEvent(update).unmapped)
    }

    @Test
    fun `toOcsfEvent - Carry the scopes on an Assign and a Remove Privileges`() {
        listOf(AuditActivity.ASSIGN_PRIVILEGES, AuditActivity.REMOVE_PRIVILEGES).forEach { activity ->
            val ocsf = mapper.toOcsfEvent(event(activity).copy(privileges = listOf("openid", "profile")))

            assertEquals(listOf("openid", "profile"), ocsf.privileges)
        }
    }

    @Test
    fun `toOcsfEvent - Carry the factor an Enable and a Disable MFA Factors changed, and a Logon used`() {
        listOf(AuditActivity.ENABLE_MFA_FACTORS, AuditActivity.DISABLE_MFA_FACTORS).forEach { activity ->
            val ocsf = mapper.toOcsfEvent(event(activity).copy(authFactor = AuditAuthFactor.OTP))

            assertEquals(listOf(OcsfAuthFactor(factorTypeId = 7, factorType = "OTP", isTotp = true)), ocsf.authFactors)
        }
        assertEquals(
            listOf(OcsfAuthFactor(factorTypeId = 10, factorType = "WebAuthn", isTotp = null)),
            mapper.toOcsfEvent(event(AuditActivity.LOGON).copy(authFactor = AuditAuthFactor.WEBAUTHN)).authFactors
        )
        assertNull(mapper.toOcsfEvent(event(AuditActivity.LOGON)).authFactors)
        assertNull(
            mapper.toOcsfEvent(event(AuditActivity.UPDATE_USER).copy(authFactor = AuditAuthFactor.OTP)).authFactors
        )
    }

    @Test
    fun `toOcsfEvent - Write an invitation as an entity of another type, naming no user`() {
        val invitationId = UUID.randomUUID()
        val created = event(AuditActivity.CREATE_ENTITY).copy(invitationId = invitationId)

        val ocsf = mapper.toOcsfEvent(created)

        assertEquals(OcsfManagedEntity(uid = invitationId.toString(), typeId = 99, type = "invitation"), ocsf.entity)
        assertNull(ocsf.user)
        assertEquals("Entity Management", ocsf.className)
    }

    @Test
    fun `toOcsfEvent - Place the address at its country, region code and city alone`() {
        val place = ObservedPlace(
            ipAddress = "203.0.113.7",
            userAgent = "Mozilla/5.0",
            geo = SecurityContextGeo(
                countryCode = "FR",
                regionCode = "ARA",
                region = "Auvergne-Rhone-Alpes",
                city = "Lyon",
                postalCode = "69001",
                timeZone = "Europe/Paris"
            )
        )

        val ocsf = mapper.toOcsfEvent(event(AuditActivity.LOGON, place = place))

        assertEquals(
            OcsfNetworkEndpoint(
                ip = "203.0.113.7",
                location = OcsfLocation(country = "FR", region = "ARA", city = "Lyon")
            ),
            ocsf.srcEndpoint
        )
        assertEquals(OcsfHttpRequest(userAgent = "Mozilla/5.0"), ocsf.httpRequest)
    }

    @Test
    fun `toOcsfEvent - Write an address with no location or user agent as the address alone`() {
        val place = ObservedPlace(ipAddress = "203.0.113.7", userAgent = null, geo = null)

        val ocsf = mapper.toOcsfEvent(event(AuditActivity.LOGON, place = place))

        assertEquals(OcsfNetworkEndpoint(ip = "203.0.113.7", location = null), ocsf.srcEndpoint)
        assertNull(ocsf.httpRequest)
    }
}
