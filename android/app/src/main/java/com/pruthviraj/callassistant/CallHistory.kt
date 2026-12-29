package com.pruthviraj.callassistant

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

internal class CallHistory(context: Context, databaseName: String = "call_history.db") :
    SQLiteOpenHelper(context, databaseName, null, 1) {
    data class CallMetadata(
        val id: String, val name: String?, val number: String?, val at: Long, val duration: Long,
        val outcome: String, val mode: String,
    )

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE calls (
                id TEXT PRIMARY KEY NOT NULL, name TEXT, number TEXT, at INTEGER NOT NULL,
                duration INTEGER NOT NULL DEFAULT 0, outcome TEXT NOT NULL, mode TEXT NOT NULL,
                processing TEXT NOT NULL DEFAULT 'none', summary TEXT, transcript TEXT, failure TEXT,
                callback_done INTEGER NOT NULL DEFAULT 0
            )
        """.trimIndent())
        db.execSQL("CREATE INDEX calls_at ON calls(at DESC)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    fun saveCall(call: CallMetadata) {
        writableDatabase.insertWithOnConflict("calls", null, ContentValues().apply {
            put("id", call.id)
            put("name", call.name)
            put("number", call.number)
            put("at", call.at)
            put("duration", call.duration)
            put("outcome", call.outcome)
            put("mode", call.mode)
        }, SQLiteDatabase.CONFLICT_IGNORE)
    }

    fun claim(id: String?, mode: String): String {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val target = id ?: UUID.randomUUID().toString().also {
                saveCall(CallMetadata(it, null, null, System.currentTimeMillis(), 0, "imported", mode))
            }
            val updated = db.update("calls", ContentValues().apply {
                put("processing", "transcribing")
                putNull("failure")
            }, "id = ? AND summary IS NULL AND processing NOT IN ('transcribing', 'summarizing')", arrayOf(target))
            if (updated != 1) throw AssistantFailure("This history entry is unavailable, already summarized, or processing.")
            db.setTransactionSuccessful()
            return target
        } finally {
            db.endTransaction()
        }
    }

    fun summarizing(id: String): Boolean = update(id, "processing = 'transcribing'") {
        put("processing", "summarizing")
    }

    fun complete(id: String, summary: JSONObject, transcript: String?): Boolean =
        update(id, "processing = 'summarizing' AND summary IS NULL") {
            put("processing", "complete")
            put("summary", summary.toString())
            put("transcript", transcript)
        }

    fun fail(id: String, message: String) {
        update(id, "processing IN ('transcribing', 'summarizing')") {
            put("processing", "failed")
            put("failure", message)
        }
    }

    fun recoverInterrupted() {
        writableDatabase.update("calls", ContentValues().apply {
            put("processing", "failed")
            put("failure", "Processing was interrupted. Select the recording again to retry.")
        }, "processing IN ('transcribing', 'summarizing')", null)
    }

    fun prune(days: Int): Int {
        val cutoff = System.currentTimeMillis() - days * 86_400_000L
        return writableDatabase.delete("calls",
            "at < ? AND processing NOT IN ('transcribing', 'summarizing')", arrayOf(cutoff.toString()))
    }

    fun history(query: String, filter: String, beforeAt: Long?, beforeId: String?): JSONArray {
        val where = mutableListOf<String>()
        val arguments = mutableListOf<String>()
        val search = query.trim().take(120)
        if (search.isNotEmpty()) {
            where += "(instr(lower(coalesce(name,'')),lower(?)) > 0 OR instr(coalesce(number,''),?) > 0 OR instr(lower(coalesce(summary,'')),lower(?)) > 0)"
            arguments.addAll(listOf(search, search, search))
        }
        when (filter) {
            "answered" -> where += "outcome = 'answered'"
            "missed" -> where += "outcome = 'missed'"
            "processing" -> where += "processing IN ('transcribing','summarizing')"
            "callback" -> where += "callback_done = 0 AND summary LIKE '%\"callback_requested\":true%'"
            "summaries" -> where += "summary IS NOT NULL"
        }
        if (beforeAt != null && beforeId != null) {
            where += "(at < ? OR (at = ? AND id < ?))"
            arguments.addAll(listOf(beforeAt.toString(), beforeAt.toString(), beforeId))
        }
        return readableDatabase.query("calls", LIST_COLUMNS,
            where.takeIf { it.isNotEmpty() }?.joinToString(" AND "), arguments.toTypedArray(),
            null, null, "at DESC, id DESC", "60").use { cursor ->
            JSONArray().apply { while (cursor.moveToNext()) put(cursor.record(false)) }
        }
    }

    fun stats(today: Long): JSONObject {
        return readableDatabase.rawQuery("""
            SELECT count(CASE WHEN at >= ? AND outcome IN ('answered','missed','ended') THEN 1 END),
                   count(CASE WHEN at >= ? AND outcome = 'missed' THEN 1 END),
                   count(CASE WHEN callback_done = 0 AND summary LIKE '%"callback_requested":true%' THEN 1 END)
            FROM calls
        """.trimIndent(), arrayOf(today.toString(), today.toString())).use {
            it.moveToFirst()
            JSONObject().put("calls", it.getInt(0)).put("missed", it.getInt(1)).put("callbacks", it.getInt(2))
        }
    }

    fun detail(id: String): JSONObject? = readableDatabase.query("calls", null, "id = ?", arrayOf(id),
        null, null, null).use { if (it.moveToFirst()) it.record(true) else null }

    fun deleteTranscript(id: String): Boolean = update(id) { putNull("transcript") }

    fun completeCallback(id: String): Boolean = update(id, "summary IS NOT NULL") { put("callback_done", 1) }

    fun delete(id: String) { writableDatabase.delete("calls", "id = ?", arrayOf(id)) }
    fun clear() { writableDatabase.delete("calls", null, null) }

    private fun update(id: String, guard: String = "1 = 1", block: ContentValues.() -> Unit): Boolean =
        writableDatabase.update("calls", ContentValues().apply(block), "id = ? AND $guard", arrayOf(id)) == 1

    private fun Cursor.record(includeTranscript: Boolean): JSONObject {
        fun text(column: String): String? = getString(getColumnIndexOrThrow(column))
        fun long(column: String): Long = getLong(getColumnIndexOrThrow(column))
        val entry = JSONObject().put("id", text("id")).put("name", text("name")).put("number", text("number"))
            .put("at", long("at")).put("duration", long("duration")).put("outcome", text("outcome"))
            .put("mode", text("mode")).put("processing", text("processing")).put("failure", text("failure"))
            .put("callbackDone", long("callback_done") == 1L)
        text("summary")?.let { entry.put("summary", JSONObject(it)) }
        if (includeTranscript) text("transcript")?.let { entry.put("transcript", it) }
        return entry
    }

    private companion object {
        val LIST_COLUMNS = arrayOf("id", "name", "number", "at", "duration", "outcome", "mode",
            "processing", "summary", "failure", "callback_done")
    }
}
