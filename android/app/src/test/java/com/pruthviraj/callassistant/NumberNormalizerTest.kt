package com.pruthviraj.callassistant

import com.google.i18n.phonenumbers.PhoneNumberUtil
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class NumberNormalizerTest {
    private val phone = PhoneNumberUtil.getInstance()

    @Test
    fun indianNationalAndInternationalFormsMatchExactly() {
        val example = requireNotNull(phone.getExampleNumberForType("IN", PhoneNumberUtil.PhoneNumberType.MOBILE))
        val national = phone.getNationalSignificantNumber(example)
        val international = phone.format(example, PhoneNumberUtil.PhoneNumberFormat.E164)

        assertEquals(international, normalize(national))
        assertEquals(international, normalize("0$national"))
        assertEquals(international, normalize("+91 ${national.take(5)} ${national.drop(5)}"))

        val incoming = CallDecisionEngine.Candidate(
            dialerRole = true, ringing = true, incoming = true, cellular = true,
            presentationAllowed = true, number = normalize(international), emergency = false,
            unsupported = false, competingCall = false,
        )
        val stored = AllowedNumber(requireNotNull(normalize(national)), "", true)
        val settings = AssistantConfig(enabled = true, entries = listOf(stored))
        assertEquals(CallDecisionEngine.Decision.Eligible(international, 0), CallDecisionEngine.evaluate(incoming, settings))
    }

    @Test
    fun validInternationalNumbersKeepTheirCountryCodes() {
        val unitedStates = normalize("+1 (202) 555-0123")
        val unitedKingdom = normalize("+44 20 7946 0123")
        assertNotNull(unitedStates)
        assertNotNull(unitedKingdom)
        assertNotEquals(unitedStates, unitedKingdom)

        val incoming = CallDecisionEngine.Candidate(
            dialerRole = true, ringing = true, incoming = true, cellular = true,
            presentationAllowed = true, number = unitedKingdom, emergency = false,
            unsupported = false, competingCall = false,
        )
        val selected = AllowedNumber(requireNotNull(unitedStates), "", true)
        assertEquals(
            CallDecisionEngine.Decision.Rejected(CallDecisionEngine.Rejection.NO_MATCH),
            CallDecisionEngine.evaluate(incoming, AssistantConfig(enabled = true, entries = listOf(selected))),
        )
    }

    @Test
    fun malformedAndAmbiguousNumbersAreRejectedBeforeMatching() {
        listOf(
            "+1 (202) 555-0123 x4",
            "+1 202 555 0123;ext=4",
            "+1(2025550123",
            "44 20 7946 0123",
            "0044 20 7946 0123",
            "Private",
            "0000000000",
            "12345",
        ).forEach { assertNull(normalize(it)) }
        assertNull(NumberNormalizer.normalize("+1 202 555 0123") { "+442079460123" })
    }

    private fun normalize(input: String): String? = NumberNormalizer.normalize(input) { digits ->
        val parsed = phone.parse(digits, "IN")
        if (phone.isValidNumber(parsed)) phone.format(parsed, PhoneNumberUtil.PhoneNumberFormat.E164)
        else null
    }
}
