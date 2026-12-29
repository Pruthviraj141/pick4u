package com.pruthviraj.callassistant

import com.pruthviraj.callassistant.CallDecisionEngine.Decision
import com.pruthviraj.callassistant.CallDecisionEngine.Rejection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CallDecisionEngineTest {
    // Reserved fictional North American and UK test numbers.
    private val selected = "+12025550123"
    private val unselected = "+442079460123"
    private val candidate = CallDecisionEngine.Candidate(
        dialerRole = true,
        ringing = true,
        incoming = true,
        cellular = true,
        presentationAllowed = true,
        number = selected,
        emergency = false,
        unsupported = false,
        competingCall = false,
    )
    private val settings = AssistantConfig(enabled = true, entries = listOf(AllowedNumber(selected, "", true)))

    @Test
    fun selectedNumberUsesConfiguredDelay() {
        listOf(0, 2, 5).forEach { delay ->
            assertEquals(
                Decision.Eligible(selected, delay * 1000L),
                CallDecisionEngine.evaluate(candidate, settings.copy(delaySeconds = delay)),
            )
        }
    }

    @Test
    fun unselectedDisabledAndEmptyListsRejectAutomation() {
        assertRejected(Rejection.NO_MATCH, candidate.copy(number = unselected))
        assertRejected(Rejection.NO_MATCH, config = settings.copy(entries = emptyList()))
        assertRejected(Rejection.NO_MATCH, config = settings.copy(entries = settings.entries.map { it.copy(enabled = false) }))
        assertRejected(Rejection.DISABLED, config = settings.copy(enabled = false))
    }

    @Test
    fun privateUnknownAndUnverifiedNumbersAreRejected() {
        assertRejected(Rejection.PRIVATE_NUMBER, candidate.copy(presentationAllowed = false))
        assertRejected(Rejection.INVALID_NUMBER, candidate.copy(number = null))
        assertRejected(Rejection.UNVERIFIED_ACCOUNT, candidate.copy(cellular = false))
    }

    @Test
    fun emergencyVideoOutgoingAndCompetingCallsAreRejected() {
        assertRejected(Rejection.EMERGENCY, candidate.copy(emergency = true))
        assertRejected(Rejection.UNSUPPORTED, candidate.copy(unsupported = true))
        assertRejected(Rejection.NOT_INCOMING, candidate.copy(incoming = false))
        assertRejected(Rejection.COMPETING_CALL, candidate.copy(competingCall = true))
        assertRejected(Rejection.ROLE_UNAVAILABLE, candidate.copy(dialerRole = false))
        assertRejected(Rejection.NOT_RINGING, candidate.copy(ringing = false))
    }

    @Test
    fun oneScheduledCallCanBeClaimedOnlyOnce() {
        val gate = AnswerGate()
        val eligibility = Decision.Eligible(selected, 2000)
        assertTrue(gate.schedule(eligibility))
        assertFalse(gate.schedule(eligibility))
        assertTrue(gate.claim(eligibility))
        assertFalse(gate.claim(eligibility))
        assertFalse(gate.schedule(eligibility))
    }

    @Test
    fun cancellationAndEveryStaleDecisionBlockTheScheduledAnswer() {
        val delayed = settings.copy(delaySeconds = 5)
        val scheduled = Decision.Eligible(selected, 5000)
        val stale = listOf(
            CallDecisionEngine.evaluate(candidate.copy(ringing = false), delayed),
            CallDecisionEngine.evaluate(candidate.copy(competingCall = true), delayed),
            CallDecisionEngine.evaluate(candidate.copy(dialerRole = false), delayed),
            CallDecisionEngine.evaluate(candidate, delayed.copy(enabled = false)),
            CallDecisionEngine.evaluate(candidate, delayed.copy(entries = emptyList())),
            Decision.Eligible(unselected, 5000),
            Decision.Eligible(selected, 2000),
        )
        stale.forEach { latest ->
            val gate = AnswerGate()
            assertTrue(gate.schedule(scheduled))
            assertFalse(gate.claim(latest))
            assertFalse(gate.claim(scheduled))
        }

        val manuallyHandled = AnswerGate()
        assertTrue(manuallyHandled.schedule(scheduled))
        assertTrue(manuallyHandled.cancel())
        assertFalse(manuallyHandled.claim(scheduled))
        assertFalse(manuallyHandled.schedule(scheduled))
    }

    private fun assertRejected(
        reason: Rejection,
        call: CallDecisionEngine.Candidate = candidate,
        config: AssistantConfig = settings,
    ) {
        assertEquals(Decision.Rejected(reason), CallDecisionEngine.evaluate(call, config))
    }
}
