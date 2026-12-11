package com.sympauthy.api.ssf

import com.sympauthy.api.admin.receiver.AdminReceiverSharedSignalsResource
import com.sympauthy.api.allowableValuesOf
import com.sympauthy.business.sharedsignals.SecurityEventType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

/**
 * Holds the event types the stream endpoints and the administration API publish to the types a receiver may be sent.
 */
class SharedSignalsAllowableValuesTest {

    private val subscribable = SecurityEventType.subscribableTypes.map { it.uri }.toSet()

    @ParameterizedTest
    @ValueSource(strings = ["eventsSupported", "eventsRequested", "eventsDelivered"])
    fun `Every event type a receiver may be sent is published in the stream configuration`(property: String) {
        assertEquals(subscribable, allowableValuesOf(StreamConfigurationResource::class, property).toSet())
    }

    @Test
    fun `Every event type a receiver may be sent is published on the receiver of the administration API`() {
        assertEquals(subscribable, allowableValuesOf(AdminReceiverSharedSignalsResource::class, "events").toSet())
    }
}
