package com.sympauthy.business.validationcode.manager

import com.sympauthy.business.validationcode.model.ValidationCode
import com.sympauthy.business.validationcode.model.ValidationCodeMedia.EMAIL
import com.sympauthy.business.validationcode.model.ValidationCodeReason.EMAIL_CLAIM
import com.sympauthy.platform.mail.Mail
import com.sympauthy.platform.mail.MailQueue
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import java.time.LocalDateTime

class ValidationCodeMailSenderTest {

    private val mailQueue = mockk<MailQueue>()

    private val sender = ValidationCodeMailSender(mailQueue, mockk())

    @Test
    fun `sendValidationCode - Sends the claim validation mail to the code's recipient`() = runTest {
        val code = mockk<ValidationCode> {
            every { this@mockk.code } returns "123456"
            every { media } returns EMAIL
            every { recipient } returns "person@example.com"
            every { reasons } returns listOf(EMAIL_CLAIM)
            every { expirationDate } returns LocalDateTime.now().plusMinutes(5)
        }
        coEvery { mailQueue.send(any(), any(), any(), any(), any()) } returns Unit

        sender.sendValidationCode(mockk(), code)

        coVerify {
            mailQueue.send(
                mail = Mail.CLAIM_VALIDATION,
                locale = any(),
                receiver = "person@example.com",
                parameters = mapOf("code" to "123456"),
                maxAge = any()
            )
        }
    }
}
