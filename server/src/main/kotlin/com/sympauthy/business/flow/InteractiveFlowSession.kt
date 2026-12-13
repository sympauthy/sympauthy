package com.sympauthy.business.flow

import com.sympauthy.business.Expirable
import com.sympauthy.business.exception.businessExceptionOf
import com.sympauthy.business.flow.provider.InteractiveFlowSessionProvider
import com.sympauthy.business.flow.step.confirm.InteractiveFlowSessionStepConfirm
import com.sympauthy.business.flow.type.oauth2authorize.InteractiveFlowSessionTypeOAuth2Authorize
import com.sympauthy.platform.telemetry.SpanReference
import java.time.LocalDateTime
import java.util.*

/**
 * Hold the flow-generic state of an end-user's journey through an interactive flow. Concern-specific state lives in its
 * own record attached by [id] and fetched via the matching manager, never here — such as
 * [InteractiveFlowSessionTypeOAuth2Authorize] and [InteractiveFlowSessionProvider]. See
 * `docs/design/interactive-flow.md`.
 */
sealed class InteractiveFlowSession(
    /**
     * An uniq identifier for the session.
     */
    val id: UUID,

    /**
     * The ordered list of steps this session serves, which the engine drives in order and which grows
     * while the session runs; every one must resolve before the session completes. See
     * `docs/design/interactive-flow.md`.
     */
    val steps: List<InteractiveFlowStep>,

    /**
     * The type of flow this session runs, which owns its terminal handoff.
     *
     * Set once when the session is created — the starter names the type it creates the session for — and
     * never updated; see `docs/design/interactive-flow.md`.
     */
    val flowType: InteractiveFlowType,

    /**
     * The identifier of the client that initiated the session, or null where an administrator initiated it
     * and where the flow has no client at all.
     *
     * Set once when the session is created, in the same transaction as the attached record it duplicates
     * ([InteractiveFlowSessionTypeOAuth2Authorize] for an authorization, [InteractiveFlowSessionStepConfirm] for a
     * gated one), and never updated; see `docs/design/interactive-flow.md`.
     *
     * It names a client this deployment configured at the moment the session started. Configuration is not a
     * table, so a session may outlive the client it names.
     */
    val initiatingClientId: String?,

    /**
     * The languages the end-user prefers the pages of the session to be shown in, most preferred first: the
     * well-formed BCP47 tags of the `ui_locales` the request starting it carried, each as the client wrote it.
     * Empty where that request carried none, or was not one that carries them.
     *
     * Set once when the session is created and never updated. The pages choose among them and the server picks
     * nothing from them itself; see `docs/design/interactive-flow.md`.
     */
    val uiLocales: List<String>,

    /**
     * The identifier of the configured interactive flow serving the pages of the session, whatever flow it runs.
     * null for non-interactive flows.
     */
    val flowId: String?,

    override val expirationDate: LocalDateTime,

    /**
     * The span of the request that started the session, which every later request acting on it links to. Null
     * where that request was not traced, and set once when the session is created.
     */
    val startedBy: SpanReference?,

    /**
     * Whether the browser the pages of the session run in can use a passkey, as the pages last said it, or null where
     * they said nothing. Written whatever step the session stands on, and read by every step that offers a passkey;
     * see `docs/design/passkeys.md`.
     */
    val passkeyUsable: Boolean?
) : Expirable {
    /**
     * Where and how the end-user is handed back to whoever started the session, whatever way it ends. Set once
     * when the session is created, and null where the start request named nowhere this server may send the
     * end-user back to, so such a session is left only through its error page. A completed and a cancelled
     * session always carry one. See `docs/design/interactive-flow.md`.
     */
    abstract val handBack: InteractiveFlowHandBack?
}

/**
 * Represents an interactive flow session that is ongoing.
 */
