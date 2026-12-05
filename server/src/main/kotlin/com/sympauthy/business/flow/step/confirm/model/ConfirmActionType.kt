package com.sympauthy.business.flow.step.confirm.model

import com.sympauthy.business.flow.model.InteractiveFlowStep

/**
 * The machine-readable action an [InteractiveFlowStep.CONFIRM] gate asks the end-user to approve.
 *
 * Exposed to the custom confirmation UI (via the confirm flow controller) so it can render the localized copy
 * describing what the end-user is about to approve. Stored on the session's attached confirm record
 * ([InteractiveFlowSessionStepConfirm]).
 */
enum class ConfirmActionType {
    /**
     * The end-user is asked to approve enrolling a multi-factor authentication method, initiated on their
     * behalf through a standalone MFA-enrollment endpoint by a client or by an administrator.
     */
    ENROLL_MFA,

    /**
     * The end-user is asked to approve linking a third-party identity provider to their account, initiated on
     * their behalf through a client or admin provider-link endpoint. They will be asked to re-authenticate
     * before the link is created.
     */
    LINK_PROVIDER
}
