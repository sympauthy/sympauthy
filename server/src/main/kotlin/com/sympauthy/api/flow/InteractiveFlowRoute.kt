package com.sympauthy.api.flow

import com.sympauthy.business.flow.InteractiveFlow
import com.sympauthy.business.flow.InteractiveFlowCurrentStep
import com.sympauthy.business.flow.InteractiveFlowStep
import com.sympauthy.business.flow.InteractiveFlowStepPage
import com.sympauthy.business.flow.InteractiveFlowType
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.establishingStepOrNull
import com.sympauthy.business.mfa.MfaMethodType

/**
 * A route of the flow surface that answers a step: a page's `GET` and the actions submitted from it, the resend a
 * page offers, the skip of an enrollment, or the authorization with a provider.
 *
 * A route answers a running session only where the step the session stands on is one it serves, which
 * [servedOn] lists; everywhere else it applies nothing and sends the end-user to that step — see
 * `docs/design/interactive-flow.md`.
 */
enum class InteractiveFlowRoute {
    /** The sign-in page's `GET`, and its `POST`s signing in with a password and with a passkey. */
    SIGN_IN,

    /** The sign-up page's `GET` and its `POST` creating an account. */
    SIGN_UP,

    /** The route sending the browser to a provider's authorization page, whatever the provider. */
    PROVIDER_AUTHORIZE,

    /** The reset's identifier page: its `GET` and its `POST` asking for a code. */
    PASSWORD_RESET,

    /** The reset's code page: its `GET`, its `POST` proving the code, and the resend of the code. */
    PASSWORD_RESET_VALIDATION,

    /** The reset's new password page: its `GET` and its `POST` choosing the new password. */
    PASSWORD_RESET_CHOICE,

    /** The confirmation page: its `GET` and its `POST` approving the action. */
    CONFIRM,

    /** The choice of a method to enroll, and the skip of an optional enrollment. */
    MFA_ENROLLMENT,

    /** The TOTP enrollment page: its `GET` handing out the secret and its `POST` confirming it. */
    TOTP_ENROLLMENT,

    /** The passkey enrollment page: its `GET` handing out what creates a passkey and its `POST` registering it. */
    PASSKEY_ENROLLMENT,

    /** The choice of a method to challenge. */
    MFA_CHALLENGE,

    /** The TOTP challenge page: its `GET` and its `POST` answering the challenge. */
    TOTP_CHALLENGE,

    /** The passkey challenge page: its `GET` handing out what asks for a passkey and its `POST` answering with one. */
    PASSKEY_CHALLENGE,

    /** The claims page: its `GET` and its `POST` collecting the claims. */
    CLAIMS,

    /** The claim validation pages of every medium, their `POST` validating a code, and the resend of a code. */
    CLAIMS_VALIDATION;