class OnGoingInteractiveFlowSession(
    id: UUID,
    steps: List<InteractiveFlowStep>,
    flowType: InteractiveFlowType,
    initiatingClientId: String?,
    uiLocales: List<String>,
    flowId: String?,
    expirationDate: LocalDateTime,
    startedBy: SpanReference?,
    passkeyUsable: Boolean?,
    override val handBack: InteractiveFlowHandBack?,

    /**
     * When the user initiated the session.
     */
    val sessionDate: LocalDateTime,

    /**
     * Optimistic-concurrency version of the underlying row, as it was last read. Every guarded
     * lifecycle mutation is a compare-and-swap against this value and returns a session carrying the
     * incremented version; see `docs/design/interactive-flow.md`.
     *
     * Defaults to 0 (a freshly-created row) purely for construction ergonomics; the mapper always
     * supplies the persisted value read from the database.
     */
    val version: Long = 0,

    /**
     * The identifier of the user that has been authenticated during this session.
     * Null until the user has been identified.
     */
    val userId: UUID?,

    /**
     * True if the user was created (signed up) during this session, false if an existing user signed in.
     * Meaningful only once the user has been identified.
     */
    val signedUp: Boolean = false,

    /**
     * The steps of this session that have already been completed.
     *
     * A session's steps are completed one at a time (each step's handler completes its own step as
     * the engine hands off); the session as a whole completes only once this covers every entry of [steps].
     */
    val completedSteps: List<InteractiveFlowStep> = emptyList(),

    /**
     * When the end-user successfully completed the MFA step for this session.
     * Null if MFA has not been completed yet.
     */
    val mfaPassedDate: LocalDateTime? = null,

    /**
     * The step the end-user went back to, which presents its page again until they submit it, or null. A step
     * settled by a fact the session still holds — the claims collected, the identifier a reset was asked for — would
     * otherwise be settled again as soon as it is walked; see `docs/design/interactive-flow.md`.
     */
    val reopenedStep: InteractiveFlowStep? = null,

) : InteractiveFlowSession(
    id = id,
    steps = steps,
    flowType = flowType,
    initiatingClientId = initiatingClientId,
    uiLocales = uiLocales,
    flowId = flowId,
    expirationDate = expirationDate,
    startedBy = startedBy,
    passkeyUsable = passkeyUsable
) {
    /**
     * True if the end-user has successfully completed the MFA step for this session.
     */
    val mfaPassed: Boolean get() = mfaPassedDate != null

    /**
     * This session with [step] among its [completedSteps], written nowhere.
     */
    fun withStepCompleted(step: InteractiveFlowStep): OnGoingInteractiveFlowSession =
        if (step in completedSteps) this else copy(completedSteps = completedSteps + step)

    /**
     * This session with [step] taken out of its [completedSteps], written nowhere.
     */
    fun withStepIncomplete(step: InteractiveFlowStep): OnGoingInteractiveFlowSession =
        copy(completedSteps = completedSteps - step)

    /**
     * This session with [step] inserted into its [steps] immediately after [afterStep], or at the end where
     * [afterStep] is not among them, written nowhere.
     */
    fun withStepInsertedAfter(
        step: InteractiveFlowStep,
        afterStep: InteractiveFlowStep
    ): OnGoingInteractiveFlowSession {
        val afterIndex = steps.indexOf(afterStep)
        val insertAt = if (afterIndex >= 0) afterIndex + 1 else steps.size
        return copy(steps = steps.toMutableList().apply { add(insertAt, step) }.toList())
    }

    fun copy(
        steps: List<InteractiveFlowStep> = this.steps,
        completedSteps: List<InteractiveFlowStep> = this.completedSteps,
        userId: UUID? = this.userId,
        signedUp: Boolean = this.signedUp,
        mfaPassedDate: LocalDateTime? = this.mfaPassedDate,
        reopenedStep: InteractiveFlowStep? = this.reopenedStep,
        passkeyUsable: Boolean? = this.passkeyUsable,
        version: Long = this.version,
    ) = OnGoingInteractiveFlowSession(
        id = this.id,
        steps = steps,
        flowType = this.flowType,
        initiatingClientId = this.initiatingClientId,
        uiLocales = this.uiLocales,
        flowId = this.flowId,
        expirationDate = this.expirationDate,
        startedBy = this.startedBy,
        passkeyUsable = passkeyUsable,
        handBack = this.handBack,
        sessionDate = this.sessionDate,
        version = version,
        userId = userId,
        signedUp = signedUp,
        completedSteps = completedSteps,
        mfaPassedDate = mfaPassedDate,
        reopenedStep = reopenedStep,
    )
}

