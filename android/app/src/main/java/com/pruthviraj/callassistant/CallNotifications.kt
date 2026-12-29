package com.pruthviraj.callassistant

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.telecom.Call
import androidx.core.app.NotificationCompat
import androidx.core.app.Person

internal const val EXTRA_CALL_ID = "call_id"
internal const val EXTRA_SHOW_KEYPAD = "show_keypad"
internal const val ACTION_ANSWER_CALL = "com.pruthviraj.callassistant.ANSWER"

internal fun callScreenIntent(
    context: Context,
    id: String,
    ringing: Boolean,
    showKeypad: Boolean = false,
): Intent = Intent(context, InCallActivity::class.java)
    .setData(Uri.fromParts("call-assistant", id, if (ringing) "incoming" else "ongoing"))
    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    .putExtra(EXTRA_CALL_ID, id)
    .putExtra(EXTRA_SHOW_KEYPAD, showKeypad)

internal class CallNotifications(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    init {
        manager?.createNotificationChannels(listOf(
            NotificationChannel(INCOMING_CHANNEL, "Incoming calls", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Manual controls for a ringing call"
                setSound(null, null) // Telecom handles the ringtone.
                enableVibration(false)
            },
            NotificationChannel(ONGOING_CHANNEL, "Ongoing calls", NotificationManager.IMPORTANCE_LOW),
        ))
    }

    fun show(call: Call, id: String): Boolean {
        val ringing = call.isRinging()
        if (manager == null || !context.canShowCallNotifications() && ringing) return false
        val channel = if (ringing) INCOMING_CHANNEL else ONGOING_CHANNEL
        val controls = PendingIntent.getActivity(
            context, 0, callScreenIntent(context, id, ringing), PENDING_FLAGS,
        )
        val label = call.presentationName()
        val caller = Person.Builder().setName(label).setImportant(true).build()
        val style = if (ringing) {
            val answer = PendingIntent.getActivity(
                context, 0, callScreenIntent(context, id, ringing = true).setAction(ACTION_ANSWER_CALL),
                PENDING_FLAGS,
            )
            NotificationCompat.CallStyle.forIncomingCall(
                caller, action(id, CallControlsReceiver.DECLINE), answer,
            ).setIsVideo(call.details.videoState != android.telecom.VideoProfile.STATE_AUDIO_ONLY)
        } else {
            NotificationCompat.CallStyle.forOngoingCall(caller, action(id, CallControlsReceiver.END))
        }
        val publicVersion = NotificationCompat.Builder(context, channel)
            .setSmallIcon(android.R.drawable.sym_call_incoming)
            .setContentTitle(if (ringing) "Incoming call" else "Phone call")
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .build()
        val builder = NotificationCompat.Builder(context, channel)
            .setSmallIcon(if (ringing) android.R.drawable.sym_call_incoming else android.R.drawable.sym_call_outgoing)
            .setContentIntent(controls)
            .setStyle(style)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(if (ringing) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
        if (ringing && context.canShowFullScreenCall()) builder.setFullScreenIntent(controls, true)
        val started = call.details.connectTimeMillis
        if (!ringing && started > 0) builder.setWhen(started).setUsesChronometer(true)

        return runCatching {
            manager.notify(id, NOTIFICATION_ID, builder.build())
        }.isSuccess
    }

    fun remove(id: String) {
        manager?.cancel(id, NOTIFICATION_ID)
    }

    private fun action(id: String, action: String): PendingIntent {
        val intent = Intent(context, CallControlsReceiver::class.java)
            .setAction(action)
            .setData(Uri.fromParts("call-assistant", id, action))
            .putExtra(EXTRA_CALL_ID, id)
        return PendingIntent.getBroadcast(context, 0, intent, PENDING_FLAGS)
    }

    companion object {
        const val INCOMING_CHANNEL = "incoming_calls"
        private const val ONGOING_CHANNEL = "ongoing_calls"
        private const val NOTIFICATION_ID = 1
        private const val PENDING_FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    }
}

class CallControlsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val service = AssistantInCallService.current ?: return
        val id = intent.getStringExtra(EXTRA_CALL_ID) ?: return
        when (intent.action) {
            DECLINE -> service.manualDecline(id)
            END -> service.manualEnd(id)
        }
    }

    companion object {
        const val DECLINE = "com.pruthviraj.callassistant.DECLINE"
        const val END = "com.pruthviraj.callassistant.END"
    }
}
