package com.sympauthy.api.mapper

import com.sympauthy.api.exception.LocalizedHttpException
import com.sympauthy.business.claim.manager.ClaimManager
import com.sympauthy.business.claim.manager.ClaimValueValidator
import com.sympauthy.business.claim.manager.CollectedClaimManager
import com.sympauthy.business.claim.model.CollectedClaimUpdate
import com.sympauthy.business.claim.model.EnabledClaim
import com.sympauthy.business.exception.recoverableBusinessExceptionOf
import com.sympauthy.business.invitation.model.LockedClaim
import com.sympauthy.business.invitation.model.ProposedClaim
import com.sympauthy.exception.LocalizedException
import io.micronaut.http.HttpStatus.BAD_REQUEST
import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.util.*

@Singleton
class CollectedClaimUpdateMapper(
    @Inject private val claimManager: ClaimManager,
    @Inject private val claimValueValidator: ClaimValueValidator,
    @Inject private val collectedClaimManager: CollectedClaimManager
) {

    /**
     * The updates the [values] of a payload ask for, one per claim this deployment declares, with each
     * value validated and cleaned by [ClaimValueValidator]. A key naming no claim is ignored.
     *
     * Every value is validated before any of them is refused, and a payload with one or more refused
     * throws `flow.claims.invalid` carrying [LocalizedHttpException.propertyErrors] — the failure of
     * each claim by its id, so the caller is told which values to correct rather than the first.
     *
     * That failure is an `api` one and not a [com.sympauthy.business.exception.BusinessException], so
     * `handleException` never sees it and the interactive flow session survives it: the end-user stays
     * on the step and sends the values again.
     *
     * A claim of [lockedClaims] is asked in the same pass, once its value is validated: a value that is not
     * one value with the locked one, as [CollectedClaimManager.areOneValue] decides, fails under
     * `flow.claims.locked`. A value the lock accepts — that one value, or none — answers no update, since the
     * account holds the invitation's value for that claim rather than the one submitted.
     *
     * A claim of [proposedClaims] the [values] leave out answers an update holding no value: the end-user was
     * shown the proposal and submitted nothing for it, which is the answer a blank value gives. [proposedClaims]
     * holds only the proposals not answered yet, so a claim already answered and left out is left as it is.
     */
    fun toUpdates(
        values: Map<String, Any?>,
        lockedClaims: List<LockedClaim> = emptyList(),
        proposedClaims: List<ProposedClaim> = emptyList()
    ): List<CollectedClaimUpdate> {
        val lockedClaimsByClaim = lockedClaims.associateBy { it.claim }
        val claimUpdates = ArrayList<CollectedClaimUpdate>(values.size)
        val exceptionByClaimMap = mutableMapOf<EnabledClaim, LocalizedException>()

        for ((claimId, value) in values) {
            val claim = claimManager.findByIdOrNull(claimId) ?: continue
            try {
                val validatedAndCleanedValue = claimValueValidator.validateAndCleanValueForClaim(claim, value)
                val lockedClaim = lockedClaimsByClaim[claim]
                if (lockedClaim != null) {
                    checkLockedValue(lockedClaim, validatedAndCleanedValue.orElse(null))
                } else {
                    claimUpdates.add(
                        CollectedClaimUpdate(
                            claim = claim,
                            value = validatedAndCleanedValue
                        )
                    )
                }
            } catch (ex: LocalizedException) {
                exceptionByClaimMap[claim] = ex
            }
        }

        if (exceptionByClaimMap.isNotEmpty()) {
            throw LocalizedHttpException(
                status = BAD_REQUEST,
                recoverable = true,
                detailsId = "flow.claims.invalid",
                descriptionId = "description.flow.claims.invalid",
                propertyErrors = exceptionByClaimMap.mapKeys { (claim, _) -> claim.id }
            )
        }
        proposedClaims.filter { it.claim.id !in values }.forEach {
            claimUpdates.add(CollectedClaimUpdate(claim = it.claim, value = Optional.empty()))
        }
        return claimUpdates
    }

    /**
     * Throw the recoverable `flow.claims.locked` where [value] is a value [lockedClaim] does not hold, as
     * [CollectedClaimManager.areOneValue] compares them. A null [value] is none, which the lock accepts.
     */
    private fun checkLockedValue(lockedClaim: LockedClaim, value: Any?) {
        if (value == null || collectedClaimManager.areOneValue(lockedClaim.claim, value, lockedClaim.value)) return
        throw recoverableBusinessExceptionOf(
            "flow.claims.locked",
            "description.flow.claims.locked",
            "claim" to lockedClaim.claim.id
        )
    }
}
