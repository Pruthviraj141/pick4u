package com.pruthviraj.callassistant

import android.content.Intent
import android.content.SharedPreferences
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.CallEndpoint
import android.telecom.Connection
import android.telecom.InCallService
import android.telecom.PhoneAccount
import android.telecom.TelecomManager
import android.telecom.VideoProfile
import android.telephony.TelephonyManager
import java.util.UUID

@Suppress("DEPRECATION") // Call state and audio-route compatibility on Android 10–13.
class AssistantInCallService : InCallService() {
    private class TrackedCall(val callback: Call.Callback) {
        val id: String = UUID.randomUUID().toString()
        val gate = AnswerGate()
        val aiSession = AssistantSession()
        var evaluated = false
        var pending: Runnable? = null
        var confirmationTimeout: Runnable? = null
        var confirmationNumber: String? = null
        var lastNotificationState: Int? = null
        var diagnosticAnswered = false
        var everActive = false
        var endedAt = 0L
    }

    private val handler = Handler(Looper.getMainLooper())
    private val tracked = linkedMapOf<Call, TrackedCall>()
    private lateinit var settings: AssistantSettings
    private lateinit var notifications: CallNotifications
    private var roleUnavailableRecorded = false
    private val changeListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        revalidatePending()
    }

    internal var muted = false
        private set
    private var legacyAudio: CallAudioState? = null
    private var audioEndpoints: List<CallEndpoint> = emptyList()
    private var currentEndpoint: CallEndpoint? = null
    private var previousEndpoint: CallEndpoint? = null
    private var previousLegacyRoute: Int? = null

    internal val speakerOn: Boolean
        get() = if (Build.VERSION.SDK_INT >= 34) {
            currentEndpoint?.endpointType == CallEndpoint.TYPE_SPEAKER
        } else {
            legacyAudio?.route == CallAudioState.ROUTE_SPEAKER
        }

    internal val speakerAvailable: Boolean
        get() = if (Build.VERSION.SDK_INT >= 34) {
            audioEndpoints.any { it.endpointType == CallEndpoint.TYPE_SPEAKER } &&
                audioEndpoints.any { it.endpointType != CallEndpoint.TYPE_SPEAKER }
        } else {
            val routes = legacyAudio?.supportedRouteMask ?: 0
            routes and CallAudioState.ROUTE_SPEAKER != 0 &&
                routes and CallAudioState.ROUTE_SPEAKER.inv() != 0
        }

    override fun onCreate() {
        super.onCreate()
        settings = AssistantSettings(this)
        notifications = CallNotifications(this)
        settings.observe(changeListener)
    }

    override fun onCallAdded(call: Call) {
        super.onCallAdded(call)
        current = this
        if (tracked.containsKey(call)) return
        val callback = object : Call.Callback() {
            override fun onStateChanged(call: Call, state: Int) = refresh(call)
            override fun onDetailsChanged(call: Call, details: Call.Details) = refresh(call)
            override fun onParentChanged(call: Call, parent: Call?) = refresh(call)
            override fun onChildrenChanged(call: Call, children: List<Call>) = refresh(call)
            override fun onCallDestroyed(call: Call) = forget(call)
        }
        tracked[call] = TrackedCall(callback)
        call.registerCallback(callback, handler)
        refresh(call)
    }

    override fun onCallRemoved(call: Call) {
        forget(call)
        super.onCallRemoved(call)
    }

    override fun onBringToForeground(showDialpad: Boolean) {
        val preferred = preferredCall() ?: return
        val id = tracked[preferred]?.id ?: return
        runCatching { startActivity(callScreenIntent(this, id, preferred.isRinging(), showDialpad)) }
    }

    override fun onCallAudioStateChanged(audioState: CallAudioState) {
        if (Build.VERSION.SDK_INT < 34) {
            legacyAudio = audioState
            muted = audioState.isMuted
            publish()
        }
    }

    override fun onCallEndpointChanged(callEndpoint: CallEndpoint) {
        currentEndpoint = callEndpoint
        publish()
    }

    override fun onAvailableCallEndpointsChanged(availableEndpoints: List<CallEndpoint>) {
        audioEndpoints = availableEndpoints
        publish()
    }

    override fun onMuteStateChanged(isMuted: Boolean) {
        muted = isMuted
        publish()
    }

    override fun onUnbind(intent: Intent): Boolean {
        releaseCalls()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        settings.stopObserving(changeListener)
        releaseCalls()
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    internal fun findCall(id: String?): Call? =
        tracked.entries.firstOrNull { it.value.id == id && it.key.isDialerVisible() }?.key

    internal fun idFor(call: Call): String? = tracked[call]?.id

    internal fun visibleCalls(): List<Call> = tracked.keys.filter { it.isDialerVisible() }

    internal fun preferredCall(): Call? {
        val visible = visibleCalls()
        return visible.firstOrNull { it.isRinging() }
            ?: visible.firstOrNull { it.telecomState() == Call.STATE_ACTIVE }
            ?: visible.firstOrNull()
    }

    internal fun openCurrentCall() {
        onBringToForeground(false)
    }

    internal fun manualAnswer(id: String?) {
        val call = findCall(id)?.takeIf { it.isRinging() } ?: return
        val item = tracked[call] ?: return
        cancelPending(item, "Manual answer")
        failConfirmation(item, "User answered manually before confirmation")
        runCatching { call.answer(VideoProfile.STATE_AUDIO_ONLY) }
    }

    internal fun manualDecline(id: String?) {
        val call = findCall(id)?.takeIf { it.isRinging() } ?: return
        val item = tracked[call] ?: return
        cancelPending(item, "Manual decline")
        failConfirmation(item, "User declined before confirmation")
        runCatching { call.reject(false, null) }
    }

    internal fun manualEnd(id: String?) {
        val call = findCall(id) ?: return
        if (call.isRinging()) manualDecline(id)
        else runCatching { call.disconnect() }
    }

    internal fun toggleSpeaker() {
        if (!speakerAvailable) return
        if (Build.VERSION.SDK_INT >= 34) {
            val endpoint = if (speakerOn) {
                audioEndpoints.firstOrNull { it.identifier == previousEndpoint?.identifier }
                    ?: audioEndpoints.firstOrNull { it.endpointType == CallEndpoint.TYPE_EARPIECE }
                    ?: audioEndpoints.firstOrNull { it.endpointType != CallEndpoint.TYPE_SPEAKER }
            } else {
                previousEndpoint = currentEndpoint
                audioEndpoints.firstOrNull { it.endpointType == CallEndpoint.TYPE_SPEAKER }
            } ?: return
            requestCallEndpointChange(endpoint, mainExecutor, object :
                android.os.OutcomeReceiver<Void, android.telecom.CallEndpointException> {
                override fun onResult(result: Void?) = Unit
                override fun onError(error: android.telecom.CallEndpointException) {
                    android.widget.Toast.makeText(
                        this@AssistantInCallService, "Audio route unavailable", android.widget.Toast.LENGTH_SHORT,
                    ).show()
                }
            })
        } else {
            val audio = legacyAudio ?: return
            val route = if (speakerOn) {
                previousLegacyRoute?.takeIf { audio.supportedRouteMask and it != 0 }
                    ?: CallAudioState.ROUTE_WIRED_OR_EARPIECE
            } else {
                previousLegacyRoute = audio.route
                CallAudioState.ROUTE_SPEAKER
            }
            setAudioRoute(route)
        }
    }

    private fun refresh(call: Call) {
        val item = tracked[call] ?: return
        val state = call.telecomState()
        if (state == Call.STATE_ACTIVE || state == Call.STATE_HOLDING) item.everActive = true
        if (state == Call.STATE_DISCONNECTED) item.endedAt = System.currentTimeMillis()
        if (item.confirmationTimeout != null) {
            when (state) {
                Call.STATE_ACTIVE -> {
                    val number = item.confirmationNumber
                    item.diagnosticAnswered = true
                    clearConfirmation(item)
                    settings.record("call_active", number, "Active after automatic answer attempt")
                }
                Call.STATE_DISCONNECTED, Call.STATE_DISCONNECTING ->
                    failConfirmation(item, "Call ended before it became active")
            }
        }
        revalidatePending()

        if (!call.isManagedByDialer()) {
            cancelPending(item, "Telecom no longer identifies this as a managed call")
            failConfirmation(item, "Call is no longer managed by the dialler")
            notifications.remove(item.id)
            item.lastNotificationState = null
            item.evaluated = true
            publish()
            return
        }

        if (state == Call.STATE_RINGING && !item.evaluated) {
            item.evaluated = true
            val candidate = candidate(call)
            settings.record("incoming", candidate.number)
            val decision = CallDecisionEngine.evaluate(candidate, settings.read())
            item.aiSession.startCellular(requested = settings.read().enabled,
                eligible = decision is CallDecisionEngine.Decision.Eligible, media = CellularMedia())
            when (decision) {
                is CallDecisionEngine.Decision.Eligible -> {
                    if (item.aiSession.stage == AssistantStage.ANSWERING) schedule(call, item, decision)
                    else settings.record("manual_only", candidate.number, "AI audio unavailable")
                }
                is CallDecisionEngine.Decision.Rejected -> {
                    item.gate.cancel()
                    val type = when (decision.reason) {
                        CallDecisionEngine.Rejection.NO_MATCH -> "no_match"
                        CallDecisionEngine.Rejection.ROLE_UNAVAILABLE -> "role_unavailable"
                        else -> "manual_only"
                    }
                    if (type == "role_unavailable") roleUnavailableRecorded = true
                    settings.record(type, candidate.number, decision.reason.name)
                }
            }
        }

        if (item.lastNotificationState != state) {
            val wasRinging = item.lastNotificationState == Call.STATE_RINGING ||
                item.lastNotificationState == Call.STATE_SIMULATED_RINGING
            if (wasRinging && !call.isRinging()) notifications.remove(item.id)
            item.lastNotificationState = state
            if (call.isPresent()) {
                val posted = notifications.show(call, item.id)
                if (!posted && call.isRinging()) {
                    // Telecom binds the default dialler's system service. Try the in-call
                    // surface when app or channel notification access has been blocked.
                    runCatching { startActivity(callScreenIntent(this, item.id, ringing = true)) }
                }
            } else {
                notifications.remove(item.id)
            }
        }
        publish()
    }

    private fun schedule(call: Call, item: TrackedCall, decision: CallDecisionEngine.Decision.Eligible) {
        if (!item.gate.schedule(decision)) return
        settings.record("match", decision.number)
        settings.record("scheduled", decision.number, "${decision.delayMillis / 1000}")
        val attempt = Runnable {
            if (tracked[call] !== item || item.pending == null) return@Runnable
            item.pending = null
            val latest = CallDecisionEngine.evaluate(candidate(call), settings.read())
            if (!item.gate.claim(latest)) {
                settings.record("cancelled", decision.number, "Eligibility changed")
                return@Runnable
            }
            if (!settings.reserveAnswerAttempt(call.details.creationTimeMillis)) {
                settings.record("failed", decision.number, "Attempt already recorded or could not be saved")
                return@Runnable
            }
            if (!CellularMedia().canAnswerWithAi ||
                CallDecisionEngine.evaluate(candidate(call), settings.read()) != decision
            ) {
                settings.record("cancelled", decision.number, "Eligibility changed before Telecom answer")
                return@Runnable
            }
            val timeout = Runnable { failConfirmation(item, "Telecom did not report an active call") }
            item.confirmationNumber = decision.number
            item.confirmationTimeout = timeout
            handler.postDelayed(timeout, 8_000)
            settings.record("attempt", decision.number)
            runCatching { call.answer(VideoProfile.STATE_AUDIO_ONLY) }
                .onFailure { failConfirmation(item, "Telecom rejected the answer request") }
        }
        item.pending = attempt
        handler.postDelayed(attempt, decision.delayMillis)
    }

    private fun candidate(call: Call): CallDecisionEngine.Candidate {
        val details = call.details
        val presentationAllowed = details.handlePresentation == TelecomManager.PRESENTATION_ALLOWED
        val address = details.handle?.takeIf {
            presentationAllowed && it.scheme == "tel" && it.isOpaque && it.fragment == null
        }
        val number = address?.schemeSpecificPart?.let(NumberNormalizer::normalize)
        val telecom = getSystemService(TelecomManager::class.java)
        val account = if (canVerifyPhoneAccount()) {
            details.accountHandle?.let { handle ->
                runCatching { telecom?.getPhoneAccount(handle) }.getOrNull()
            }
        } else null
        val emergencyProperties = Call.Details.PROPERTY_EMERGENCY_CALLBACK_MODE or
            Call.Details.PROPERTY_NETWORK_IDENTIFIED_EMERGENCY_CALL
        val unsupportedProperties = Call.Details.PROPERTY_CONFERENCE or
            Call.Details.PROPERTY_GENERIC_CONFERENCE or Call.Details.PROPERTY_SELF_MANAGED or
            Call.Details.PROPERTY_IS_EXTERNAL_CALL or Call.Details.PROPERTY_RTT or
            Call.Details.PROPERTY_VOIP_AUDIO_MODE or Call.Details.PROPERTY_WIFI or
            Call.Details.PROPERTY_IS_ADHOC_CONFERENCE or Call.Details.PROPERTY_CROSS_SIM or
            Call.Details.PROPERTY_IS_TRANSACTIONAL
        val potentiallyEmergency = number != null && address != null && runCatching {
            val telephony = getSystemService(TelephonyManager::class.java)
            telephony == null || telephony.isEmergencyNumber(number) ||
                telephony.isEmergencyNumber(address.schemeSpecificPart.filter { it == '+' || it in '0'..'9' })
        }.getOrDefault(true)

        val audioMode = runCatching { getSystemService(AudioManager::class.java)?.mode }.getOrNull()
        val callAudioInUse = audioMode != AudioManager.MODE_NORMAL && audioMode != AudioManager.MODE_RINGTONE

        return CallDecisionEngine.Candidate(
            dialerRole = isDialer(),
            ringing = call.telecomState() == Call.STATE_RINGING && tracked.containsKey(call),
            incoming = details.callDirection == Call.Details.DIRECTION_INCOMING,
            cellular = account?.let {
                it.hasCapabilities(PhoneAccount.CAPABILITY_SIM_SUBSCRIPTION) &&
                    !it.hasCapabilities(PhoneAccount.CAPABILITY_SELF_MANAGED)
            } == true,
            presentationAllowed = presentationAllowed,
            number = number,
            emergency = details.callProperties and emergencyProperties != 0 ||
                details.intentExtras?.containsKey(Call.EXTRA_LAST_EMERGENCY_CALLBACK_TIME_MILLIS) == true ||
                details.extras?.containsKey(Call.EXTRA_LAST_EMERGENCY_CALLBACK_TIME_MILLIS) == true ||
                potentiallyEmergency,
            unsupported = details.callProperties and unsupportedProperties != 0 ||
                details.videoState != VideoProfile.STATE_AUDIO_ONLY ||
                call.parent != null || call.children.isNotEmpty(),
            competingCall = callAudioInUse ||
                details.extras?.getBoolean(Connection.EXTRA_ANSWERING_DROPS_FG_CALL) == true ||
                calls.any { it !== call && it.telecomState() != Call.STATE_DISCONNECTED } ||
                tracked.keys.any { it !== call && it.telecomState() != Call.STATE_DISCONNECTED },
        )
    }

    private fun revalidatePending() {
        val isDefault = isDialer()
        if (!isDefault && tracked.isNotEmpty() && !roleUnavailableRecorded) {
            settings.record("role_unavailable")
            roleUnavailableRecorded = true
        } else if (isDefault) {
            roleUnavailableRecorded = false
        }
        tracked.forEach { (call, item) ->
            if (item.pending != null) {
                val decision = CallDecisionEngine.evaluate(candidate(call), settings.read())
                if (!item.gate.isStillEligible(decision)) cancelPending(item, "Eligibility changed")
            }
        }
    }

    private fun cancelPending(item: TrackedCall, reason: String) {
        item.pending?.let(handler::removeCallbacks)
        item.pending = null
        if (item.gate.cancel()) settings.record("cancelled", detail = reason)
    }

    private fun failConfirmation(item: TrackedCall, reason: String) {
        if (item.confirmationTimeout == null) return
        val number = item.confirmationNumber
        clearConfirmation(item)
        settings.record("failed", number, reason)
    }

    private fun clearConfirmation(item: TrackedCall) {
        item.confirmationTimeout?.let(handler::removeCallbacks)
        item.confirmationTimeout = null
        item.confirmationNumber = null
    }

    private fun forget(call: Call) {
        val item = tracked.remove(call) ?: return
        val ended = item.endedAt > 0 || call.telecomState() == Call.STATE_DISCONNECTED
        if (ended && call.isManagedByDialer() &&
            (item.evaluated || item.everActive || call.details.callDirection == Call.Details.DIRECTION_OUTGOING)
        ) {
            val details = call.details
            val at = details.creationTimeMillis.takeIf { it > 0 } ?: System.currentTimeMillis()
            val number = call.presentedNumber()?.let(NumberNormalizer::normalize)
            val connected = details.connectTimeMillis.takeIf { it > 0 }
            val duration = connected?.let { ((item.endedAt.takeIf { end -> end > 0 }
                ?: System.currentTimeMillis()) - it).coerceAtLeast(0) / 1000 } ?: 0
            val outcome = when {
                item.everActive || connected != null -> "answered"
                details.callDirection == Call.Details.DIRECTION_INCOMING -> "missed"
                else -> "ended"
            }
            val identity = if (details.creationTimeMillis > 0)
                UUID.nameUUIDFromBytes("$at|${details.callDirection}|${details.accountHandle}".toByteArray()).toString()
                else item.id
            MessageRuntime.get(this).finalize(CallHistory.CallMetadata(identity,
                call.presentationName().takeIf { number != null && it != call.presentedNumber() },
                number, at, duration, outcome, if (item.diagnosticAnswered) "diagnostic" else "manual"))
        }
        call.unregisterCallback(item.callback)
        cancelPending(item, "Call is no longer available")
        failConfirmation(item, "Call left Telecom before it became active")
        notifications.remove(item.id)
        revalidatePending()
        publish()
    }

    private fun releaseCalls() {
        tracked.keys.toList().forEach(::forget)
        if (current === this) current = null
        publish()
    }

    companion object {
        internal var current: AssistantInCallService? = null
            private set
        private val observers = linkedSetOf<() -> Unit>()

        internal fun observe(observer: () -> Unit) {
            observers.add(observer)
        }

        internal fun stopObserving(observer: () -> Unit) {
            observers.remove(observer)
        }

        private fun publish() {
            observers.toList().forEach { it() }
        }
    }
}

