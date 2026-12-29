package com.pruthviraj.callassistant

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class MessageStorageTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun savedSummaryCannotBeClaimedAgainAndTranscriptCanBeDeleted() {
        val databaseName = "message-test-${UUID.randomUUID()}.db"
        val id = UUID.randomUUID().toString()
        try {
            CallHistory(context, databaseName).use { db ->
                val call = CallHistory.CallMetadata(id, "Synthetic caller", "+12025550123",
                    System.currentTimeMillis(), 25, "answered", "manual")
                db.saveCall(call)
                db.saveCall(call)
                assertEquals(1, db.history("", "all", null, null).length())
                assertEquals(id, db.claim(id, "import"))
                assertThrows(AssistantFailure::class.java) { db.claim(id, "import") }
                assertTrue(db.summarizing(id))
                val summary = SummarySchema.validate(JSONObject("""
                    {"summary":"Request for a follow-up.","reason":"Share an update","action_items":[],
                    "callback_requested":true,"callback_time":null,"urgency":"unknown",
                    "language":"English","confidence":"high"}
                """.trimIndent()))
                assertTrue(db.complete(id, summary, "Synthetic transcript"))
                assertFalse(db.complete(id, summary, null))
                assertThrows(AssistantFailure::class.java) { db.claim(id, "import") }
            }
            CallHistory(context, databaseName).use { db ->
                assertEquals("Synthetic transcript", db.detail(id)?.optString("transcript"))
                assertTrue(db.deleteTranscript(id))
                assertFalse(requireNotNull(db.detail(id)).has("transcript"))
                assertTrue(db.completeCallback(id))
                assertEquals(0, db.history("", "callback", null, null).length())
            }
        } finally {
            context.deleteDatabase(databaseName)
        }
    }

    @Test
    fun callbackIntentPrefillsTheStoredNumberWithoutPlacingTheCall() {
        val number = "+12025550123"
        val intent = SummaryNotifications.callbackIntent(context, UUID.randomUUID().toString(), number)
        assertEquals(Intent.ACTION_DIAL, intent.action)
        assertEquals(number, intent.data?.schemeSpecificPart)
        assertEquals(NativeDialerActivity::class.java.name, intent.component?.className)
    }
}
