package com.sympauthy.business.receiver

import com.sympauthy.config.receiver.DisabledReceiversConfig
import com.sympauthy.config.receiver.EnabledReceiversConfig
import com.sympauthy.platform.health.Condition
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.net.URI

class ReceiverConditionDeclarerTest {

    @Test
    fun `listDeclared - Lists every receiver the configuration declares`() = runTest {
        val receiver = Receiver(
            id = "backend",
            authorization = ReceiverAuthorization(
                url = URI.create("https://backend.example.com/authorization"),
                secret = "a-shared-secret"
            )
        )
        val declarer = ReceiverConditionDeclarer(EnabledReceiversConfig(listOf(receiver)))

        assertEquals(listOf(Condition.Receiver("backend")), declarer.listDeclared())
    }

    @Test
    fun `listDeclared - Lists none where the receivers configuration is invalid`() = runTest {
        val declarer = ReceiverConditionDeclarer(DisabledReceiversConfig(emptyList()))

        assertEquals(emptyList<Condition>(), declarer.listDeclared())
    }
}
