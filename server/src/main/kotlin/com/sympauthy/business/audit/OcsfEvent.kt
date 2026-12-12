package com.sympauthy.business.audit

import com.fasterxml.jackson.annotation.JsonProperty
import io.micronaut.serde.annotation.Serdeable

/**
 * The OCSF 1.9.0 event a recorded security event is written as, attribute for attribute. Its shape is OCSF's, so
 * every name here is OCSF's; which attributes an event fills is [AuditEventMapper]'s.
 *
 * A null attribute is left out of the document, as the serializer is configured to; an empty list is not.
 */
@Serdeable
data class OcsfEvent(
    val metadata: OcsfMetadata,
    val time: Long,
    @get:JsonProperty("category_uid") val categoryUid: Int,
    @get:JsonProperty("category_name") val categoryName: String,
    @get:JsonProperty("class_uid") val classUid: Int,
    @get:JsonProperty("class_name") val className: String,
    @get:JsonProperty("activity_id") val activityId: Int,
    @get:JsonProperty("activity_name") val activityName: String,
    @get:JsonProperty("type_uid") val typeUid: Long,
    @get:JsonProperty("type_name") val typeName: String,
    @get:JsonProperty("severity_id") val severityId: Int,
    val severity: String,
    @get:JsonProperty("status_id") val statusId: Int,
    val status: String,
    @get:JsonProperty("status_detail") val statusDetail: String? = null,
    val user: OcsfUser? = null,
    val actor: OcsfActor? = null,
    val service: OcsfService? = null,
    @get:JsonProperty("auth_protocol_id") val authProtocolId: Int? = null,
    @get:JsonProperty("auth_protocol") val authProtocol: String? = null,
    @get:JsonProperty("account_switch_type_id") val accountSwitchTypeId: Int? = null,
    @get:JsonProperty("account_switch_type") val accountSwitchType: String? = null,
    @get:JsonProperty("is_mfa") val isMfa: Boolean? = null,
    val session: OcsfSession? = null,
    val privileges: List<String>? = null,
    @get:JsonProperty("auth_factors") val authFactors: List<OcsfAuthFactor>? = null,
    val entity: OcsfManagedEntity? = null,
    @get:JsonProperty("src_endpoint") val srcEndpoint: OcsfNetworkEndpoint? = null,
    @get:JsonProperty("http_request") val httpRequest: OcsfHttpRequest? = null,
    val unmapped: OcsfUnmapped? = null
)

@Serdeable
data class OcsfMetadata(
    val uid: String,
    @get:JsonProperty("correlation_uid") val correlationUid: String,
    val version: String,
    val profiles: List<String>,
    val product: OcsfProduct
)

@Serdeable
data class OcsfProduct(
    val name: String,
    @get:JsonProperty("vendor_name") val vendorName: String,
    val version: String
)

@Serdeable
data class OcsfUser(
    val uid: String,
    val name: String? = null,
    @get:JsonProperty("type_id") val typeId: Int,
    val type: String,
    @get:JsonProperty("has_mfa") val hasMfa: Boolean? = null
)

@Serdeable
data class OcsfActor(
    val user: OcsfUser? = null,
    @get:JsonProperty("application") val application: OcsfApplication? = null
)

@Serdeable
data class OcsfApplication(
    val uid: String? = null,
    val name: String? = null
)

@Serdeable
data class OcsfService(
    val uid: String? = null,
    val name: String? = null
)

@Serdeable
data class OcsfSession(
    val uid: String
)

@Serdeable
data class OcsfAuthFactor(
    @get:JsonProperty("factor_type_id") val factorTypeId: Int,
    @get:JsonProperty("factor_type") val factorType: String,
    @get:JsonProperty("is_totp") val isTotp: Boolean? = null
)

@Serdeable
data class OcsfManagedEntity(
    val uid: String,
    @get:JsonProperty("type_id") val typeId: Int,
    val type: String
)

@Serdeable
data class OcsfNetworkEndpoint(
    val ip: String,
    val location: OcsfLocation? = null
)

@Serdeable
data class OcsfLocation(
    val country: String? = null,
    val region: String? = null,
    val city: String? = null
)

@Serdeable
data class OcsfHttpRequest(
    @get:JsonProperty("user_agent") val userAgent: String
)

@Serdeable
data class OcsfUnmapped(
    @get:JsonProperty("claims_changed") val claimsChanged: List<String>? = null,
    @get:JsonProperty("claims_validated") val claimsValidated: List<String>? = null,
    @get:JsonProperty("provider_linked") val providerLinked: String? = null,
    @get:JsonProperty("provider_unlinked") val providerUnlinked: String? = null
)