/**
 * Represents an interactive flow session that has completed.
 *
 * Once the [InteractiveFlowSession] is completed, it can be considered as a successful authentication and
 * this authorization server will emit an authentication token.
 */
class CompletedInteractiveFlowSession(
    id: UUID,
    steps: List<InteractiveFlowStep>,
    flowType: InteractiveFlowType,
    initiatingClientId: String?,
    uiLocales: List<String>,
    flowId: String?,
    expirationDate: LocalDateTime,
    startedBy: SpanReference?,
    passkeyUsable: Boolean?,
    override val handBack: InteractiveFlowHandBack,

    /**
     * When the user initiated the session.
     */
    val sessionDate: LocalDateTime,

    /**
     * The identifier of the user that has been authenticated during this session.
     */
    val userId: UUID,

    /**
     * True if the user was created (signed up) during this session, false if an existing user signed in.
     */
    val signedUp: Boolean = false,

    /**
     * The steps of this session that have been completed. For a completed session this covers every entry
     * of [steps].
     */
    val completedSteps: List<InteractiveFlowStep> = emptyList(),

    /**
     * When the end-user successfully completed the MFA step for this session.
     * Null if MFA has not been completed.
     */
    val mfaPassedDate: LocalDateTime? = null,

    /**
     * When the user has completed the interactive flow.
     */
    val completeDate: LocalDateTime,
) : InteractiveFlowSession(
    id = id,
    steps = steps,
    flowType = flowType,
    initiatingClientId = initiatingClientId,
    uiLocales = uiLocales,
    flowId = flowId,
    expirationDate = expirationDate,
    startedBy = startedBy,
    passkeyUsable = passkeyUsable
)

/**
 * Represents an interactive flow session that failed.
 */
class FailedInteractiveFlowSession(
    id: UUID,
    steps: List<InteractiveFlowStep>,
    flowType: InteractiveFlowType,
    initiatingClientId: String?,
    uiLocales: List<String>,
    flowId: String?,
    expirationDate: LocalDateTime,
    startedBy: SpanReference?,
    passkeyUsable: Boolean?,
    override val handBack: InteractiveFlowHandBack?,

    /**
     * Identifier of the message detailing, in a technical way, the error which caused this session to fail.
     * This value is copied from the non-recoverable business exception thrown during the execution of the flow.
     */
    val errorDetailsId: String,

    /**
     * Identifier of the message detailing, for the end-user, the error which caused this session to fail.
     * This value is copied from the non-recoverable business exception thrown during the execution of the flow.
     */
    val errorDescriptionId: String? = null,

    /**
     * Values interpolated into the `{name}` placeholders of the localized error messages, copied from the
     * same exception.
     */
    val errorValues: Map<String, String>? = null,

    /**
     * When the interactive flow failed.
     */
    val errorDate: LocalDateTime,

    /**
     * What the session had become when its expiration passed, where this failure is that expiry rather than one
     * recorded on the session: [InteractiveFlowSessionStatus.COMPLETED] or [InteractiveFlowSessionStatus.CANCELLED]
     * where it had already ended, [InteractiveFlowSessionStatus.EXPIRED] where it was still running. Null for a
     * recorded failure.
     */
    val statusAtExpiry: InteractiveFlowSessionStatus? = null,
) : InteractiveFlowSession(
    id = id,
    steps = steps,
    flowType = flowType,
    initiatingClientId = initiatingClientId,
    uiLocales = uiLocales,
    flowId = flowId,
    expirationDate = expirationDate,
    startedBy = startedBy,
    passkeyUsable = passkeyUsable
)

