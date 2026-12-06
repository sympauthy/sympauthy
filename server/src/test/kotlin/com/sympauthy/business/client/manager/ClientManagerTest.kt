package com.sympauthy.business.client.manager

import com.sympauthy.business.client.model.Client
import com.sympauthy.business.client.model.ClientReference
import com.sympauthy.business.collection.model.CollectionFieldValue
import com.sympauthy.business.exception.BusinessException
import com.sympauthy.config.client.ClientsConfig
import com.sympauthy.config.client.EnabledClientsConfig
import io.mockk.every
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith

@ExtendWith(MockKExtension::class)
class ClientManagerTest {

    @Test
    fun `listClients - Return list of clients from config`() = runTest {
        val client1 = mockk<Client>()
        val client2 = mockk<Client>()
        val clientsConfig = EnabledClientsConfig(clients = listOf(client1, client2))
        val uncheckedClientsConfig = flowOf<ClientsConfig>(clientsConfig)

        val clientManager = ClientManager(uncheckedClientsConfig)

        val result = clientManager.listClients()

        assertEquals(2, result.size)
        assertSame(client1, result[0])
        assertSame(client2, result[1])
    }

    @Test
    fun `listClients - Return empty list when config is null`() = runTest {
        val uncheckedClientsConfig = flowOf<ClientsConfig>()

        val clientManager = ClientManager(uncheckedClientsConfig)

        val result = clientManager.listClients()

        assertTrue(result.isEmpty())
    }

    @Test
    fun `findClientByIdOrNull - Return client when found`() = runTest {
        val client1 = mockClient("client1")
        val client2 = mockClient("client2")
        val clientsConfig = EnabledClientsConfig(clients = listOf(client1, client2))
        val uncheckedClientsConfig = flowOf<ClientsConfig>(clientsConfig)

        val clientManager = ClientManager(uncheckedClientsConfig)

        val result = clientManager.findClientByIdOrNull("client2")

        assertSame(client2, result)
    }

    @Test
    fun `findClientByIdOrNull - Return null when client not found`() = runTest {
        val client1 = mockClient("client1")
        val clientsConfig = EnabledClientsConfig(clients = listOf(client1))
        val uncheckedClientsConfig = flowOf<ClientsConfig>(clientsConfig)

        val clientManager = ClientManager(uncheckedClientsConfig)

        val result = clientManager.findClientByIdOrNull("nonexistent")

        assertNull(result)
    }

    @Test
    fun `getClientReference - Name a declared client by the display name the configuration gives it`() = runTest {
        val client = mockClient("billing-web")
        every { client.displayName } returns "Billing portal"
        val clientManager = ClientManager(flowOf<ClientsConfig>(EnabledClientsConfig(clients = listOf(client))))

        val result = clientManager.getClientReference("billing-web")

        assertEquals(ClientReference(id = "billing-web", displayName = "Billing portal"), result)
    }

    @Test
    fun `getClientReference - Name a client the configuration no longer declares by its identifier alone`() =
        runTest {
            val clientManager = ClientManager(flowOf<ClientsConfig>(EnabledClientsConfig(clients = emptyList())))

            val result = clientManager.getClientReference("legacy")

            assertEquals(ClientReference(id = "legacy", displayName = null), result)
        }

    @Test
    fun `getClientReferences - Read no configuration where it is asked for no client`() = runTest {
        val clientManager = ClientManager(flow { error("the configuration should not be read") })

        assertEquals(emptyMap<String, ClientReference>(), clientManager.getClientReferences(emptyList()))
    }

    @Test
    fun `getClientReferences - Name each client, declared with a display name, without one or not at all`() =
        runTest {
            val named = mockClient("billing-web")
            every { named.displayName } returns "Billing portal"
            val unnamed = mockClient("backend")
            every { unnamed.displayName } returns null
            val clientManager = ClientManager(
                flowOf<ClientsConfig>(EnabledClientsConfig(clients = listOf(named, unnamed)))
            )

            val result = clientManager.getClientReferences(listOf("billing-web", "backend", "legacy"))

            assertEquals(
                mapOf(
                    "billing-web" to ClientReference(id = "billing-web", displayName = "Billing portal"),
                    "backend" to ClientReference(id = "backend", displayName = null),
                    "legacy" to ClientReference(id = "legacy", displayName = null)
                ),
                result
            )
        }

