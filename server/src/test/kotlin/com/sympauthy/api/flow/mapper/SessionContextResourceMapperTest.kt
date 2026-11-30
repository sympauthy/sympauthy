package com.sympauthy.api.flow.mapper

import com.sympauthy.api.flow.resource.ClientReferenceResource
import com.sympauthy.api.flow.resource.SessionContextResource
import com.sympauthy.business.flow.model.InteractiveFlowSession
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
        val session = mockk<InteractiveFlowSession> { every { uiLocales } returns listOf("fr-CA", "fr", "en") }
        val client = ClientReferenceResource(id = "billing-web", displayName = "Billing portal")
        coEvery { clientMapper.toResourceOrNull(session) } returns client

        val resource = mapper.toResource(session)

        assertEquals(client, resource.client)
        assertEquals(listOf("fr-CA", "fr", "en"), resource.uiLocales)
    }

    @Test
    fun `toResource - Leave ui_locales absent where the session was started with none`() = runTest {
        val session = mockk<InteractiveFlowSession> { every { uiLocales } returns emptyList() }
        coEvery { clientMapper.toResourceOrNull(session) } returns null

        val resource = mapper.toResource(session)

        assertNull(resource.client)
        assertNull(resource.uiLocales)
    }

    @Test
    fun `toResource - Answer an empty context where the state resolves to no session`() = runTest {
        assertEquals(SessionContextResource(), mapper.toResource(null))
    }
}
