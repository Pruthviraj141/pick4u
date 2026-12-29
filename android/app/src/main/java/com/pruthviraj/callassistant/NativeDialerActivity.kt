package com.pruthviraj.callassistant

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.telecom.Call
import android.telecom.TelecomManager
import android.telephony.TelephonyManager
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import com.pruthviraj.callassistant.NativeCallViews.callPage
import com.pruthviraj.callassistant.NativeCallViews.control
import com.pruthviraj.callassistant.NativeCallViews.dp
import com.pruthviraj.callassistant.NativeCallViews.fieldBackground
import com.pruthviraj.callassistant.NativeCallViews.keypad
import com.pruthviraj.callassistant.NativeCallViews.label
import com.pruthviraj.callassistant.NativeCallViews.row

class NativeDialerActivity : Activity() {
    private lateinit var number: EditText
    private var outgoingRequested = false
    private val observer: () -> Unit = {
        val service = AssistantInCallService.current
        if (outgoingRequested && service != null && service.visibleCalls().any {
                it.details.callDirection == Call.Details.DIRECTION_OUTGOING
            }
        ) {
            outgoingRequested = false
            service.openCurrentCall()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        val content = callPage()
        content.isFocusableInTouchMode = true
        content.label("Dial a number", 28f, prominent = true)
        number = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_PHONE
            textSize = 27f
            hint = "Phone number"
            setTextColor(NativeCallViews.text)
            setHintTextColor(NativeCallViews.secondary)
            background = fieldBackground()
            filters = arrayOf(InputFilter.LengthFilter(40))
            setPadding(dp(12), dp(14), dp(12), dp(14))
            gravity = Gravity.CENTER
            contentDescription = "Phone number"
        }
        content.addView(number, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(20) })
        content.keypad { digit -> replaceSelection(digit.toString()) }
        val edit = content.row()
        edit.control("+") { replaceSelection("+") }
        edit.control("Delete") {
            val text = number.text
            val start = number.selectionStart.coerceIn(0, text.length)
            val end = number.selectionEnd.coerceIn(0, text.length)
            if (start != end) text.delete(minOf(start, end), maxOf(start, end))
            else if (start > 0) text.delete(start - 1, start)
        }
        content.control("Call", NativeCallViews.positive) { placeCall() }
        content.control("Current call") {
            val service = AssistantInCallService.current
            if (service?.preferredCall() == null) showMessage("No call in progress.")
            else service.openCurrentCall()
        }
        setNumber(savedInstanceState?.getString("number") ?: incomingNumber(intent))
        content.requestFocus()
    }

    override fun onStart() {
        super.onStart()
        AssistantInCallService.observe(observer)
        observer()
    }

    override fun onStop() {
        AssistantInCallService.stopObserving(observer)
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        setNumber(incomingNumber(intent))
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("number", number.text.toString())
        super.onSaveInstanceState(outState)
    }

    @Suppress("DEPRECATION")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == CALL_PERMISSION && !hasPermission(Manifest.permission.CALL_PHONE)) {
            showMessage("Android blocked phone calls. Enable Phone permission or restore your default phone app.")
        }
    }

    private fun placeCall() {
        val raw = number.text.toString().trim()
        if (!DIAL_CHARACTERS.matches(raw)) {
            showMessage("Enter a valid phone number.")
            return
        }
        val digits = raw.filter { it in '0'..'9' || it == '+' || it == '*' || it == '#' }
        if (digits.none { it in '0'..'9' }) {
            showMessage("Enter a phone number.")
            return
        }
        val uri = Uri.fromParts("tel", digits, null)
        val telecom = getSystemService(TelecomManager::class.java)
        if (!isDialer()) {
            val fallback = telecom?.defaultDialerPackage?.takeIf { it != packageName }
            val settings = Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)
            runCatching {
                if (fallback != null) startActivity(Intent(Intent.ACTION_DIAL, uri).setPackage(fallback))
                else startActivity(settings)
            }.onFailure { showMessage("Open Android’s default phone app to place the call.") }
            return
        }
        if (!hasPermission(Manifest.permission.CALL_PHONE)) {
            val emergency = runCatching {
                getSystemService(TelephonyManager::class.java)?.isEmergencyNumber(digits) == true
            }.getOrDefault(false)
            val systemDialer = telecom?.systemDialerPackage?.takeIf { it != packageName }
            if (emergency && systemDialer != null) {
                runCatching { startActivity(Intent(Intent.ACTION_DIAL, uri).setPackage(systemDialer)) }
                    .onFailure { showMessage("Use Android’s emergency dialler to place the call.") }
                return
            }
            requestPermissions(arrayOf(Manifest.permission.CALL_PHONE), CALL_PERMISSION)
            return
        }
        outgoingRequested = true
        try {
            requireNotNull(telecom).placeCall(
                uri, Bundle().apply {
                    putInt(TelecomManager.EXTRA_START_CALL_WITH_VIDEO_STATE, android.telecom.VideoProfile.STATE_AUDIO_ONLY)
                },
            )
        } catch (_: RuntimeException) {
            outgoingRequested = false
            showMessage("Android could not place this call.")
        }
    }

    private fun replaceSelection(value: String) {
        val editable = number.text
        val start = number.selectionStart.coerceIn(0, editable.length)
        val end = number.selectionEnd.coerceIn(0, editable.length)
        editable.replace(minOf(start, end), maxOf(start, end), value)
    }

    private fun setNumber(value: String) {
        number.setText(value)
        number.setSelection(number.length())
    }

    private fun incomingNumber(intent: Intent): String =
        intent.data?.takeIf { intent.action == Intent.ACTION_DIAL && it.scheme == "tel" }
            ?.schemeSpecificPart?.takeIf { it.length <= 40 && DIAL_CHARACTERS.matches(it) }.orEmpty()

    private fun showMessage(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    private companion object {
        const val CALL_PERMISSION = 71
        val DIAL_CHARACTERS = Regex("[+]?[0-9*#(). -]{1,40}")
    }
}
