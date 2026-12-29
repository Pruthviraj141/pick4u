package com.pruthviraj.callassistant

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.media.AudioManager
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.text.InputType
import android.widget.EditText
import androidx.activity.result.ActivityResult
import com.getcapacitor.JSObject
import com.getcapacitor.Plugin
import com.getcapacitor.PluginCall
import com.getcapacitor.PluginMethod
import com.getcapacitor.annotation.ActivityCallback
import com.getcapacitor.annotation.CapacitorPlugin
import com.getcapacitor.annotation.Permission
import com.getcapacitor.annotation.PermissionCallback
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executor

@CapacitorPlugin(name = "MessageAssistant", permissions = [
    Permission(alias = "microphone", strings = [Manifest.permission.RECORD_AUDIO]),
])
class MessageAssistantPlugin : Plugin() {
    private data class Draft(val token: String, val file: File, val label: String, val mode: String)
    private lateinit var runtime: MessageRuntime
    private val handler = Handler(Looper.getMainLooper())
    private var draft: Draft? = null
    private var recorder: MediaRecorder? = null
    private var recordingFile: File? = null
    private var picking = false
    private var destroyed = false
    private var tts: TextToSpeech? = null
    private var speechReady = false
    private var pendingPreview: PluginCall? = null
    private val timeout = Runnable { finishRecording(keep = true) }
    private val expire = Runnable { clearDraft() }
    private val observer = { handler.post { notifyListeners("historyChanged", JSObject()) }; Unit }
    private val callObserver: () -> Unit = {
        if (recorder != null && AssistantInCallService.current?.preferredCall() != null) finishRecording(false)
    }

    override fun load() {
        runtime = MessageRuntime.get(context)
        runtime.addObserver(observer)
    }

    override fun handleOnPause() {
        finishRecording(false)
        tts?.stop()
        pendingPreview?.reject("Voice preview was interrupted.")
        pendingPreview = null
    }

    override fun handleOnDestroy() {
        destroyed = true
        runtime.removeObserver(observer)
        finishRecording(false)
        clearDraft()
        pendingPreview?.reject("Voice preview was closed.")
        pendingPreview = null
        tts?.shutdown()
        tts = null
    }

    override fun handleOnNewIntent(intent: Intent) {
        if (intent.hasExtra(SUMMARY_RECORD)) notifyListeners("summaryLink", JSObject(), true)
    }

    @PluginMethod
    fun getSummaryTarget(call: PluginCall) = main {
        val id = activity.intent.getStringExtra(SUMMARY_RECORD)
        activity.intent.removeExtra(SUMMARY_RECORD)
        call.resolve(JSObject().put("id", id))
    }

    @PluginMethod
    fun getPreferences(call: PluginCall) = work(call) { runtime.preferences() }

    @PluginMethod
    fun savePreferences(call: PluginCall) = work(call) {
        val owner = call.getString("owner").orEmpty().trim().take(60)
        val language = call.getString("language")?.takeIf { it in setOf("en", "hi", "mr") }
        val theme = call.getString("theme")?.takeIf { it in setOf("system", "light", "dark") }
        val retention = call.getInt("retention")?.takeIf { it in setOf(7, 30, 90) }
        if (language == null || theme == null || retention == null) throw AssistantFailure("Choose valid assistant settings.")
        val saved = runtime.settings.edit().putString("owner", owner).putString("language", language)
            .putString("theme", theme).putInt("retention", retention)
            .putBoolean("keepTranscript", call.getBoolean("keepTranscript") == true).commit()
        if (!saved) throw AssistantFailure("Android could not save these settings.")
        runtime.prune()
        runtime.changed()
        runtime.preferences()
    }

    @PluginMethod
    fun capabilities(call: PluginCall) = work(call) {
        val events = AssistantSettings(context).recentEvents()
        fun observed(type: String) = (0 until events.length()).any { events.optJSONObject(it)?.optString("type") == type }
        val media = CellularMedia()
        JSONObject().put("incomingObserved", observed("incoming"))
            .put("matchingObserved", observed("match")).put("answerObserved", observed("call_active"))
            .put("callerAudioVerified", media.callerAudioVerified).put("remoteSpeechVerified", media.remoteSpeechVerified)
            .put("aiAnswerAvailable", media.canAnswerWithAi)
    }

