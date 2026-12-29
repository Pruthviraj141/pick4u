package com.pruthviraj.callassistant

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageAssistantTest {
    @Test
    fun cellularAnswerRequiresEnabledEligibilityAndEveryVerifiedCapability() {
        val verified = CellularMedia(true, true, true)
        val partial = listOf(CellularMedia(), verified.copy(callerAudioVerified = false),
            verified.copy(remoteSpeechVerified = false), verified.copy(consentTransportAvailable = false))
        partial.forEach { media ->
            assertFalse(media.canAnswerWithAi)
            assertEquals(AssistantStage.MANUAL_HANDLING, startCellular(true, true, media).stage)
        }
        assertEquals(AssistantStage.MANUAL_HANDLING, startCellular(false, true, verified).stage)
        assertEquals(AssistantStage.MANUAL_HANDLING, startCellular(true, false, verified).stage)
        assertEquals(AssistantStage.ANSWERING, startCellular(true, true, verified).stage)
    }

    @Test
    fun anImportedMessageRequiresConsentBeforeProcessingAndEndsOnce() {
        val session = AssistantSession()
        assertThrows(IllegalStateException::class.java) { session.move(AssistantStage.PROCESSING) }
        session.startImport()
        assertEquals(AssistantStage.PROCESSING, session.stage)
        session.move(AssistantStage.COMPLETED)
        assertThrows(IllegalStateException::class.java) { session.move(AssistantStage.COMPLETED) }
    }

    @Test
    fun validatedSummaryRejectsInvalidValuesAndUnexpectedCommands() {
        assertEquals("unknown", SummarySchema.validate(validSummary()).getString("urgency"))
        listOf(
            validSummary().put("execute", "call"),
            validSummary().put("callback_requested", "false"),
            validSummary().put("callback_time", "tomorrow"),
            validSummary().put("urgency", "emergency"),
            validSummary().put("summary", ""),
            validSummary().put("action_items", "none"),
        ).forEach {
            assertThrows(AssistantFailure::class.java) { SummarySchema.validate(it) }
        }
        val missing = validSummary().apply { remove("confidence") }
        assertThrows(AssistantFailure::class.java) { SummarySchema.validate(missing) }
    }

    @Test
    fun providerErrorsMapToActionableMessagesWithoutResponseText() {
        assertTrue(GroqClient.statusMessage(401).contains("key"))
        assertTrue(GroqClient.statusMessage(429).contains("rate limit"))
        assertTrue(GroqClient.statusMessage(503).contains("temporarily"))
    }

    private fun startCellular(requested: Boolean, eligible: Boolean, media: CellularMedia) =
        AssistantSession().apply { startCellular(requested, eligible, media) }

    private fun validSummary() = JSONObject("""
        {"summary":"The caller wanted to share a note.","reason":"Share a note","action_items":[],
        "callback_requested":false,"callback_time":null,"urgency":"unknown",
        "language":"English","confidence":"high"}
    """.trimIndent())
}
