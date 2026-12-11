package com.sympauthy.api.admin.receiver

import com.sympauthy.business.receiver.Receiver
import com.sympauthy.business.sharedsignals.SecurityEventType
import com.sympauthy.platform.wireName
import jakarta.inject.Singleton

@Singleton
class AdminReceiverResourceMapper {

    fun toResource(receiver: Receiver): AdminReceiverResource {
        return AdminReceiverResource(
            id = receiver.id,
            url = receiver.authorization?.url?.toString(),
            callbacks = receiver.callbacks.map { it.wireName }.sorted(),
            backchannelLogout = receiver.backchannelLogout?.let {
                AdminReceiverBackchannelLogoutResource(uri = it.uri.toString())
            },
            sharedSignals = receiver.sharedSignals?.let { sharedSignals ->
                AdminReceiverSharedSignalsResource(
                    endpoint = sharedSignals.endpoint.toString(),
                    events = SecurityEventType.subscribableTypes.filter { it in sharedSignals.events }.map { it.uri }
                )
            }
        )
    }
}