    @PluginMethod
    fun enterGroqKey(call: PluginCall) = main {
        val input = EditText(activity).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            isSaveEnabled = false
            importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO
            setSingleLine()
            hint = "Groq API key"
        }
        val dialog = AlertDialog.Builder(activity).setTitle("Groq API key").setView(input)
            .setNegativeButton("Cancel") { _, _ -> call.resolve() }
            .setPositiveButton("Save") { _, _ ->
                val key = input.text.toString()
                input.text.clear()
                work(call) {
                    runtime.credentials.save(key)
                    runtime.preferences()
                }
            }.setOnCancelListener { call.resolve() }.create()
        dialog.show()
        dialog.window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
    }

    @PluginMethod
    fun deleteGroqKey(call: PluginCall) = work(call) {
        runtime.credentials.delete()
        runtime.preferences()
    }

    @PluginMethod
    fun testGroq(call: PluginCall) = work(call, runtime.network) {
        GroqClient(runtime.credentials.requireKey()).testConnection()
        JSONObject().put("connected", true)
    }

    @PluginMethod
    fun listHistory(call: PluginCall) = work(call) {
        val today = LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        runtime.prune()
        JSONObject().put("records", runtime.history.history(call.getString("query").orEmpty(),
            call.getString("filter").orEmpty(), call.getData().optLong("beforeAt").takeIf { it > 0 },
            call.getString("beforeId")))
            .put("stats", runtime.history.stats(today))
    }

    @PluginMethod
    fun getRecord(call: PluginCall) = work(call) {
        runtime.history.detail(id(call)) ?: throw AssistantFailure("This history entry is no longer available.")
    }

    @PluginMethod
    fun deleteRecord(call: PluginCall) = work(call) { runtime.delete(id(call)); JSONObject() }

    @PluginMethod
    fun clearHistory(call: PluginCall) = work(call) {
        runtime.clear()
        if (!AssistantSettings(context).clearEvents()) throw AssistantFailure("Android could not clear the call diagnostics.")
        JSONObject()
    }

    @PluginMethod
    fun deleteTranscript(call: PluginCall) = work(call) {
        runtime.history.deleteTranscript(id(call))
        runtime.changed()
        JSONObject()
    }

    @PluginMethod
    fun completeCallback(call: PluginCall) = work(call) {
        runtime.history.completeCallback(id(call))
        runtime.changed()
        JSONObject()
    }

    @PluginMethod
    fun callBack(call: PluginCall) {
        runtime.disk.execute {
            try {
                val id = id(call)
                val record = runtime.history.detail(id)
                val number = record?.optString("number")?.let(NumberNormalizer::normalize)
                    ?: throw AssistantFailure("This call has no verified callback number.")
                main {
                    try {
                        activity.startActivity(SummaryNotifications.callbackIntent(context, id, number))
                        call.resolve()
                    } catch (_: Exception) { call.reject("Android could not open the dialpad.") }
                }
            } catch (e: Exception) { reject(call, e) }
        }
    }

    @PluginMethod
    fun pickAudio(call: PluginCall) = main {
        if (picking || recorder != null) {
            call.reject("Finish selecting or recording audio first.")
            return@main
        }
        clearDraft()
        picking = true
        try {
            startActivityForResult(call, Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("audio/*").putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("audio/*", "video/mp4", "video/webm")), "audioPicked")
        } catch (_: Exception) {
            picking = false
            call.reject("Android could not open the audio file picker.")
        }
    }

    @ActivityCallback
    private fun audioPicked(call: PluginCall?, result: ActivityResult) {
        val uri = result.data?.data
        if (call == null || result.resultCode != Activity.RESULT_OK || uri?.scheme != "content") {
            picking = false
            call?.resolve(JSObject().put("cancelled", true))
            return
        }
        runtime.disk.execute {
            try {
                val (file, name) = runtime.copyAudio(uri)
                main {
                    picking = false
                    if (destroyed) file.delete()
                    else call.resolve(installDraft(file, name, "import"))
                }
            } catch (e: Exception) {
                main { picking = false }
                reject(call, e)
            }
        }
    }

    @PluginMethod
    fun discardAudio(call: PluginCall) = main { clearDraft(); call.resolve() }

    @PluginMethod
    fun submitAudio(call: PluginCall) = main {
        val source = draft
        if (call.getBoolean("consent") != true || source == null || source.token != call.getString("token")) {
            call.reject("Choose a recording and confirm permission to send it to Groq.")
            return@main
        }
        handler.removeCallbacks(expire)
        draft = null
        work(call) {
            try {
                JSONObject().put("id", runtime.process(source.file, call.getString("callId"), source.mode))
            } catch (e: Exception) {
                source.file.delete()
                throw e
            }
        }
    }

    @PluginMethod
    fun startMicTest(call: PluginCall) = main {
        if (call.getBoolean("consent") != true) call.reject("Confirm before starting the microphone test.")
        else if (!context.hasPermission(Manifest.permission.RECORD_AUDIO)) {
            requestPermissionForAlias("microphone", call, "micPermissionResult")
        } else beginRecording(call)
    }

    @PermissionCallback
    private fun micPermissionResult(call: PluginCall?) {
        if (call == null) return
        if (!context.hasPermission(Manifest.permission.RECORD_AUDIO)) {
            call.reject("Microphone access was denied. Allow Microphone in Android app permissions to run this test.")
        } else beginRecording(call)
    }

    @Suppress("DEPRECATION")
    private fun beginRecording(call: PluginCall) {
        if (!runtime.ready || recorder != null || picking ||
            AssistantInCallService.current?.preferredCall() != null ||
            context.getSystemService(AudioManager::class.java)?.mode != AudioManager.MODE_NORMAL) {
            call.reject("The microphone test needs the foreground app and an idle audio route.")
            return
        }
        clearDraft()
        tts?.stop()
        val file = runtime.temporary("m4a")
        try {
            val next = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else MediaRecorder()
            recorder = next
            recordingFile = file
            next.setAudioSource(MediaRecorder.AudioSource.MIC)
            next.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            next.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            next.setAudioChannels(1)
            next.setAudioSamplingRate(16000)
            next.setAudioEncodingBitRate(32000)
            next.setMaxDuration(21000)
            next.setOutputFile(file.absolutePath)
            next.prepare()
            next.start()
            AssistantInCallService.observe(callObserver)
            handler.postDelayed(timeout, 20000)
            call.resolve()
        } catch (_: Exception) {
            finishRecording(false)
            call.reject("Android could not start the microphone test.")
        }
    }

    @PluginMethod
    fun stopMicTest(call: PluginCall) = main {
        val result = finishRecording(keep = true)
        if (result == null) call.reject("No usable microphone recording was made.")
        else call.resolve(result)
    }

    @PluginMethod
    fun cancelMicTest(call: PluginCall) = main { finishRecording(false); call.resolve() }

    private fun finishRecording(keep: Boolean): JSObject? {
        val active = recorder ?: return null
        recorder = null
        val file = recordingFile
        recordingFile = null
        handler.removeCallbacks(timeout)
        AssistantInCallService.stopObserving(callObserver)
        val stopped = runCatching { active.stop() }.isSuccess
        runCatching { active.release() }
        val result = if (keep && stopped && file != null && file.length() > 0) {
            installDraft(file, "Microphone test recording", "microphone")
        } else {
            file?.delete()
            null
        }
        notifyListeners("micFinished", result ?: JSObject().put("cancelled", true))
        return result
    }

    @PluginMethod
    fun previewVoice(call: PluginCall) = main {
        if (recorder != null || AssistantInCallService.current?.preferredCall() != null ||
            context.getSystemService(AudioManager::class.java)?.mode != AudioManager.MODE_NORMAL) {
            call.reject("Play the voice preview when the phone and microphone test are idle.")
            return@main
        }
        if (speechReady) playPreview(call)
        else if (pendingPreview != null) call.reject("Android is starting the installed voice.")
        else {
            pendingPreview = call
            tts = TextToSpeech(context) { result ->
                handler.post {
                    val pending = pendingPreview
                    pendingPreview = null
                    speechReady = result == TextToSpeech.SUCCESS
                    if (speechReady && pending != null) playPreview(pending)
                    else {
                        speechReady = false
                        tts?.shutdown()
                        tts = null
                        pending?.reject("No Android text-to-speech engine is available.")
                    }
                }
            }
        }
    }

    private fun playPreview(call: PluginCall) {
        val language = call.getString("language")?.takeIf { it in setOf("en", "hi", "mr") }
            ?: runtime.settings.getString("language", "en").orEmpty()
        val owner = call.getString("owner").orEmpty().trim().take(60)
        val engine = tts ?: return call.reject("No Android text-to-speech engine is available.")
        val locale = Locale.forLanguageTag(if (language == "en") "en-IN" else "$language-IN")
        val hour = LocalTime.now().hour
        val period = if (hour < 12) 0 else if (hour < 18) 1 else 2
        val name = owner.ifEmpty { when (language) { "hi" -> "फ़ोन के मालिक"; "mr" -> "फोनचे मालक"; else -> "the phone owner" } }
        val greeting = when (language) {
            "hi" -> listOf("सुप्रभात", "नमस्कार", "शुभ संध्या")[period] +
                "। मैं $name का स्वचालित सहायक हूँ। क्या मैं आपकी अनुमति से आपका संदेश लिखकर उसका सार भेज सकता हूँ?"
            "mr" -> listOf("शुभ सकाळ", "नमस्कार", "शुभ संध्याकाळ")[period] +
                ". मी $name यांचा स्वयंचलित सहाय्यक आहे. तुमच्या परवानगीने मी तुमचा संदेश लिहून त्याचा सारांश पाठवू का?"
            else -> listOf("Good morning", "Good afternoon", "Good evening")[period] +
                ". I’m the automated assistant for $name. May I transcribe your message and share a summary?"
        }
        val phrases = when (language) {
            "hi" -> mapOf("reason" to "आप किस बारे में संदेश छोड़ना चाहेंगे?",
                "repeat" to "क्या आप इसे एक बार फिर कह सकते हैं?",
                "callback" to "क्या आप चाहते हैं कि फ़ोन के मालिक आपको वापस कॉल करें?",
                "goodbye" to "आपका धन्यवाद। आपका संदेश पहुँचा दिया जाएगा।")
            "mr" -> mapOf("reason" to "तुम्हाला कोणत्या विषयावर संदेश द्यायचा आहे?",
                "repeat" to "कृपया ते पुन्हा सांगाल का?",
                "callback" to "फोनच्या मालकांनी तुम्हाला परत फोन करावा का?",
                "goodbye" to "धन्यवाद. तुमचा संदेश पोहोचवला जाईल.")
            else -> mapOf("reason" to "What would you like to leave a message about?",
                "repeat" to "Could you repeat that, please?",
                "callback" to "Would you like the phone owner to call you back?",
                "goodbye" to "Thank you. I’ll pass your message along. Goodbye.")
        }
        val phrase = phrases[call.getString("phrase")] ?: greeting
        if (engine.setLanguage(locale) < 0) {
            call.reject("Install an Android voice for that language in your text-to-speech settings.")
            return
        }
        val localVoice = engine.voices?.filter { !it.isNetworkConnectionRequired && it.locale.language == locale.language }
            ?.maxByOrNull { if (it.locale.country == locale.country) 1 else 0 }
        if (localVoice == null || engine.setVoice(localVoice) != TextToSpeech.SUCCESS ||
            engine.speak(phrase, TextToSpeech.QUEUE_FLUSH, null, "assistant-preview") != TextToSpeech.SUCCESS) {
            call.reject("Install an offline Android voice for that language.")
        } else call.resolve()
    }

    private fun installDraft(file: File, label: String, mode: String): JSObject {
        if (draft != null) clearDraft()
        val next = Draft(UUID.randomUUID().toString(), file, label, mode)
        draft = next
        handler.postDelayed(expire, 300_000)
        return JSObject().put("token", next.token).put("label", label).put("mode", mode)
    }

    private fun clearDraft() {
        handler.removeCallbacks(expire)
        val previous = draft ?: return
        draft = null
        previous.file.delete()
        notifyListeners("draftCleared", JSObject())
    }

    private fun id(call: PluginCall): String = call.getString("id")?.takeIf { it.length == 36 }
        ?: throw AssistantFailure("This history entry is unavailable.")

    private fun main(action: () -> Unit) { handler.post { action() } }

    private fun work(call: PluginCall, executor: Executor = runtime.disk, action: () -> JSONObject) {
        executor.execute {
            try { call.resolve(JSObject.fromJSONObject(action())) }
            catch (e: Exception) { reject(call, e) }
        }
    }

    private fun reject(call: PluginCall, error: Exception) {
        call.reject(if (error is AssistantFailure) error.message.orEmpty() else "Android could not complete this action.")
    }
}