    companion object {

        /**
         * The routes answering [session] while it stands on [current], within the configured [flow]: the route
         * the configured flow sends the end-user to for that step, and the routes served beside it. A method's route
         * is served beside a choice of methods only where the method is among [usableMethodTypes], the methods enabled
         * that the browser of [session] can use, which is read only on such a choice.
         *
         * Each route served beside a step is one a page links the end-user to while the session stands on it,
         * still to be settled. The list is written once here, by the step the session stands on, so a step added
         * to [InteractiveFlowStep] fails to compile until it says which routes answer it; the table it mirrors is
         * `docs/design/interactive-flow.md`'s.
         */
        fun servedOn(
            current: InteractiveFlowCurrentStep,
            session: OnGoingInteractiveFlowSession,
            flow: InteractiveFlow,
            usableMethodTypes: () -> Collection<MfaMethodType>
        ): Set<InteractiveFlowRoute> = when (current.step) {
            // A re-authentication presents the sign-in page too, naming the account to prove and letting the
            // end-user leave it for neither the sign-up nor the reset.
            InteractiveFlowStep.SIGN_IN, InteractiveFlowStep.REAUTHENTICATION -> {
                val signIn = current.page as? InteractiveFlowStepPage.SignIn
                setOfNotNull(
                    SIGN_IN,
                    SIGN_UP.takeIf { signIn?.signUpAllowed == true },
                    PASSWORD_RESET.takeIf { signIn?.passwordResetAllowed == true },
                    PROVIDER_AUTHORIZE
                )
            }

            // The sign-up a session stands on is an invitation's, and a reset would give the session the existing
            // account it proves, on which the invitation would then be consumed.
            InteractiveFlowStep.SIGN_UP -> setOfNotNull(
                SIGN_UP,
                SIGN_IN.takeIf { flow.signUpStepUri == flow.signInUri },
                PROVIDER_AUTHORIZE
            )

            InteractiveFlowStep.PASSWORD_RESET -> setOf(PASSWORD_RESET)
            // The reset stands in front of the step establishing the account, and the sign-in a code page leads
            // back to is served only where that step is.
            InteractiveFlowStep.PASSWORD_RESET_VALIDATION -> setOfNotNull(
                PASSWORD_RESET_VALIDATION,
                SIGN_IN.takeIf { signInServesEstablishingStep(session, flow) },
                SIGN_UP,
                PASSWORD_RESET,
                PROVIDER_AUTHORIZE
            )

            InteractiveFlowStep.PASSWORD_RESET_CHOICE -> setOf(PASSWORD_RESET_CHOICE)
            InteractiveFlowStep.CONFIRM -> setOf(CONFIRM)
            // A method already enrolled in the session is not offered again by the second choice, and a passkey is not
            // offered by an enrollment a client or an administrator started. A method turned off, or one the browser
            // cannot use, is offered by neither choice, even to an account still holding it.
            InteractiveFlowStep.MFA_ENROLLMENT -> {
                val usable = usableMethodTypes()
                setOfNotNull(
                    MFA_ENROLLMENT,
                    TOTP_ENROLLMENT.takeIf {
                        MfaMethodType.TOTP in usable && InteractiveFlowStep.TOTP_ENROLLMENT !in session.steps
                    },
                    PASSKEY_ENROLLMENT.takeIf {
                        MfaMethodType.PASSKEY in usable &&
                            InteractiveFlowStep.PASSKEY_ENROLLMENT !in session.steps &&
                            session.flowType != InteractiveFlowType.MFA_ENROLLMENT
                    }
                )
            }
            InteractiveFlowStep.TOTP_ENROLLMENT -> setOf(TOTP_ENROLLMENT)
            InteractiveFlowStep.PASSKEY_ENROLLMENT -> setOf(PASSKEY_ENROLLMENT)
            InteractiveFlowStep.MFA_CHALLENGE -> {
                val usable = usableMethodTypes()
                setOfNotNull(
                    MFA_CHALLENGE,
                    TOTP_CHALLENGE.takeIf { MfaMethodType.TOTP in usable },
                    PASSKEY_CHALLENGE.takeIf { MfaMethodType.PASSKEY in usable }
                )
            }
            InteractiveFlowStep.TOTP_CHALLENGE -> setOf(TOTP_CHALLENGE)
            InteractiveFlowStep.PASSKEY_CHALLENGE -> setOf(PASSKEY_CHALLENGE)
            InteractiveFlowStep.CLAIMS -> setOf(CLAIMS)
            InteractiveFlowStep.CLAIMS_VALIDATION -> setOf(CLAIMS_VALIDATION, CLAIMS)
            InteractiveFlowStep.LINK_PROVIDER -> setOf(PROVIDER_AUTHORIZE)
        }

        /**
         * Whether the sign-in page serves the step [session] carries to establish its account: the sign-in, or the
         * sign-up where the configured [flow] declares no sign-up page.
         */
        private fun signInServesEstablishingStep(
            session: OnGoingInteractiveFlowSession,
            flow: InteractiveFlow
        ): Boolean = when (session.establishingStepOrNull) {
            InteractiveFlowStep.SIGN_IN -> true
            InteractiveFlowStep.SIGN_UP -> flow.signUpStepUri == flow.signInUri
            else -> false
        }
    }
}
