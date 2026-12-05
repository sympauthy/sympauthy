package com.sympauthy.business.flow.manager

import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.flow.model.CancelledInteractiveFlowSession
import com.sympauthy.business.flow.model.CompletedInteractiveFlowSession
import com.sympauthy.business.flow.model.FailedInteractiveFlowSession
import com.sympauthy.business.flow.model.InteractiveFlowCurrentStep
import com.sympauthy.business.flow.model.InteractiveFlowSession
import com.sympauthy.business.flow.model.InteractiveFlowStep
import com.sympauthy.business.flow.model.InteractiveFlowStepPage
import com.sympauthy.business.flow.model.InteractiveFlowStepResult
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.model.PreparedTerminalEffect
import com.sympauthy.business.securitycontext.manager.UserSecurityContextManager
import com.sympauthy.business.user.manager.ProvisionalAccountManager
import com.sympauthy.platform.monitoring.telemetry.manager.CustomSpanTracer
import com.sympauthy.platform.monitoring.telemetry.manager.FlowMetrics
import io.micronaut.transaction.annotation.Transactional
import jakarta.inject.Inject
import jakarta.inject.Singleton

/**
 * Advances the steps of an [InteractiveFlowSession] to the single abstract page the end-user must go
 * through next.
 *
 * It is the only thing that mutates the session — inserting, completing and failing steps — while each
 * [InteractiveFlowStepHandler] only reads it and describes what its step needs. How it walks the
 * steps, and why completing is one transaction while preparing the terminal effects is not, is
 * `docs/design/interactive-flow.md`.
 */
