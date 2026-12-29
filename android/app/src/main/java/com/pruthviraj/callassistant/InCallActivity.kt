package com.pruthviraj.callassistant

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.telecom.Call
import android.telecom.PhoneAccountHandle
import android.telecom.PhoneAccountSuggestion
import android.telecom.TelecomManager
import android.telecom.VideoProfile
import android.view.Gravity
import android.widget.Chronometer
import android.widget.LinearLayout
import com.pruthviraj.callassistant.NativeCallViews.callPage
import com.pruthviraj.callassistant.NativeCallViews.control
import com.pruthviraj.callassistant.NativeCallViews.dp
import com.pruthviraj.callassistant.NativeCallViews.keypad
import com.pruthviraj.callassistant.NativeCallViews.label
import com.pruthviraj.callassistant.NativeCallViews.row

/** Native incoming and ongoing call surfaces share one activity as Telecom changes state. */
class InCallActivity : Activity() {
    private val observer: () -> Unit = { render() }
    private val handler = Handler(Looper.getMainLooper())
    private var currentId: String? = null
    private var showKeypad = false
    private var toneCall: Call? = null
    private val stopTone = Runnable { stopDtmf() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        currentId = savedInstanceState?.getString(EXTRA_CALL_ID) ?: intent.getStringExtra(EXTRA_CALL_ID)
        showKeypad = savedInstanceState?.getBoolean(EXTRA_SHOW_KEYPAD)
            ?: intent.getBooleanExtra(EXTRA_SHOW_KEYPAD, false)
        if (savedInstanceState == null) handleNotificationAnswer(intent)
    }

    override fun onStart() {
        super.onStart()
        AssistantInCallService.observe(observer)
        render()
    }

    override fun onStop() {
        AssistantInCallService.stopObserving(observer)
        stopDtmf()
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        currentId = intent.getStringExtra(EXTRA_CALL_ID)
        showKeypad = intent.getBooleanExtra(EXTRA_SHOW_KEYPAD, false)
        handleNotificationAnswer(intent)
        render()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(EXTRA_CALL_ID, currentId)
        outState.putBoolean(EXTRA_SHOW_KEYPAD, showKeypad)
        super.onSaveInstanceState(outState)
    }

    private fun handleNotificationAnswer(intent: Intent) {
        if (intent.action != ACTION_ANSWER_CALL) return
        intent.action = null
        AssistantInCallService.current?.manualAnswer(intent.getStringExtra(EXTRA_CALL_ID))
    }

    private fun render() {
        if (isFinishing) return
        val service = AssistantInCallService.current
        val call = service?.findCall(currentId) ?: service?.preferredCall()
        if (service == null || call == null) {
            finish()
            return
        }
        val id = service.idFor(call) ?: return
        if (currentId != id) {
            stopDtmf()
            showKeypad = false
        }
        currentId = id
        setTurnScreenOn(call.isRinging())
        val content = callPage()
        val state = call.telecomState()
        val name = call.presentationName()
        content.label(
            when {
                call.isRinging() -> "Incoming call"
                state == Call.STATE_ACTIVE -> "Call in progress"
                state == Call.STATE_HOLDING -> "On hold"
                state == Call.STATE_SELECT_PHONE_ACCOUNT -> "Choose a SIM"
                state == Call.STATE_DISCONNECTING -> "Ending call"
                else -> "Calling…"
            }, 16f,
        )
        content.label(name, 30f, prominent = true)
        call.presentedNumber()?.takeIf { it != name }?.let { content.label(it, 17f) }

        if (call.isRinging()) {
            val actions = content.row()
            actions.control("Decline", NativeCallViews.negative) { service.manualDecline(id) }
            val video = call.details.videoState != VideoProfile.STATE_AUDIO_ONLY
            actions.control(if (video) "Answer with audio" else "Answer", NativeCallViews.positive) {
                service.manualAnswer(id)
            }
        } else {
            showOngoing(content, service, call, id, state)
        }

        val otherCalls = service.visibleCalls().filter { it !== call }
        if (otherCalls.isNotEmpty()) {
            content.label("Other calls", 16f)
            otherCalls.forEach { other ->
                val status = when {
                    other.isRinging() -> "Ringing"
                    other.telecomState() == Call.STATE_HOLDING -> "On hold"
                    else -> "In call"
                }
                content.control("$status · ${other.presentationName()}") {
                    currentId = service.idFor(other)
                    showKeypad = false
                    stopDtmf()
                    render()
                }
            }
        }
    }

