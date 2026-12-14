package com.sympauthy.business.flow.mfa

import com.sympauthy.business.exception.businessExceptionOf
import com.sympauthy.business.flow.InteractiveFlowStepPage
import com.sympauthy.business.mfa.MfaMethodType

/**
 * The outcome of routing an MFA method-selection step (enrollment or challenge): a single method the end-user is
 * auto-redirected to, a choice of methods to render (optionally with a skip), or, for an enrollment, a choice passed
 * over.
 */
sealed class MfaRoutingResult

/**
 * There is no real choice to make; the UI must follow [page] without rendering a selection screen.
 */
data class MfaAutoRedirect(val page: InteractiveFlowStepPage) : MfaRoutingResult()

/**
 * There is nothing the browser can use to choose, and the choice may be skipped: it is passed over as a skip of it
 * would be, and the UI renders no selection screen.
 */
data object MfaPassOver : MfaRoutingResult()

/**
 * The UI must render a selection screen listing [methods]; [skippable] indicates whether a skip is offered.
 */
data class MfaMethodSelection(
    val methods: List<AvailableMfaMethod>,
    val skippable: Boolean
) : MfaRoutingResult()

/**
 * One MFA method the end-user may pick, of [type], and the [page] it leads to.
 */
data class AvailableMfaMethod(val type: MfaMethodType, val page: InteractiveFlowStepPage)

/**
 * The failure of a choice of methods with nothing in it the browser of the session can use, where the account holds a
 * method or must enroll one: its only second factor is a passkey, and the pages said their browser cannot use one.
 */
fun mfaNoMethodForBrowserExceptionOf() = businessExceptionOf(
    "flow.mfa.no_method_for_browser",
    "description.flow.mfa.no_method_for_browser"
)
