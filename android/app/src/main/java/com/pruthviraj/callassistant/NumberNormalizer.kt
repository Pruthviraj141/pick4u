package com.pruthviraj.callassistant

import android.telephony.PhoneNumberUtils

internal object NumberNormalizer {
    private val inputPattern = Regex("""\+?(?:[0-9]+|\([0-9]+\))(?:[ .-]?(?:[0-9]+|\([0-9]+\)))*""")
    private val e164Pattern = Regex("""\+[1-9][0-9]{6,14}""")

    fun normalize(input: String): String? {
        return normalize(input) { digits -> PhoneNumberUtils.formatNumberToE164(digits, "IN") }
    }

    // Keep validation independent of Android's formatter so the same rules run on the JVM.
    internal fun normalize(input: String, formatE164: (String) -> String?): String? {
        val value = input.trim()
        if (value.length !in 7..40 || !inputPattern.matches(value)) return null
        if (value.count { it == '(' } > 1) return null

        val digits = value.filter { it in '0'..'9' }
        val international = value.startsWith('+')
        val expected = when {
            international -> "+$digits"
            digits.length == 10 && digits.first() != '0' -> "+91$digits"
            digits.length == 11 && digits.startsWith('0') && digits[1] != '0' ->
                "+91${digits.drop(1)}"
            else -> return null
        }
        if (!e164Pattern.matches(expected)) return null

        val formatted = runCatching { formatE164(if (international) expected else digits) }.getOrNull()
        return expected.takeIf { it == formatted }
    }
}
