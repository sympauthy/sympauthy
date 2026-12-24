package com.sympauthy.business.flow

import com.sympauthy.business.validationcode.ValidationCodeMedia
import java.util.UUID

/**
 * The abstract, transport-agnostic page an interactive flow session must present next: the page of the
 * [InteractiveFlowStep] currently driving it, or where the session ends.
 *
 * A page is produced by the step's handler purely from the session state; it never carries a URI. Mapping a page to
 * a concrete redirect URL — or to another transport later — happens at the API boundary, so the business engine
 * stays free of any transport concern.
 */
sealed interface InteractiveFlowStepPage {
    /**
     * The end-user must authenticate (sign in) to identify itself — as the account [userId] names where it is
     * not null, offered only that account's own methods, and as any account otherwise.
     *
     * [signUpAllowed] and [passwordResetAllowed] say whether the step presenting the page lets the end-user
     * leave it to sign up or to reset a password. Whether the page then offers either also depends on the
     * client and the flow, which the API boundary reads.
     */
    data class SignIn(
        val userId: UUID?,
        val signUpAllowed: Boolean,
        val passwordResetAllowed: Boolean
    ) : InteractiveFlowStepPage

    /**
     * The end-user must register (sign up) a new account.
     */
    data object SignUp : InteractiveFlowStepPage

    /**
     * The end-user must explicitly approve (confirm) an action a client initiated on their behalf before the
     * flow proceeds. The confirmation page describes the action and the initiating party from the session's
     * attached confirm record.
     */
    data object Confirm : InteractiveFlowStepPage

    /**
     * The end-user must consent to the consentable [scopes] an authorization asks for, as their identifiers, which the
     * page translates. Accepting consents to every one of them; declining is leaving the flow.
     */
    data class Consent(val scopes: List<String>) : InteractiveFlowStepPage

    /**
     * The end-user must authorize with the specific third-party identity provider [providerId] — used to link
     * that provider to the session's fixed user. Unlike [SignIn], which presents a choice of methods, this
     * drives the browser straight to the target provider's authorization endpoint.
     */
    data class AuthorizeProvider(val providerId: String) : InteractiveFlowStepPage

    /**
     * The end-user must choose which multi-factor authentication method to enroll (and may skip when the
     * enrollment is optional). The selection page auto-redirects to the method's enrollment step when there is
     * a single method to enroll and no skip is offered.
     */
    data object MfaSelectionForEnrollment : InteractiveFlowStepPage

    /**
     * The end-user must choose which enrolled multi-factor authentication method to challenge. The selection
     * page auto-redirects to the method's challenge step when a single method is enrolled.
     */
    data object MfaSelectionForChallenge : InteractiveFlowStepPage

    /**
     * The end-user must enroll a TOTP authenticator.
     */
    data object MfaTotpEnroll : InteractiveFlowStepPage

    /**
     * The end-user must complete a TOTP challenge.
     */
    data object MfaTotpChallenge : InteractiveFlowStepPage

    /**
     * The end-user must enroll a passkey.
     */
    data object MfaPasskeyEnroll : InteractiveFlowStepPage

    /**
     * The end-user must answer the challenge of their second factor with a passkey.
     */
    data object MfaPasskeyChallenge : InteractiveFlowStepPage

    /**
     * The end-user must provide the claims required to continue the flow.
     */
    data object CollectClaims : InteractiveFlowStepPage

    /**
     * The end-user must validate a claim through the given [media], or through any available media if
     * [media] is null.
     */
    data class ValidateClaims(val media: ValidationCodeMedia?) : InteractiveFlowStepPage

    /**
     * The end-user must type the identifier of the account whose password they forgot.
     */
    data object ResetPassword : InteractiveFlowStepPage

    /**
     * The end-user must enter the code sent to reset the password of whichever account holds the identifier
     * they typed. The page is the same whether or not an account does, and whether or not a code went to it.
     */
    data object ResetPasswordValidate : InteractiveFlowStepPage

    /**
     * The end-user, whose account a reset code proved, must choose its new password.
     */
    data object ResetPasswordChoose : InteractiveFlowStepPage

    /**
     * The flow has failed; the end-user must be presented with the error.
     */
    data object Error : InteractiveFlowStepPage

    /**
     * Terminal step: the flow has completed and the end-user must be handed back to the flow's initiator.
     */
    data object Complete : InteractiveFlowStepPage

    /**
     * Terminal step: the flow has already completed, its initiator hands the end-user back once, and that
     * hand-off went to the request that completed it. The end-user must be told the flow is over, which
     * [interactiveFlowSessionAlreadyCompletedExceptionOf] names.
     */
    data object AlreadyCompleted : InteractiveFlowStepPage

    /**
     * Terminal step: the end-user cancelled the flow and must be handed back to the flow's initiator on the
     * cancellation redirect (e.g. the OAuth2 `error=access_denied` response, or a caller-provided cancel URL).
     */
    data object Cancel : InteractiveFlowStepPage
}

/**
 * The sign-in any account may go through, from which the end-user may sign up or reset a password.
 *
 * Declared outside [InteractiveFlowStepPage.SignIn] rather than on a companion, so that
 * `InteractiveFlowStepPage.SignIn` names the type alone: a page compared to it does not compile, where it would
 * otherwise never match.
 */
val SIGN_IN_ANY_ACCOUNT = InteractiveFlowStepPage.SignIn(
    userId = null,
    signUpAllowed = true,
    passwordResetAllowed = true
)