    @Test
    fun `getClientFieldValues - Offer every declared client, then each stored one no longer declared, once`() =
        runTest {
            val named = mockClient("billing-web")
            every { named.displayName } returns "Billing portal"
            val unnamed = mockClient("backend")
            every { unnamed.displayName } returns null
            val clientManager = ClientManager(
                flowOf<ClientsConfig>(EnabledClientsConfig(clients = listOf(named, unnamed)))
            )

            val result = clientManager.getClientFieldValues(listOf("legacy", "billing-web", "legacy"))

            assertEquals(
                listOf(
                    CollectionFieldValue("billing-web", "fields.client_id.billing-web", "Billing portal"),
                    CollectionFieldValue("backend", "fields.client_id.backend", "backend"),
                    CollectionFieldValue("legacy", "fields.client_id.legacy", "legacy")
                ),
                result
            )
        }

    @Test
    fun `findClientById - Return client when found`() = runTest {
        val client1 = mockClient("client1")
        val client2 = mockk<Client>()
        val clientsConfig = EnabledClientsConfig(clients = listOf(client1, client2))
        val uncheckedClientsConfig = flowOf<ClientsConfig>(clientsConfig)

        val clientManager = ClientManager(uncheckedClientsConfig)

        val result = clientManager.findClientById("client1")

        assertSame(client1, result)
    }

    @Test
    fun `findClientById - Throw BusinessException when client not found`() = runTest {
        val client1 = mockClient("client1")
        val clientsConfig = EnabledClientsConfig(clients = listOf(client1))
        val uncheckedClientsConfig = flowOf<ClientsConfig>(clientsConfig)

        val clientManager = ClientManager(uncheckedClientsConfig)

        val exception = assertThrows<BusinessException> {
            clientManager.findClientById("nonexistent")
        }

        assertEquals("client.invalid_client_id", exception.detailsId)
    }

    @Test
    fun `authenticateClientOrNull - Return client when clientId and clientSecret match`() = runTest {
        val client1 = mockClient("client1")
        val client2 = mockClient("client2", "secret2")
        val clientsConfig = EnabledClientsConfig(clients = listOf(client1, client2))
        val uncheckedClientsConfig = flowOf<ClientsConfig>(clientsConfig)

        val clientManager = ClientManager(uncheckedClientsConfig)

        val result = clientManager.authenticateClientOrNull("client2", "secret2")

        assertSame(client2, result)
    }

    @Test
    fun `authenticateClientOrNull - Return null when clientId does not exist`() = runTest {
        val client1 = mockClient("client1")
        val clientsConfig = EnabledClientsConfig(clients = listOf(client1))
        val uncheckedClientsConfig = flowOf<ClientsConfig>(clientsConfig)

        val clientManager = ClientManager(uncheckedClientsConfig)

        val result = clientManager.authenticateClientOrNull("nonexistent", "secret1")

        assertNull(result)
    }

    @Test
    fun `authenticateClientOrNull - Return null when clientSecret does not match`() = runTest {
        val client1 = mockClient("client1", "secret1")
        val clientsConfig = EnabledClientsConfig(clients = listOf(client1))
        val uncheckedClientsConfig = flowOf<ClientsConfig>(clientsConfig)

        val clientManager = ClientManager(uncheckedClientsConfig)

        val result = clientManager.authenticateClientOrNull("client1", "wrongsecret")

        assertNull(result)
    }

    private fun mockClient(id: String): Client = mockk {
        every { this@mockk.id } returns id
    }

    /** A client whose secret is compared, which only happens once its id has matched. */
    private fun mockClient(id: String, secret: String): Client = mockClient(id).also {
        every { it.secret } returns secret
    }
}
