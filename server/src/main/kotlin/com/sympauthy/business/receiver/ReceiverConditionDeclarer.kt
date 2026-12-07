package com.sympauthy.business.receiver

import com.sympauthy.config.receiver.EnabledReceiversConfig
import com.sympauthy.config.receiver.ReceiversConfig
import com.sympauthy.platform.health.Condition
import com.sympauthy.platform.health.ConditionDeclarer
import jakarta.inject.Inject
import jakarta.inject.Singleton

/**
 * Declares every receiver the configuration declares, once whatever number of clients reference it, and none where
 * the receivers it declares are invalid.
 */
@Singleton
class ReceiverConditionDeclarer(
    @Inject private val uncheckedReceiversConfig: ReceiversConfig
) : ConditionDeclarer {
    override suspend fun listDeclared(): List<Condition> =
        (uncheckedReceiversConfig as? EnabledReceiversConfig)?.receivers.orEmpty().map { Condition.Receiver(it.id) }
}