@Suppress("DEPRECATION")
internal fun Call.telecomState(): Int =
    if (Build.VERSION.SDK_INT >= 31) details.state else state

internal fun Call.isRinging(): Boolean =
    telecomState() == Call.STATE_RINGING || telecomState() == Call.STATE_SIMULATED_RINGING

internal fun Call.isPresent(): Boolean = telecomState() != Call.STATE_DISCONNECTED

private fun Call.isManagedByDialer(): Boolean =
    details.callProperties and (Call.Details.PROPERTY_SELF_MANAGED or
        Call.Details.PROPERTY_IS_EXTERNAL_CALL or Call.Details.PROPERTY_IS_TRANSACTIONAL) == 0

private fun Call.isDialerVisible(): Boolean = isPresent() && isManagedByDialer()

internal fun Call.presentedNumber(): String? = details.handle
    ?.takeIf { details.handlePresentation == TelecomManager.PRESENTATION_ALLOWED && it.scheme == "tel" }
    ?.schemeSpecificPart?.takeIf { it.isNotBlank() }

internal fun Call.presentationName(): String {
    val number = presentedNumber()
    if (number == null) return "Unknown caller"
    val contactName = if (Build.VERSION.SDK_INT >= 30) details.contactDisplayName else null
    return contactName?.takeIf { it.isNotBlank() }
        ?: details.callerDisplayName?.takeIf {
            details.callerDisplayNamePresentation == TelecomManager.PRESENTATION_ALLOWED && it.isNotBlank()
        } ?: number
}
