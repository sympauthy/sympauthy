package com.sympauthy.api.flow

import com.sympauthy.business.flow.InteractiveFlowSession
import io.mockk.coEvery
import io.mockk.every
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith

@ExtendWith(MockKExtension::class)
class SessionContextResourceMapperTest {

    @MockK
    lateinit var clientMapper: ClientReferenceResourceMapper

    @InjectMockKs
    lateinit var mapper: SessionContextResourceMapper

    @Test
    fun `toResource - Name the client and the ui_locales the session was started with`() = runTest {
        val session = mockk<InteractiveFlowSession> {
            every { uiLocales } returns listOf("fr-CA", "fr", "en")
            every { passkeyUsable } returns null
        }
        val client = ClientReferenceResource(id = "billing-web", displayName = "Billing portal")
        coEvery { clientMapper.toResourceOrNull(session) } returns client

        val resource = mapper.toResource(session)

        assertEquals(client, resource.client)
        assertEquals(listOf("fr-CA", "fr", "en"), resource.uiLocales)
    }

    @Test
    fun `toResource - Leave ui_locales absent where the session was started with none`() = runTest {
        val session = mockk<InteractiveFlowSession> {
            every { uiLocales } returns emptyList()
            every { passkeyUsable } returns null
        }
        coEvery { clientMapper.toResourceOrNull(session) } returns null

        val resource = mapper.toResource(session)

        assertNull(resource.client)
        assertNull(resource.uiLocales)
        assertNull(resource.passkey)
    }

    @Test
    fun `toResource - Carry what the pages last said of their browser using a passkey`() = runTest {
        val session = mockk<InteractiveFlowSession> {
            every { uiLocales } returns emptyList()
            every { passkeyUsable } returns false
        }
        coEvery { clientMapper.toResourceOrNull(session) } returns null

        assertEquals(false, mapper.toResource(session).passkey)
    }

    @Test
    fun `toResource - Answer an empty context where the state resolves to no session`() = runTest {
        assertEquals(SessionContextResource(), mapper.toResource(null))
    }
}
