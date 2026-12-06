package com.sympauthy.mail.manager

import com.sympauthy.business.user.model.User
import com.sympauthy.business.validationcode.manager.ValidationCodeMediaSender
import com.sympauthy.business.validationcode.model.ValidationCode
import com.sympauthy.business.validationcode.model.ValidationCodeMedia.EMAIL
import com.sympauthy.config.features.FeaturesConfig
import com.sympauthy.config.features.orThrow
import com.sympauthy.mail.model.Mail
import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.time.Duration
import java.time.LocalDateTime
import java.util.*

/**
 * Components in charge of sending the validation code to the user by email.
 */
@Singleton
class ValidationCodeMailSender(
    @Inject private val mailQueue: MailQueue,
    @Inject private val uncheckedFeaturesConfig: FeaturesConfig
) : ValidationCodeMediaSender {

    override val media = EMAIL

    override val enabled: Boolean
        get() {
            return mailQueue.enabled && uncheckedFeaturesConfig.orThrow().emailValidation
        }

    override suspend fun sendValidationCode(
        user: User,
        validationCode: ValidationCode
    ) {
        require(validationCode.media == media) {
            "${this::class.simpleName} requires a code sent through $media."
        }

        mailQueue.send(
            mail = Mail.CLAIM_VALIDATION,
            locale = Locale.US,
            receiver = validationCode.recipient,
            parameters = mapOf("code" to validationCode.code),
            maxAge = Duration.between(LocalDateTime.now(), validationCode.expirationDate)
        )
    }
}