@Singleton
open class InteractiveFlowEngine(
    @Inject private val handlerRegistry: InteractiveFlowHandlerRegistry,
    @Inject private val sessionManager: InteractiveFlowSessionManager,
    @Inject private val provisionalAccountManager: ProvisionalAccountManager,
    @Inject private val userSecurityContextManager: UserSecurityContextManager,
    @Inject private val customSpanTracer: CustomSpanTracer
) {

    /**
     * Advance [session] to the next [InteractiveFlowStepPage] the end-user must go through, running any insertion
     * or completion it entails, and return it together with the possibly-transitioned session.
     *
     * **[InteractiveFlowStepPage.Complete] is answered to the call that completes the session**, and that call is
     * the one handing the end-user back. A session that was already completed when passed here is a later
     * request on it, and the type it runs decides what it gets: handed back again, or
     * [InteractiveFlowStepPage.AlreadyCompleted] where that type
     * [hands off once][InteractiveFlowTypeHandler.handsOffOnce]. So a caller asks here once per request,
     * after the work that may have moved the flow forward, and maps that answer.
     *
     * A failed session maps to [InteractiveFlowStepPage.Error] and a cancelled one to [InteractiveFlowStepPage.Cancel].
     * No terminal session re-runs any effect.
     */
    suspend fun advance(session: InteractiveFlowSession): InteractiveFlowStepResult = customSpanTracer.advanceFlow {
        when (session) {
            is FailedInteractiveFlowSession -> InteractiveFlowStepResult(session, InteractiveFlowStepPage.Error)
            is CompletedInteractiveFlowSession -> InteractiveFlowStepResult(session, stepAfterCompletion(session))
            is CancelledInteractiveFlowSession -> InteractiveFlowStepResult(session, InteractiveFlowStepPage.Cancel)
            is OnGoingInteractiveFlowSession -> advanceOnGoing(session)
        }
    }

    private fun stepAfterCompletion(session: CompletedInteractiveFlowSession): InteractiveFlowStepPage {
        return if (handlerRegistry.getForFlowType(session.flowType).handsOffOnce) {
            InteractiveFlowStepPage.AlreadyCompleted
        } else {
            InteractiveFlowStepPage.Complete
        }
    }

    /**
     * Return where [session] stands — the first step, in order, whose handler still needs its page, and that
     * page — or null when every step has resolved.
     *
     * Read-only counterpart of the [advanceOnGoing] walk: it neither records a step complete, nor inserts a
     * follow-up, nor completes the session, so a request can read it before its work without advancing the flow.
     */
    suspend fun currentStepOrNull(session: OnGoingInteractiveFlowSession): InteractiveFlowCurrentStep? {
        return session.steps.firstNotNullOfOrNull { step ->
            handlerRegistry.getForStep(step).nextPageOrNull(session)
                ?.let { InteractiveFlowCurrentStep(step, it) }
        }
    }

    private suspend fun advanceOnGoing(session: OnGoingInteractiveFlowSession): InteractiveFlowStepResult {
        // Walk the steps in order; the first one that still needs its page yields it. `steps` is re-read
        // every iteration so follow-up steps inserted while resolving are visited too.
        var current = session
        var index = 0
        while (index < current.steps.size) {
            when (val resolution = resolve(current, current.steps[index])) {
                is StepResolution.Page -> return InteractiveFlowStepResult(resolution.session, resolution.page)
                is StepResolution.Resolved -> current = resolution.session
            }
            index++
        }
        return customSpanTracer.completeFlow { complete(current) }
    }

    /**
     * Ask the handler of [step] for the page it still needs in [session], or, once it needs none, mark it
     * complete and insert the follow-up steps it declares right after it.
     *
     * Completion is recorded one step at a time as the engine hands off, even when a later step still yields
     * a page and the session as a whole is not yet complete. A step recorded as completed that needs its page
     * again is taken back out of the record, so the record always names the step the session stands on as its
     * first step not completed.
     */
    private suspend fun resolve(
        session: OnGoingInteractiveFlowSession,
        step: InteractiveFlowStep
    ): StepResolution = customSpanTracer.resolveStep(step.metricName) {
        val handler = handlerRegistry.getForStep(step)
        val page = handler.nextPageOrNull(session)
        if (page != null) {
            val current = if (step in session.completedSteps) {
                sessionManager.markStepAsIncomplete(session, step)
            } else {
                session
            }
            StepResolution.Page(current, page)
        } else {
            val completed = sessionManager.markStepAsCompleted(session, step)
            StepResolution.Resolved(insertFollowUpsAfter(completed, step, handler))
        }
    }

    /**
     * What resolving a step came to: the [Page] it still needs, or the session it [Resolved] into.
     */
    private sealed interface StepResolution {
        class Page(val session: OnGoingInteractiveFlowSession, val page: InteractiveFlowStepPage) : StepResolution
        class Resolved(val session: OnGoingInteractiveFlowSession) : StepResolution
    }

    /**
     * Insert the follow-up steps [handler] declares for [session] — that are not already present —
     * immediately after the just-resolved [afterStep], in declared order, persisting each, and return the
     * possibly-grown session. Why right after it rather than at the end is `docs/design/interactive-flow.md`.
     */
    private suspend fun insertFollowUpsAfter(
        session: OnGoingInteractiveFlowSession,
        afterStep: InteractiveFlowStep,
        handler: InteractiveFlowStepHandler
    ): OnGoingInteractiveFlowSession {
        var current = session
        var previous = afterStep
        for (step in handler.followUpSteps(current)) {
            if (step !in current.steps) {
                current = sessionManager.insertStepAfter(current, step, previous)
            }
            // Advance the anchor to `step` whether or not it was inserted, so several follow-ups keep their
            // declared order after the resolving step — a later new follow-up lands after an already-present
            // earlier sibling, not back at the resolving step.
            previous = step
        }
        return current
    }

    /**
     * Every step has resolved and been marked complete: prepare each step's terminal effect, then the
     * type's, then commit the completion, or fail the session on a terminal effect that refused it.
     *
     * The effects are prepared before the completion transaction opens, for the reason
     * `docs/design/interactive-flow.md` gives, so a refusal comes before anything is written and the session
     * is failed in a transaction of its own. The type's comes last, both prepared and applied, so what completing
     * does for whoever started the session is decided and written over every step's writes.
     */
    private suspend fun complete(session: OnGoingInteractiveFlowSession): InteractiveFlowStepResult {
        val preparers = session.steps.map { handlerRegistry.getForStep(it)::prepareTerminalEffect } +
                handlerRegistry.getForFlowType(session.flowType)::prepareTerminalEffect
        val effects = mutableListOf<PreparedTerminalEffect.Apply>()
        for (prepare in preparers) {
            when (val effect = prepare(session)) {
                is PreparedTerminalEffect.Apply -> effects.add(effect)
                PreparedTerminalEffect.None -> Unit
                is PreparedTerminalEffect.Fail -> return InteractiveFlowStepResult(
                    sessionManager.markAsFailedIfNotRecoverable(session, effect.error),
                    InteractiveFlowStepPage.Error
                )
            }
        }
        val completed = commitCompletion(session, effects)
        sessionManager.recordEnded(completed, completed.completeDate, FlowMetrics.SessionEnding.COMPLETED)
        // Once that transaction has committed, in one of its own. The account is real by then, so nothing
        // in user_security_contexts ever names one the abandoned-account sweep may delete — and a write
        // that can violate a unique index is kept out of a transaction whose rollback would answer a
        // person whose sign-in succeeded with a failure. It fails quietly for the same reason.
        userSecurityContextManager.fold(completed)
        return InteractiveFlowStepResult(completed, InteractiveFlowStepPage.Complete)
    }

    /**
     * Promote whatever the session signed up, transition it to completed, and apply each of the [effects]
     * prepared for its steps and its type in order — all in one transaction.
     *
     * The transaction is what makes "the account exists" and "the flow succeeded" the same fact. Without it,
     * a process dying between the two leaves rows owned by an account that will never be promoted — and the
     * cleaner then cannot delete that account, which is a foreign key it must not break rather than one row
     * left behind.
     *
     * Throws a non-recoverable [BusinessException] when the promotion finds an identifier taken, and the
     * concurrent-modification failure when the session moved or went since it was read; either rolls the whole
     * of it back.
     */
    @Transactional
    internal open suspend fun commitCompletion(
        session: OnGoingInteractiveFlowSession,
        effects: List<PreparedTerminalEffect.Apply>
    ): CompletedInteractiveFlowSession {
        // Promotion first, and the completion write before the effects: why, and what each guards against, is
        // `docs/design/provisional-user.md` and `docs/design/interactive-flow.md`.
        provisionalAccountManager.promote(session)
        val completed = sessionManager.markAsCompleted(session)
        effects.forEach { it.apply() }
        return completed
    }
}