/**
 * The failure a session that ran out of time ended with, named once for every reader of it.
 *
 * **Nothing throws this.** An expiry is not a rule refusing anything — no request failed, the person
 * simply stopped — so no column records it and there is nothing on the row to read back. It is
 * synthesised where an expired session has to say what became of it: to route the person to the error
 * page, and to answer an operator opening that session afterwards. Both read it from here, so the two
 * cannot end up saying different things about one session.
 *
 * [expirationDate] is interpolated into the technical message and is the moment the session stopped
 * being usable, which is also the moment it ended.
 */
fun interactiveFlowSessionExpiredExceptionOf(expirationDate: LocalDateTime) = businessExceptionOf(
    "auth.interactive_flow_session.validate.expired",
    "description.oauth2.expired",
    "expirationDate" to expirationDate.toString()
)

/**
 * What the end-user is told of a session answered [InteractiveFlowStepPage.AlreadyCompleted]: it completed, and the
 * hand-off its flow gives once went to the request that completed it.
 *
 * **Nothing throws this either.** The session did not fail, and nothing on its row says what the person
 * reaching it again should read, so it is synthesised where that answer is rendered.
 */
fun interactiveFlowSessionAlreadyCompletedExceptionOf() = businessExceptionOf(
    "auth.interactive_flow_session.already_completed",
    "description.auth.interactive_flow_session.already_completed"
)

/**
 * The code a session the end-user left while it was still running is published under, beside the codes of the
 * failures a session ends on, to whoever the session hands the end-user back to.
 *
 * **Nothing throws it.** Leaving is not a failure, and no message renders it: a cancelled session never
 * reaches the error page.
 */
const val CANCELLED_DETAILS_ID = "auth.interactive_flow_session.cancelled"

/**
 * Detail id of the failure [interactiveFlowSessionConcurrentModificationExceptionOf] builds, for the flow's
 * error handling to tell it apart (see
 * [com.sympauthy.api.InteractiveAuthFlowSessionControllerUtil.handleException]).
 */
const val CONCURRENT_MODIFICATION_DETAILS_ID = "auth.interactive_flow_session.concurrent_modification"

/**
 * The non-recoverable failure of a version-guarded update that affected no rows: the [session] snapshot the
 * caller holds is stale because another request advanced the session since it was read. The flow's error
 * handling reflects the session's current terminal status where possible and otherwise fails it.
 *
 * A write that another request beat to a row of its own, rather than to the session's version, throws it
 * too where losing that race means the same thing.
 */
fun interactiveFlowSessionConcurrentModificationExceptionOf(session: InteractiveFlowSession) =
    businessExceptionOf(
        CONCURRENT_MODIFICATION_DETAILS_ID,
        "sessionId" to session.id.toString()
    )

/**
 * Represents an interactive flow session the end-user cancelled.
 *
 * Distinct from a [FailedInteractiveFlowSession]: a failed session routes the end-user to the flow's error
 * page, whereas a cancelled session hands the end-user back to the flow's initiator (the OAuth2
 * `error=access_denied` response, or the return URI saying the flow was cancelled).
 */
class CancelledInteractiveFlowSession(
    id: UUID,
    steps: List<InteractiveFlowStep>,
    flowType: InteractiveFlowType,
    initiatingClientId: String?,
    uiLocales: List<String>,
    flowId: String?,
    expirationDate: LocalDateTime,
    startedBy: SpanReference?,
    passkeyUsable: Boolean?,
    override val handBack: InteractiveFlowHandBack,

    /**
     * The identifier of the user that had been authenticated when the session was cancelled.
     * Null when the user cancelled before identifying themselves (e.g. at the sign-in step).
     */
    val userId: UUID?,

    /**
     * When the end-user cancelled the interactive flow.
     */
    val cancelDate: LocalDateTime,
) : InteractiveFlowSession(
    id = id,
    steps = steps,
    flowType = flowType,
    initiatingClientId = initiatingClientId,
    uiLocales = uiLocales,
    flowId = flowId,
    expirationDate = expirationDate,
    startedBy = startedBy,
    passkeyUsable = passkeyUsable
)