    private fun showOngoing(
        content: LinearLayout,
        service: AssistantInCallService,
        call: Call,
        id: String,
        state: Int,
    ) {
        val connected = call.details.connectTimeMillis
        if (connected > 0 && (state == Call.STATE_ACTIVE || state == Call.STATE_HOLDING)) {
            content.addView(Chronometer(this).apply {
                base = SystemClock.elapsedRealtime() - (System.currentTimeMillis() - connected).coerceAtLeast(0)
                gravity = Gravity.CENTER
                textSize = 20f
                setTextColor(NativeCallViews.secondary)
                start()
            }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(16) })
        }

        if (state == Call.STATE_SELECT_PHONE_ACCOUNT) showSimChoices(content, call)
        if (state == Call.STATE_ACTIVE || state == Call.STATE_HOLDING) {
            val audio = content.row()
            audio.control(if (service.muted) "Unmute" else "Mute") { service.setMuted(!service.muted) }
            if (service.speakerAvailable) {
                audio.control(if (service.speakerOn) "Speaker on" else "Speaker off") { service.toggleSpeaker() }
            }

            val controls = content.row()
            if (call.details.can(Call.Details.CAPABILITY_HOLD)) {
                controls.control(if (state == Call.STATE_HOLDING) "Resume" else "Hold") {
                    if (call.telecomState() == Call.STATE_HOLDING) call.unhold()
                    else if (call.telecomState() == Call.STATE_ACTIVE) call.hold()
                }
            }
            if (state == Call.STATE_ACTIVE) {
                controls.control(if (showKeypad) "Hide keypad" else "Keypad") {
                    showKeypad = !showKeypad
                    render()
                }
                if (showKeypad) content.keypad { digit -> sendDtmf(call, digit) }
            }
        }
        content.control("End call", NativeCallViews.negative) { service.manualEnd(id) }
            .isEnabled = state != Call.STATE_DISCONNECTING
    }

    @Suppress("DEPRECATION")
    private fun showSimChoices(content: LinearLayout, call: Call) {
        val extras = call.details.extras
        val suggested = extras?.getParcelableArrayList<PhoneAccountSuggestion>(Call.EXTRA_SUGGESTED_PHONE_ACCOUNTS)
            ?.map { it.phoneAccountHandle }.orEmpty()
        val handles = suggested.ifEmpty {
            extras?.getParcelableArrayList<PhoneAccountHandle>(Call.AVAILABLE_PHONE_ACCOUNTS).orEmpty()
        }
        val telecom = getSystemService(TelecomManager::class.java)
        if (handles.isEmpty()) content.label("No SIM was made available by Android.", 16f)
        handles.distinct().forEachIndexed { index, handle ->
            val name = runCatching { telecom?.getPhoneAccount(handle)?.label?.toString() }.getOrNull()
            content.control(name ?: "SIM ${index + 1}") {
                if (call.telecomState() == Call.STATE_SELECT_PHONE_ACCOUNT) {
                    call.phoneAccountSelected(handle, false)
                }
            }
        }
    }

    private fun sendDtmf(call: Call, digit: Char) {
        if (call.telecomState() != Call.STATE_ACTIVE) return
        stopDtmf()
        runCatching { call.playDtmfTone(digit) }.onSuccess {
            toneCall = call
            handler.postDelayed(stopTone, 150)
        }
    }

    private fun stopDtmf() {
        handler.removeCallbacks(stopTone)
        toneCall?.let { runCatching { it.stopDtmfTone() } }
        toneCall = null
    }
}
