package com.pruthviraj.callassistant

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executors

internal class MessageRuntime private constructor(private val context: Context) {
    val credentials = GroqCredentials(context)
    val history = CallHistory(context)
    val disk = Executors.newSingleThreadExecutor()
    val network = Executors.newSingleThreadExecutor()
    val settings = context.getSharedPreferences("assistant_preferences", Context.MODE_PRIVATE)
    private val notifications = SummaryNotifications(context)
    private val audioDir = File(context.cacheDir, "assistant_audio")
    private val observers = CopyOnWriteArraySet<() -> Unit>()
    private var active = false
    @Volatile var ready = false
        private set

    init {
        disk.execute {
            audioDir.mkdirs()
            audioDir.listFiles()?.forEach { it.delete() }
            runCatching {
                history.recoverInterrupted()
                prune()
                ready = true
            }
        }
    }

    fun addObserver(observer: () -> Unit) { observers.add(observer) }
    fun removeObserver(observer: () -> Unit) { observers.remove(observer) }
    fun changed() { observers.forEach { it() } }

    fun preferences(): JSONObject = JSONObject()
        .put("owner", settings.getString("owner", "").orEmpty())
        .put("language", settings.getString("language", "en"))
        .put("theme", settings.getString("theme", "system"))
        .put("retention", settings.getInt("retention", 30))
        .put("keepTranscript", settings.getBoolean("keepTranscript", false))
        .put("groqConfigured", credentials.configured())

    fun finalize(call: CallHistory.CallMetadata) {
        disk.execute {
            runCatching {
                prune()
                history.saveCall(call)
                changed()
            }
        }
    }

    @Synchronized
    fun prune() {
        if (history.prune(settings.getInt("retention", 30)) > 0) {
            runCatching { notifications.cancelDeleted { history.detail(it) == null } }
        }
    }

    @Synchronized
    fun delete(id: String) {
        history.delete(id)
        notifications.cancel(id)
        changed()
    }

    @Synchronized
    fun clear() {
        history.clear()
        notifications.clear()
        changed()
    }

    fun copyAudio(uri: Uri): Pair<File, String> {
        val resolver = context.contentResolver
        var displayName = "Selected recording"
        var length: Long? = null
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
            ?.use {
                if (it.moveToFirst()) {
                    displayName = it.getString(0)?.take(160) ?: displayName
                    if (!it.isNull(1)) length = it.getLong(1)
                }
            }
        if (length?.let { it > MAX_BYTES } == true) throw AssistantFailure("Choose a recording under 25 MB.")
        val mime = resolver.getType(uri)?.lowercase()
        val suppliedExtension = displayName.substringAfterLast('.', "").lowercase()
        val extension = suppliedExtension.takeIf { it in FORMATS }
            ?: MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)?.takeIf { it in FORMATS }
            ?: throw AssistantFailure("Choose a WAV, MP3, M4A, OGG, FLAC, MP4, MPEG or WebM recording.")
        val file = temporary(extension)
        try {
            val input = resolver.openInputStream(uri) ?: throw AssistantFailure("Android could not open the recording.")
            input.use { source ->
                file.outputStream().use { output ->
                    val buffer = ByteArray(32768)
                    var total = 0
                    while (true) {
                        val count = source.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > MAX_BYTES) throw AssistantFailure("Choose a recording under 25 MB.")
                        output.write(buffer, 0, count)
                    }
                    if (total == 0) throw AssistantFailure("The selected recording is empty.")
                }
            }
            return file to displayName
        } catch (error: Exception) {
            file.delete()
            throw error
        }
    }

    fun temporary(extension: String) = File(audioDir, "${UUID.randomUUID()}.$extension")

    @Synchronized
    fun process(file: File, target: String?, mode: String): String {
        if (active) throw AssistantFailure("Wait for the current recording to finish.")
        val client = GroqClient(credentials.requireKey())
        val session = AssistantSession().apply { startImport() }
        val id = history.claim(target, mode)
        val keepTranscript = settings.getBoolean("keepTranscript", false)
        active = true
        changed()
        network.execute {
            try {
                val transcript = client.transcribe(file)
                file.delete()
                if (!history.summarizing(id)) {
                    session.move(AssistantStage.CANCELLED)
                    return@execute
                }
                changed()
                val summary = client.summarize(transcript)
                synchronized(this) {
                    if (history.complete(id, summary, transcript.text.takeIf { keepTranscript })) {
                        session.move(AssistantStage.COMPLETED)
                        history.detail(id)?.let { runCatching { notifications.show(it) } }
                    } else {
                        session.move(AssistantStage.CANCELLED)
                    }
                }
            } catch (failure: Exception) {
                if (session.stage == AssistantStage.PROCESSING) session.move(AssistantStage.FAILED)
                history.fail(id, if (failure is AssistantFailure) failure.message.orEmpty()
                    else "The recording could not be processed. Select it again to retry.")
            } finally {
                file.delete()
                synchronized(this) { active = false }
                changed()
            }
        }
        return id
    }

    companion object {
        private const val MAX_BYTES = 24_900_000
        private val FORMATS = setOf("wav", "mp3", "m4a", "ogg", "flac", "mp4", "mpeg", "mpga", "webm")
        @Volatile private var instance: MessageRuntime? = null
        fun get(context: Context): MessageRuntime =
            instance ?: synchronized(this) {
                instance ?: MessageRuntime(context.applicationContext).also { instance = it }
            }
    }
}

/** Automatic AI answering requires verified capture, delivery, and a consent-capable transport. */
internal data class CellularMedia(
    val callerAudioVerified: Boolean = false,
    val remoteSpeechVerified: Boolean = false,
    val consentTransportAvailable: Boolean = false,
) {
    val canAnswerWithAi: Boolean
        get() = callerAudioVerified && remoteSpeechVerified && consentTransportAvailable
}
