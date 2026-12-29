package com.pruthviraj.callassistant

import android.Manifest
import android.app.Activity
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.Settings
import android.telephony.TelephonyManager
import androidx.activity.result.ActivityResult
import com.getcapacitor.JSObject
import com.getcapacitor.Plugin
import com.getcapacitor.PluginCall
import com.getcapacitor.PluginMethod
import com.getcapacitor.annotation.ActivityCallback
import com.getcapacitor.annotation.CapacitorPlugin
import com.getcapacitor.annotation.Permission
import com.getcapacitor.annotation.PermissionCallback

@CapacitorPlugin(
    name = "CallAssistant",
    permissions = [
        Permission(alias = "phoneCalls", strings = [Manifest.permission.CALL_PHONE]),
        Permission(alias = "phoneNumber", strings = [Manifest.permission.READ_PHONE_NUMBERS]),
        Permission(alias = "notifications", strings = [Manifest.permission.POST_NOTIFICATIONS]),
    ],
)
class CallAssistantPlugin : Plugin() {
    private lateinit var settings: AssistantSettings
    private var pendingActivity = false
    private var lastRole: Boolean? = null
    private var lastHasCall = false
    private val callObserver: () -> Unit = {
        val hasCall = AssistantInCallService.current?.preferredCall() != null
        if (hasCall != lastHasCall) publishStatus()
    }
    private val historyListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        notifyListeners("eventsChanged", JSObject())
    }

    override fun load() {
        settings = AssistantSettings(context)
        settings.observeHistory(historyListener)
    }

    override fun handleOnDestroy() {
        AssistantInCallService.stopObserving(callObserver)
        if (::settings.isInitialized) settings.stopObservingHistory(historyListener)
    }

    override fun handleOnResume() {
        AssistantInCallService.observe(callObserver)
        publishStatus()
    }

    override fun handleOnPause() {
        AssistantInCallService.stopObserving(callObserver)
    }

    @PluginMethod
    fun getStatus(call: PluginCall) = onMain { call.resolve(status()) }

    @PluginMethod
    fun requestDialerRole(call: PluginCall) = onMain {
        val role = context.getSystemService(RoleManager::class.java)
        when {
            role?.isRoleAvailable(RoleManager.ROLE_DIALER) != true -> {
                settings.record("role_unavailable")
                call.resolve(status())
            }
            context.isDialer() -> call.resolve(status())
            else -> launchForResult(call, role.createRequestRoleIntent(RoleManager.ROLE_DIALER), "dialerResult")
        }
    }

    @ActivityCallback
    private fun dialerResult(call: PluginCall?, result: ActivityResult) {
        pendingActivity = false
        if (result.resultCode != Activity.RESULT_OK && !context.isDialer()) settings.record("role_unavailable")
        call?.resolve(status())
        publishStatus()
    }

    @PluginMethod
    fun getSettings(call: PluginCall) = onMain {
        call.resolve(JSObject.fromJSONObject(settings.read().json()))
    }

    @PluginMethod
    fun setEnabled(call: PluginCall) = onMain {
        val enabled = call.getBoolean("enabled")
        if (enabled == null) {
            call.reject("Choose an assistant state.")
            return@onMain
        }
        if (enabled) {
            activationBlocker()?.let {
                call.reject(it)
                return@onMain
            }
        }
        val before = settings.read().enabled
        val next = settings.update { it.copy(enabled = enabled, delaySeconds = if (enabled) 0 else it.delaySeconds) }
        if (next == null) {
            call.reject("Android could not save the assistant setting.")
        } else {
            if (before != next.enabled) settings.record(if (next.enabled) "enabled" else "disabled")
            call.resolve(JSObject.fromJSONObject(next.json()))
        }
    }

    @PluginMethod
    fun setAnswerDelay(call: PluginCall) = onMain {
        val delay = call.getInt("seconds")?.let { AssistantSettings.allowedDelay(it) }
        if (delay == null) call.reject("Choose instant, two seconds or five seconds.")
        else update(call) { it.copy(delaySeconds = delay) }
    }

    @PluginMethod
    fun pickContactNumber(call: PluginCall) = onMain {
        val intent = Intent(Intent.ACTION_PICK, Phone.CONTENT_URI).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        launchForResult(call, intent, "contactResult")
    }

    @ActivityCallback
    private fun contactResult(call: PluginCall?, result: ActivityResult) {
        pendingActivity = false
        if (call == null) return
        if (result.resultCode != Activity.RESULT_OK) {
            call.resolve(JSObject().put("cancelled", true))
            return
        }
        val uri = result.data?.data?.takeIf { it.scheme == "content" }
        val picked = uri?.let { selected ->
            runCatching {
                context.contentResolver.query(selected, arrayOf(Phone.NUMBER, Phone.DISPLAY_NAME), null, null, null)
                    ?.use { cursor ->
                        if (cursor.count != 1 || !cursor.moveToFirst()) return@use null
                        val raw = cursor.getString(cursor.getColumnIndexOrThrow(Phone.NUMBER)) ?: return@use null
                        val number = NumberNormalizer.normalize(raw) ?: return@use null
                        val name = cursor.getString(cursor.getColumnIndexOrThrow(Phone.DISPLAY_NAME)).orEmpty()
                        JSObject().put("cancelled", false).put("number", number).put("name", name)
                    }
            }.getOrNull()
        }
        if (picked == null) call.reject("Android could not read a valid number. Enter it manually with a country code if needed.")
        else call.resolve(picked)
    }

    @PluginMethod
    fun addAllowedNumber(call: PluginCall) = onMain {
        val number = readNumber(call) ?: return@onMain
        val name = call.getString("name").orEmpty().trim().take(100)
        if (settings.read().entries.any { it.number == number }) {
            call.reject("This number is already selected.")
            return@onMain
        }
        update(call) { it.copy(entries = it.entries + AllowedNumber(number, name, true)) }
    }

    @PluginMethod
    fun removeAllowedNumber(call: PluginCall) = onMain {
        val number = storedNumber(call) ?: return@onMain
        update(call) { it.copy(entries = it.entries.filterNot { entry -> entry.number == number }) }
    }

    @PluginMethod
    fun setContactEnabled(call: PluginCall) = onMain {
        val number = storedNumber(call) ?: return@onMain
        val enabled = call.getBoolean("enabled")
        if (enabled == null) {
            call.reject("Choose whether this number is enabled.")
            return@onMain
        }
        update(call) { config ->
            config.copy(entries = config.entries.map {
                if (it.number == number) it.copy(enabled = enabled) else it
            })
        }
    }

    @PluginMethod
    fun getRecentEvents(call: PluginCall) = onMain {
        call.resolve(JSObject().put("events", settings.recentEvents()))
    }

    @PluginMethod
    fun clearRecentEvents(call: PluginCall) = onMain {
        if (settings.clearEvents()) call.resolve()
        else call.reject("Android could not clear recent activity.")
    }

    @PluginMethod
    fun openDefaultPhoneSettings(call: PluginCall) = onMain {
        open(call, Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
    }

    @PluginMethod
    fun openFullScreenSettings(call: PluginCall) = onMain {
        if (Build.VERSION.SDK_INT < 34) call.resolve()
        else open(call, Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, packageUri()))
    }

    @PluginMethod
    fun openCallNotificationSettings(call: PluginCall) = onMain {
        val manager = context.getSystemService(android.app.NotificationManager::class.java)
        val channel = manager?.getNotificationChannel(CallNotifications.INCOMING_CHANNEL)
        val intent = if (manager?.areNotificationsEnabled() == true && channel != null) {
            Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_CHANNEL_ID, CallNotifications.INCOMING_CHANNEL)
        } else {
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        }
        open(call, intent.putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
    }

    @PluginMethod
    fun openAppSettings(call: PluginCall) = onMain {
        open(call, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri()))
    }

    @PluginMethod
    fun openDialpad(call: PluginCall) = onMain { open(call, Intent(activity, NativeDialerActivity::class.java)) }

    @PluginMethod
    fun openCurrentCall(call: PluginCall) = onMain {
        val service = AssistantInCallService.current
        val selected = service?.preferredCall()
        if (service == null || selected == null) {
            call.reject("There is no call in progress.")
            return@onMain
        }
        val id = service.idFor(selected)
        if (id == null) call.reject("There is no call in progress.")
        else open(call, callScreenIntent(context, id, selected.isRinging()))
    }

    @PluginMethod
    fun requestCallNotificationPermission(call: PluginCall) = onMain {
        if (Build.VERSION.SDK_INT >= 33 && !context.hasPermission(Manifest.permission.POST_NOTIFICATIONS)) {
            requestPermissionForAlias("notifications", call, "permissionResult")
        } else call.resolve(status())
    }

    @PluginMethod
    fun requestCallPermission(call: PluginCall) = onMain {
        if (!context.hasPermission(Manifest.permission.CALL_PHONE)) {
            requestPermissionForAlias("phoneCalls", call, "permissionResult")
        } else call.resolve(status())
    }

    @PluginMethod
    fun requestPhoneNumberPermission(call: PluginCall) = onMain {
        if (!context.canVerifyPhoneAccount()) {
            requestPermissionForAlias("phoneNumber", call, "permissionResult")
        } else call.resolve(status())
    }

    @PermissionCallback
    private fun permissionResult(call: PluginCall?) {
        call?.resolve(status())
        publishStatus()
    }

    @Suppress("DEPRECATION")
    private fun activationBlocker(): String? {
        if (!context.isDialer()) return "Approve Call Assistant as the default phone app."
        if (!context.hasPermission(Manifest.permission.CALL_PHONE)) return "Allow Phone permission."
        if (!context.canShowCallNotifications()) return "Allow incoming call notifications."
        val service = runCatching {
            context.packageManager.getServiceInfo(ComponentName(context, AssistantInCallService::class.java), 0)
        }.getOrNull()
        if (service?.enabled != true || !service.exported ||
            service.permission != Manifest.permission.BIND_INCALL_SERVICE
        ) return "The Android Telecom call service is unavailable."
        val media = CellularMedia()
        if (!media.callerAudioVerified || !media.remoteSpeechVerified) {
            return "Two-way cellular audio is unverified. Calls must be answered manually."
        }
        if (!media.consentTransportAvailable) return "The cellular consent audio path is unavailable."
        if (!context.canVerifyPhoneAccount()) return "Allow SIM verification."
        if (settings.read().entries.none { it.enabled }) return "Select at least one contact number."
        return null
    }

    @Suppress("DEPRECATION")
    private fun status(): JSObject {
        val role = context.getSystemService(RoleManager::class.java)
        val telephony = context.getSystemService(TelephonyManager::class.java)
        val supported = context.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY) &&
            runCatching { telephony?.isVoiceCapable == true }.getOrDefault(false)
        return JSObject()
            .put("supported", supported)
            .put("roleAvailable", role?.isRoleAvailable(RoleManager.ROLE_DIALER) == true)
            .put("isDefaultDialer", context.isDialer())
            .put("canVerifyPhoneAccount", context.canVerifyPhoneAccount())
            .put("canPlaceCalls", context.hasPermission(Manifest.permission.CALL_PHONE))
            .put("callNotifications", context.canShowCallNotifications())
            .put("fullScreenCalls", context.canShowFullScreenCall())
            .put("activationBlocker", activationBlocker() ?: org.json.JSONObject.NULL)
            .put("hasCurrentCall", AssistantInCallService.current?.preferredCall() != null)
    }

    private fun publishStatus() {
        val state = status()
        val held = state.optBoolean("isDefaultDialer")
        if (lastRole == true && !held) settings.record("role_unavailable")
        lastRole = held
        lastHasCall = state.optBoolean("hasCurrentCall")
        notifyListeners("statusChanged", state)
    }

    private fun launchForResult(call: PluginCall, intent: Intent, callback: String) {
        if (pendingActivity) {
            call.reject("Finish the open Android dialog first.")
            return
        }
        pendingActivity = true
        try {
            startActivityForResult(call, intent, callback)
        } catch (_: RuntimeException) {
            pendingActivity = false
            call.reject("This Android action is unavailable on your device.")
        }
    }

    private fun open(call: PluginCall, intent: Intent) {
        try {
            activity.startActivity(intent)
            call.resolve()
        } catch (_: RuntimeException) {
            call.reject("This Android screen is unavailable on your device.")
        }
    }

    private fun readNumber(call: PluginCall): String? =
        call.getString("number")?.let(NumberNormalizer::normalize)
            ?: run {
                call.reject("Enter a valid Indian number or an international number starting with +.")
                null
            }

    private fun storedNumber(call: PluginCall): String? {
        val number = call.getString("number")
        if (number != null && settings.read().entries.any { it.number == number }) return number
        call.reject("This selected number is no longer present.")
        return null
    }

    private fun update(call: PluginCall, transform: (AssistantConfig) -> AssistantConfig) {
        val next = settings.update(transform)
        if (next == null) call.reject("Android could not save the change.")
        else call.resolve(JSObject.fromJSONObject(next.json()))
    }

    private fun packageUri(): Uri = Uri.fromParts("package", context.packageName, null)

    private fun onMain(action: () -> Unit) = activity.runOnUiThread { action() }
}
