package com.example.usb

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R

/**
 * Posts an inline-reply notification (similar to Shizuku) so users can enter Android's
 * 6-digit Wireless Debugging pairing code directly from the notification shade without
 * leaving Settings and causing Android to cancel the pairing code.
 */
class SelfPairingNotificationHelper(private val context: Context) {

    private val notificationManager = NotificationManagerCompat.from(context)

    fun hasNotificationPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.notif_channel_self_pair_name),
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = context.getString(R.string.notif_channel_self_pair_desc)
            }
            val sysMgr = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            sysMgr.createNotificationChannel(channel)
        }
    }

    fun showWaitingForPairingCode() {
        if (!hasNotificationPermission()) return
        ensureChannel()

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(context.getString(R.string.notif_self_pair_waiting_title))
            .setContentText(context.getString(R.string.notif_self_pair_waiting_body))
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .bigText(context.getString(R.string.notif_self_pair_waiting_body)),
            )
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openAppPendingIntent())
            .build()

        runCatching { notificationManager.notify(NOTIFICATION_ID, notification) }
    }

    fun showEnterPairingCodePrompt(hostIp: String, pairingPort: Int) {
        if (!hasNotificationPermission()) return
        ensureChannel()

        val remoteInput = RemoteInput.Builder(KEY_PAIRING_CODE)
            .setLabel(context.getString(R.string.notif_self_pair_input_hint))
            .build()

        // Explicit intent required for mutable PendingIntent on Android 14+
        val replyIntent = Intent(ACTION_SELF_PAIR_REPLY).apply {
            setPackage(context.packageName)
            putExtra(EXTRA_HOST_IP, hostIp)
            putExtra(EXTRA_PAIRING_PORT, pairingPort)
        }
        val replyPendingIntent = PendingIntent.getBroadcast(
            context,
            REQUEST_CODE_REPLY,
            replyIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
        )

        val replyAction = NotificationCompat.Action.Builder(
            android.R.drawable.ic_menu_send,
            context.getString(R.string.notif_self_pair_enter_code_action),
            replyPendingIntent,
        )
            .addRemoteInput(remoteInput)
            .setAllowGeneratedReplies(false)
            .build()

        val title = context.getString(R.string.notif_self_pair_found_title, pairingPort)
        val body = context.getString(R.string.notif_self_pair_found_body)

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setOngoing(true)
            .addAction(replyAction)
            .setContentIntent(openAppPendingIntent())
            .build()

        runCatching { notificationManager.notify(NOTIFICATION_ID, notification) }
    }

    fun showPairingResult(succeeded: Boolean, message: String) {
        if (!hasNotificationPermission()) return
        ensureChannel()

        val title = context.getString(
            if (succeeded) R.string.notif_self_pair_success_title else R.string.notif_self_pair_failed_title,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setOngoing(false)
            .setContentIntent(openAppPendingIntent())
            .build()

        runCatching { notificationManager.notify(NOTIFICATION_ID, notification) }
    }

    fun cancel() {
        runCatching { notificationManager.cancel(NOTIFICATION_ID) }
    }

    private fun openAppPendingIntent(): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            context,
            REQUEST_CODE_OPEN,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    companion object {
        const val CHANNEL_ID = "droidbridge_self_pair"
        const val NOTIFICATION_ID = 4201
        const val ACTION_SELF_PAIR_REPLY = "com.example.droidbridge.ACTION_SELF_PAIR_REPLY"
        const val KEY_PAIRING_CODE = "key_self_pairing_code"
        const val EXTRA_HOST_IP = "extra_host_ip"
        const val EXTRA_PAIRING_PORT = "extra_pairing_port"
        private const val REQUEST_CODE_REPLY = 4202
        private const val REQUEST_CODE_OPEN = 4203

        fun extractPairingCode(intent: Intent): String? {
            val remoteResults = RemoteInput.getResultsFromIntent(intent) ?: return null
            return remoteResults.getCharSequence(KEY_PAIRING_CODE)?.toString()?.trim()
        }
    }
}
