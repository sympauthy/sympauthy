package com.sympauthy.api.admin.audience

import com.sympauthy.api.admin.AdminCollectionCapabilitiesResourceMapper
import com.sympauthy.api.collectionRequest
import com.sympauthy.api.defaultPaginationUtil
import com.sympauthy.api.exception.LocalizedHttpException
import com.sympauthy.api.noCapabilities
import com.sympauthy.business.audience.Audience
import com.sympauthy.business.audience.FirstPartyConsent
import com.sympauthy.business.collection.AudienceCollectionManager
import com.sympauthy.business.collection.AudienceCollectionManager.AudienceWithClientCount
import com.sympauthy.business.collection.Page
import com.sympauthy.business.collection.PageParams
import io.micronaut.http.HttpStatus
import io.mockk.coEvery
import io.mockk.every
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith

@ExtendWith(MockKExtension::class)
class AdminAudienceControllerTest {

    @MockK
    lateinit var audienceCollectionManager: AudienceCollectionManager

    @MockK
    lateinit var audienceMapper: AdminAudienceResourceMapper

    @MockK
    lateinit var capabilitiesMapper: AdminCollectionCapabilitiesResourceMapper

    @Suppress("unused")
    private val paginationUtil = defaultPaginationUtil()

    @InjectMockKs
    lateinit var controller: AdminAudienceController

    private fun audience(id: String) = Audience(
        id = id,
        tokenAudience = id,
        firstPartyConsent = FirstPartyConsent.AUTOMATIC
    )

    private fun mockResource(audienceId: String) = AdminAudienceResource(
        audienceId = audienceId,
        tokenAudience = audienceId,
        signUpEnabled = true,
        invitationEnabled = false,
        firstPartyConsent = "automatic",
        clientsCount = 0
    )

    @Test
    fun `listAudiences - Map every audience the page holds, with the count it carries`() = runTest {
        val admin = audience("admin")
        val resource = mockResource("admin")

        coEvery { audienceCollectionManager.capabilities() } returns noCapabilities()
        coEvery { audienceCollectionManager.listAudiences(any(), PageParams(0, 20)) } returns Page(
            items = listOf(AudienceWithClientCount(admin, 4)),
            page = 3,
            size = 7,
            total = 42
        )
        every { audienceMapper.toResource(admin, 4) } returns resource

        val result = controller.listAudiences(collectionRequest(), null, null, null, null)

        assertSame(resource, result.audiences.single())
        assertEquals(3, result.page)
        assertEquals(7, result.size)
        assertEquals(42, result.total)
    }

    @Test
    fun `getAudience - Map the audience with the count it came with`() = runTest {
        val admin = audience("admin")
        val resource = mockResource("admin")

        coEvery { audienceCollectionManager.findAudienceByIdOrNull("admin") } returns AudienceWithClientCount(admin, 4)
        every { audienceMapper.toResource(admin, 4) } returns resource

        val result = controller.getAudience("admin")

        assertSame(resource, result)
    }

    @Test
    fun `getAudience - Throw 404 when no audience matches`() = runTest {
        coEvery { audienceCollectionManager.findAudienceByIdOrNull("unknown") } returns null

        val exception = assertThrows<LocalizedHttpException> {
            controller.getAudience("unknown")
        }

        assertEquals(HttpStatus.NOT_FOUND, exception.status)
    }
}