/**
 * The user this session identified, or null where it never identified one — and where the session failed,
 * since a failed session is read without its user by design.
 *
 * The sealed base does not carry the id because three of the four subtypes disagree about it: a completed
 * session always has one, an ongoing and a cancelled one may, and a failed one is not read for it. This is
 * for a reader that has to answer for any of them, and it is deliberately not named `userId`: a caller
 * holding the subtype should reach that subtype's own property and get the nullability it actually has.
 */
val InteractiveFlowSession.userIdOrNull: UUID?
    get() = when (this) {
        is OnGoingInteractiveFlowSession -> userId
        is CompletedInteractiveFlowSession -> userId
        is CancelledInteractiveFlowSession -> userId
        is FailedInteractiveFlowSession -> null
    }

/**
 * What became of this session, as [InteractiveFlowSessionStatus] reads it: an expiry ends only a session that was
 * still running, so one that had completed or been cancelled before its expiration passed answers that ending.
 */
val InteractiveFlowSession.status: InteractiveFlowSessionStatus
    get() = when (this) {
        is OnGoingInteractiveFlowSession -> InteractiveFlowSessionStatus.ONGOING
        is CompletedInteractiveFlowSession -> InteractiveFlowSessionStatus.COMPLETED
        is CancelledInteractiveFlowSession -> InteractiveFlowSessionStatus.CANCELLED
        is FailedInteractiveFlowSession -> statusAtExpiry ?: InteractiveFlowSessionStatus.FAILED
    }

/**
 * When the end-user passed the MFA step of this session, or null where they did not — and where the session
 * is one that does not carry the date.
 *
 * A cancelled and a failed session drop it, so this answers null for both rather than saying MFA was never
 * passed. See [userIdOrNull] for why the name is not the subtypes' own.
 */
val InteractiveFlowSession.mfaPassedDateOrNull: LocalDateTime?
    get() = when (this) {
        is OnGoingInteractiveFlowSession -> mfaPassedDate
        is CompletedInteractiveFlowSession -> mfaPassedDate
        is CancelledInteractiveFlowSession, is FailedInteractiveFlowSession -> null
    }

/**
 * Whether this session may be offered a passkey: its pages did not say their browser cannot use one. Pages that said
 * nothing are taken to run in a browser that can, as every browser was before pages could say it.
 */
val InteractiveFlowSession.passkeyOffered: Boolean
    get() = passkeyUsable != false

/**
 * Whether a sign-in, a sign-up or a password reset may still give this session an account: it has none yet, and no
 * re-authentication names the one it is for.
 *
 * Where a re-authentication does, only proving that account gives the session one, and nothing establishes another
 * meanwhile — `docs/design/interactive-flow.md`.
 */
val OnGoingInteractiveFlowSession.acceptsAnyUser: Boolean
    get() = userId == null && InteractiveFlowStep.REAUTHENTICATION !in steps

/**
 * The step this session carries to establish its account — [InteractiveFlowStep.SIGN_IN] or
 * [InteractiveFlowStep.SIGN_UP] — or null where it carries neither, the account being the one it started for.
 *
 * It is the step a credential the end-user verified is applied under while the session [acceptsAnyUser], and the
 * one a password reset is put in front of; see `docs/design/interactive-flow.md`.
 */
val InteractiveFlowSession.establishingStepOrNull: InteractiveFlowStep?
    get() = steps.firstOrNull { it == InteractiveFlowStep.SIGN_IN || it == InteractiveFlowStep.SIGN_UP }
