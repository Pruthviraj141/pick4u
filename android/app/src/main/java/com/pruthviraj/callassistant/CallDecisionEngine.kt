package com.pruthviraj.callassistant

internal object CallDecisionEngine {
    data class Candidate(
        val dialerRole: Boolean,
        val ringing: Boolean,
        val incoming: Boolean,
        val cellular: Boolean,
        val presentationAllowed: Boolean,
        val number: String?,
        val emergency: Boolean,
        val unsupported: Boolean,
        val competingCall: Boolean,
    )

    enum class Rejection {
        ROLE_UNAVAILABLE, DISABLED, NOT_INCOMING, NOT_RINGING, PRIVATE_NUMBER,
        EMERGENCY, UNSUPPORTED, UNVERIFIED_ACCOUNT, COMPETING_CALL, INVALID_NUMBER, NO_MATCH
    }

    sealed interface Decision {
        data class Eligible(val number: String, val delayMillis: Long) : Decision
        data class Rejected(val reason: Rejection) : Decision
    }

    fun evaluate(call: Candidate, settings: AssistantConfig): Decision {
        val reason = when {
            !call.dialerRole -> Rejection.ROLE_UNAVAILABLE
            !settings.enabled -> Rejection.DISABLED
            !call.incoming -> Rejection.NOT_INCOMING
            !call.ringing -> Rejection.NOT_RINGING
            !call.presentationAllowed -> Rejection.PRIVATE_NUMBER
            call.emergency -> Rejection.EMERGENCY
            call.unsupported -> Rejection.UNSUPPORTED
            !call.cellular -> Rejection.UNVERIFIED_ACCOUNT
            call.competingCall -> Rejection.COMPETING_CALL
            call.number == null -> Rejection.INVALID_NUMBER
            settings.entries.none { it.enabled && it.number == call.number } -> Rejection.NO_MATCH
            else -> null
        }
        if (reason != null) return Decision.Rejected(reason)
        return Decision.Eligible(requireNotNull(call.number), settings.delaySeconds * 1000L)
    }
}

/** One gate per Telecom Call. A cancelled delay can never be armed again. */
internal class AnswerGate {
    private enum class State { NEW, SCHEDULED, CLOSED, ATTEMPTED }
    private var state = State.NEW
    private var scheduled: CallDecisionEngine.Decision.Eligible? = null

    fun schedule(decision: CallDecisionEngine.Decision.Eligible): Boolean {
        if (state != State.NEW) return false
        scheduled = decision
        state = State.SCHEDULED
        return true
    }

    fun isStillEligible(decision: CallDecisionEngine.Decision): Boolean =
        state == State.SCHEDULED && scheduled == decision

    fun cancel(): Boolean {
        val wasScheduled = state == State.SCHEDULED
        if (state == State.NEW || wasScheduled) state = State.CLOSED
        scheduled = null
        return wasScheduled
    }

    fun claim(decision: CallDecisionEngine.Decision): Boolean {
        if (!isStillEligible(decision)) {
            cancel()
            return false
        }
        state = State.ATTEMPTED
        scheduled = null
        return true
    }
}
