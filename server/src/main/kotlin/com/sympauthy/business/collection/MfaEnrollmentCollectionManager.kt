package com.sympauthy.business.collection

import com.sympauthy.business.collection.CollectionFieldType.DATE_TIME
import com.sympauthy.business.collection.CollectionFieldType.UUID
import com.sympauthy.business.mfa.MfaMethodType
import com.sympauthy.business.mfa.PasskeyManager
import com.sympauthy.business.mfa.TotpManager
import com.sympauthy.business.user.User
import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.time.LocalDateTime
import java.util.*

/**
 * Manager responsible for reading the multi-factor authentication methods a user has enrolled: their TOTP
 * authenticators and their passkeys, whether or not each method is enabled.
 */
@Singleton
class MfaEnrollmentCollectionManager(
    @Inject private val totpManager: TotpManager,
    @Inject private val passkeyManager: PasskeyManager
) {

    /**
     * An MFA method a user enrolled, of [type]: confirmed at [confirmedDate], which is when a passkey was registered.
     */
    data class EnrolledMfaMethod(
        val id: UUID,
        val type: MfaMethodType,
        val creationDate: LocalDateTime,
        val confirmedDate: LocalDateTime
    )

    /**
     * What this collection accepts, which is what it publishes about itself.
     */
    suspend fun capabilities(): CollectionCapabilities = fields().capabilities

    /**
     * Read the page [pageParams] names of the methods the [user] has enrolled that [criteria] keep.
     */
    suspend fun listConfirmedEnrollments(
        user: User,
        criteria: CollectionCriteria,
        pageParams: PageParams
    ): Page<EnrolledMfaMethod> {
        val totpEnrollments = totpManager.findConfirmedEnrollments(user.id).mapNotNull { enrollment ->
            EnrolledMfaMethod(
                id = enrollment.id,
                type = MfaMethodType.TOTP,
                creationDate = enrollment.creationDate,
                confirmedDate = enrollment.confirmedDate ?: return@mapNotNull null
            )
        }
        val passkeys = passkeyManager.findByUserId(user.id).map { passkey ->
            EnrolledMfaMethod(
                id = passkey.id,
                type = MfaMethodType.PASSKEY,
                creationDate = passkey.creationDate,
                confirmedDate = passkey.creationDate
            )
        }
        return fields().page(
            items = totpEnrollments + passkeys,
            criteria = criteria,
            pageParams = pageParams
        )
    }

    /**
     * The fields this collection offers, ending on the method identifier, which is unique by
     * construction — and which is therefore not one a caller may order by.
     *
     * The collection's own order is the confirmation rather than the enrollment: a method is
     * listed once it is confirmed, so confirming is what appends to the collection, and ordering on
     * the enrollment date would insert one started last week into a page a caller has already
     * walked.
     */
    private suspend fun fields(): CollectionFields<EnrolledMfaMethod> = collectionFields(
        uniqueKey = compareBy(EnrolledMfaMethod::id)
    ) {
        field("id", UUID, key = "fields.mfa_enrollment_id", read = EnrolledMfaMethod::id)
        field("creation_date", DATE_TIME, sortable = true, read = EnrolledMfaMethod::creationDate)
        field("confirmed_date", DATE_TIME, sortable = true, read = EnrolledMfaMethod::confirmedDate)
        defaultSort("confirmed_date")
    }
}
