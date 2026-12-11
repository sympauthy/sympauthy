package com.sympauthy.business.securitycontext

/**
 * A place somebody was seen at: the address, the user agent and the location a request carried, as
 * [ObservedRequest] read them, or as a session kept them where a credential was proven.
 */
data class ObservedPlace(
    val ipAddress: String,
    val userAgent: String?,
    val geo: SecurityContextGeo?
)

/**
 * The place this request came from.
 */
fun ObservedRequest.toPlace(): ObservedPlace = ObservedPlace(ipAddress = ipAddress, userAgent = userAgent, geo = geo)
