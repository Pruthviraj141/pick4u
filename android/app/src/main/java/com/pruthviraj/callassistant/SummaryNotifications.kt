package com.pruthviraj.callassistant

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import org.json.JSONObject

internal const val SUMMARY_RECORD = "summary_record"

internal class SummaryNotifications(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    fun show(record: JSONObject) {
        val summary = record.getJSONObject("summary")
        val id = record.getString("id")
        val name = record.optString("name").takeIf { it.isNotBlank() }
        manager?.createNotificationChannel(NotificationChannel(CHANNEL, "Message summaries", NotificationManager.IMPORTANCE_DEFAULT))
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return

        val view = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java)
            .setAction(Intent.ACTION_VIEW)
            .setData(Uri.fromParts("call-assistant-summary", id, null))
            .putExtra(SUMMARY_RECORD, id)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP), FLAGS)
        val publicVersion = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.sym_call_incoming)
            .setContentTitle("New message summary").build()
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.sym_call_incoming)
            .setContentTitle(if (name == null) "Message summary ready" else "Message from $name")
            .setContentText(summary.getString("summary"))
            .setStyle(NotificationCompat.BigTextStyle().bigText(summary.getString("summary")))
            .setContentIntent(view).setAutoCancel(true).setOnlyAlertOnce(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setPublicVersion(publicVersion)
            .addAction(0, "View summary", view)

        val number = record.optString("number").takeIf { NumberNormalizer.normalize(it) == it }
        if (number != null) notification.addAction(0, "Call back", PendingIntent.getActivity(
            context, 0, callbackIntent(context, id, number), FLAGS))
        try { manager?.notify("$CHANNEL/$id", 1, notification.build()) } catch (_: SecurityException) {
            // Notification permission may have been revoked after the check.
        }
    }

    fun cancel(id: String) { manager?.cancel("$CHANNEL/$id", 1) }

    fun clear() = cancelDeleted { true }

    fun cancelDeleted(isDeleted: (String) -> Boolean) {
        manager?.activeNotifications?.forEach { notification ->
            val tag = notification.tag ?: return@forEach
            if (tag.startsWith("$CHANNEL/") && isDeleted(tag.substringAfter('/'))) {
                manager?.cancel(tag, notification.id)
            }
        }
    }

    companion object {
        private const val CHANNEL = "message_summaries"
        private const val FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT

        fun callbackIntent(context: Context, id: String, number: String): Intent =
            Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, id), context, NativeDialerActivity::class.java)
    }
}
