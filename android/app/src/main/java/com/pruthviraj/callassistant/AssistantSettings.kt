package com.pruthviraj.callassistant

import android.app.NotificationManager
import android.app.role.RoleManager
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import android.Manifest
import androidx.core.app.NotificationManagerCompat
import org.json.JSONArray
import org.json.JSONObject

internal data class AllowedNumber(val number: String, val name: String, val enabled: Boolean) {
    fun json() = JSONObject().put("number", number).put("name", name).put("enabled", enabled)
}

internal data class AssistantConfig(
    val enabled: Boolean = false,
    val delaySeconds: Int = 0,
    val entries: List<AllowedNumber> = emptyList(),
) {
    fun json() = JSONObject()
        .put("enabled", enabled)
        .put("diagnosticEnabled", enabled)
        .put("delaySeconds", delaySeconds)
        .put("entries", JSONArray(entries.map { it.json() }))
}

internal class AssistantSettings(context: Context) {
    private val config = context.getSharedPreferences("assistant", Context.MODE_PRIVATE)
    private val attempts = context.getSharedPreferences("assistant_attempts", Context.MODE_PRIVATE)
    private val history = context.getSharedPreferences("assistant_events", Context.MODE_PRIVATE)

    fun read(): AssistantConfig = runCatching {
        val raw = JSONObject(config.getString(CONFIG, "{}") ?: "{}")
        val storedEntries = raw.optJSONArray("entries") ?: JSONArray()
        AssistantConfig(
            enabled = raw.optBoolean("diagnosticEnabled"),
            delaySeconds = requireNotNull(allowedDelay(if (raw.has("delaySeconds")) raw.getInt("delaySeconds") else 0)),
            entries = (0 until storedEntries.length()).map { index ->
                val entry = storedEntries.getJSONObject(index)
                AllowedNumber(entry.getString("number"), entry.optString("name"), entry.getBoolean("enabled"))
            },
        )
    }.getOrDefault(AssistantConfig())

    // Callers serialize configuration changes with Telecom operations on the main thread.
    fun update(transform: (AssistantConfig) -> AssistantConfig): AssistantConfig? {
        val previous = read()
        val next = transform(previous)
        if (next == previous) return previous
        if (config.edit().putString(CONFIG, next.json().toString()).commit()) return next

        // SharedPreferences changes its in-memory value even when a disk commit fails.
        config.edit().putString(CONFIG, previous.json().toString()).commit()
        return null
    }

    fun reserveAnswerAttempt(createdAt: Long): Boolean {
        if (createdAt <= 0) return false
        val previous = runCatching {
            JSONArray(attempts.getString(ATTEMPTS, "[]") ?: "[]")
        }.getOrNull() ?: return false
        val cutoff = System.currentTimeMillis() - 30 * 60_000
        val recent = (0 until previous.length()).map { previous.optLong(it) }
        if (createdAt < cutoff || createdAt in recent) return false
        val next = JSONArray(recent.filter { it >= cutoff }.take(49).toMutableList().apply {
            add(0, createdAt)
        })
        return attempts.edit().putString(ATTEMPTS, next.toString()).commit()
    }

    fun observe(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        config.registerOnSharedPreferenceChangeListener(listener)
    }

    fun stopObserving(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        config.unregisterOnSharedPreferenceChangeListener(listener)
    }

    fun observeHistory(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        history.registerOnSharedPreferenceChangeListener(listener)
    }

    fun stopObservingHistory(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        history.unregisterOnSharedPreferenceChangeListener(listener)
    }

    fun recentEvents(): JSONArray = runCatching {
        JSONArray(history.getString(EVENTS, "[]") ?: "[]")
    }.getOrDefault(JSONArray())

    fun record(type: String, number: String? = null, detail: String? = null) {
        val previous = recentEvents()
        val item = JSONObject().put("type", type).put("at", System.currentTimeMillis())
        number?.takeIf { it.length >= 7 }?.let { item.put("maskedNumber", "•••• ${it.takeLast(2)}") }
        detail?.let { item.put("detail", it) }
        val next = JSONArray().put(item)
        for (index in 0 until minOf(49, previous.length())) {
            previous.optJSONObject(index)?.let { next.put(it) }
        }
        history.edit().putString(EVENTS, next.toString()).apply()
    }

    fun clearEvents(): Boolean = history.edit().remove(EVENTS).commit()

    companion object {
        private const val CONFIG = "configuration"
        private const val EVENTS = "events"
        private const val ATTEMPTS = "attempts"

        fun allowedDelay(value: Int): Int? = value.takeIf { it == 0 || it == 2 || it == 5 }
    }
}

internal fun Context.hasPermission(permission: String): Boolean =
    checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

internal fun Context.isDialer(): Boolean = runCatching {
    getSystemService(RoleManager::class.java)?.isRoleHeld(RoleManager.ROLE_DIALER) == true
}.getOrDefault(false)

internal fun Context.canVerifyPhoneAccount(): Boolean =
    Build.VERSION.SDK_INT < 31 || hasPermission(Manifest.permission.READ_PHONE_NUMBERS)

internal fun Context.canShowFullScreenCall(): Boolean =
    Build.VERSION.SDK_INT < 34 ||
        getSystemService(NotificationManager::class.java)?.canUseFullScreenIntent() == true

internal fun Context.canShowCallNotifications(): Boolean {
    val manager = getSystemService(NotificationManager::class.java) ?: return false
    return NotificationManagerCompat.from(this).areNotificationsEnabled() &&
        manager.getNotificationChannel(CallNotifications.INCOMING_CHANNEL)?.importance !=
        NotificationManager.IMPORTANCE_NONE
}
