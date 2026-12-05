package com.sympauthy.api.flow.util

/**
 * The `401` of a flow operation reading the `state` from the query string, which is how
 * `StateAuthenticationFetcher` reads it on a `GET`.
 *
 * The constants of this file are what the published specification says about the flow surface, on every
 * operation or resource of it the sentence is true of. A flow operation resolving an interactive flow
 * session goes through `InteractiveAuthFlowSessionControllerUtil`, so its refusals of the `state` and what
 * becomes of a failure the end-user cannot correct are that helper's, and written once here rather than per
 * controller.
 */
const val FLOW_QUERY_STATE_UNAUTHORIZED_DESCRIPTION =
    "- `unauthorized`: the request carries no `state` query parameter, or an empty one."

/**
 * The `401` of a flow operation reading the `state` from the `Authorization` header, which is how
 * `StateAuthenticationFetcher` reads it on a `POST`.
 */
const val FLOW_HEADER_STATE_UNAUTHORIZED_DESCRIPTION =
    "- `unauthorized`: the request carries no `Authorization: State <state>` header."

/**
 * The lines of the `400` every flow operation resolving an interactive flow session answers with when its
 * `state` resolves to none. `missing_state` is left out: an operation gated by the `state` answers `401`
 * before it is read.
 */
const val FLOW_STATE_BAD_REQUEST_DESCRIPTION =
    "- `auth.interactive_flow_session.validate.wrong_signature`: the `state` is malformed or was not " +
        "signed by this server.\n" +
        "- `auth.interactive_flow_session.validate.missing_session`: the interactive flow session the " +
        "`state` names has expired and been deleted."

/**
 * The line a flow operation appends to [FLOW_STATE_BAD_REQUEST_DESCRIPTION] when it answers with a body of
 * its own rather than a redirect, and so refuses a session that is over instead of sending the browser where
 * the session stands.
 */
const val FLOW_ONGOING_SESSION_BAD_REQUEST_DESCRIPTION =
    "\n- `ctrl.flow.not_ongoing`: the interactive flow session has already completed, failed or been " +
        "cancelled."

/**
 * The lines such an operation appends instead when it also needs the session's user, and so refuses a
 * session that holds none as well.
 */
const val FLOW_SIGNED_IN_SESSION_BAD_REQUEST_DESCRIPTION = FLOW_ONGOING_SESSION_BAD_REQUEST_DESCRIPTION +
    "\n- `auth.interactive_flow_session.user.missing`: the interactive flow session holds no user, or that " +
    "user no longer exists."

/**
 * What becomes of a failure the end-user cannot correct, on a flow operation answering with a
 * `redirect_url`.
 */
const val FLOW_FAILURE_DESCRIPTION = "A failure the end-user cannot correct fails the interactive flow " +
    "session, and `redirect_url` then leads to the error page."

/**
 * What becomes of a failure the end-user cannot correct, on a flow operation answering with a redirect.
 */
const val FLOW_FAILURE_SEE_OTHER_DESCRIPTION = "A failure the end-user cannot correct fails the interactive " +
    "flow session and redirects the browser to the error page."

/**
 * What a step's `GET` answers where the interactive flow session stands on a step it is not served on.
 */
const val FLOW_OFF_STEP_GET_DESCRIPTION = "When the interactive flow session stands on another step, from which " +
    "this one is not reached, the response carries only the `redirect_url` of the step it stands on."

/**
 * What a flow operation applying an action answers where the interactive flow session stands on a step it is not
 * served on.
 */
const val FLOW_OFF_STEP_ACTION_DESCRIPTION = "When the interactive flow session stands on another step, from " +
    "which this action is not taken, nothing is applied and `redirect_url` leads to the step it stands on."

/**
 * What a flow operation the browser navigates to answers where the interactive flow session stands on a step it
 * is not served on.
 */
const val FLOW_OFF_STEP_SEE_OTHER_DESCRIPTION = "When the interactive flow session stands on another step, from " +
    "which this is not reached, nothing is done and the browser is redirected to the step it stands on."

/**
 * The success response of a flow operation answering with nothing but a `redirect_url`.
 */
const val FLOW_REDIRECT_RESPONSE_DESCRIPTION = "The `redirect_url` to send the browser to next."

/**
 * The `303` of a flow operation that redirects the browser to wherever the interactive flow session
 * continues.
 */
const val FLOW_SEE_OTHER_DESCRIPTION = "Redirects the browser to the next step of the flow, to its error " +
    "page, or, once the interactive flow session has ended, to the URL it returns the end-user to."

/**
 * The `redirect_url` of a response that always carries one.
 */
const val FLOW_REDIRECT_URL_DESCRIPTION = "URL to send the browser to next: a step of the flow, its error " +
    "page, or, once the interactive flow session has ended, the URL it returns the end-user to."

/**
 * The `redirect_url` a step's response carries in place of the step. Each step appends when it is absent.
 */
const val STEP_REDIRECT_URL_DESCRIPTION = "URL to send the browser to instead of rendering this step: " +
    "another step of the flow, its error page, or, once the interactive flow session has ended, the URL it " +
    "returns the end-user to."

/**
 * The `cancel_url` a step's response offers the end-user to leave the flow by. A step that may carry a
 * `redirect_url` instead appends that it is absent then too.
 */
const val STEP_CANCEL_URL_DESCRIPTION = "URL leaving the flow, for the page to navigate to when the end-user " +
    "asks to leave, and never to offer as a link: loading it ends the interactive flow session as cancelled " +
    "where it is still running, and sends the browser back to whoever started it, so a browser loading a " +
    "link's target for a preview would end it too. Absent when there is nowhere to send it back to: an " +
    "authorization request whose client or `redirect_uri` was refused, or that has already completed."

/**
 * The `back_url` a step's response offers the end-user to go back to the step before by. A step that may carry a
 * `redirect_url` instead appends that it is absent then too.
 */
const val STEP_BACK_URL_DESCRIPTION = "URL taking the end-user back to the step before, for the page to send a " +
    "`POST` to, with the `state` as every flow `POST` sends it, when the end-user asks to go back, and never to " +
    "offer as a link. The step before is shown with what the end-user did there undone; from a page reached by a " +
    "link from the step the session stands on, such as an MFA method from the choice of method, it is that step. " +
    "Absent when there is no step to go back to: the first step of the interactive flow session, a sign-in or a " +
    "password reset reached by a link from the page before, or a step after a change to the user, such as an MFA " +
    "method enrolled or a provider linked."

/**
 * What a step's response says of the URLs it holds.
 */
const val STEP_URL_STATE_DESCRIPTION = "Every URL it holds that leads back into the flow already carries " +
    "the `state` query parameter."

/**
 * The `code_length` a step the end-user enters a validation code on carries. Each step appends that it is absent
 * beside `redirect_url`.
 */
const val STEP_CODE_LENGTH_DESCRIPTION = "Number of digits of the code the end-user enters, as " +
    "`advanced.validation-code.length` configures it. A code sent before the configuration changed keeps the " +
    "length it was sent with."

/**
 * The `hint` a claim the flow asks the end-user for carries.
 */
const val CLAIM_HINT_DESCRIPTION = "Text to show the end-user under the claim, saying what is asked for where " +
    "its name cannot, in the language the request asks for. Absent when no hint is defined for the claim."
