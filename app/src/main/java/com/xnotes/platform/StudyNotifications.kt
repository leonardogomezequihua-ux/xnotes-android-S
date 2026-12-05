package com.xnotes.platform

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.xnotes.R

/**
 * The one notification Study Flow posts: a finished pomodoro focus stretch, the end of a break, or
 * a stopped Free run. It is a heads-up notification on a high-importance channel, so Android shows
 * it over whatever is on screen and plays the system's notification sound.
 *
 * The store owns the timer and calls this at the transition, not the screen: leaving Study Flow
 * while a session runs must not lose the alert. Android 13 and later only allow it once the user
 * has granted POST_NOTIFICATIONS, so the timer UI asks for that when a run starts.
 */
internal object StudyNotifications {

    enum class Finished { FOCUS, BREAK, FREE }

    private const val CHANNEL = "study_timer"
    private const val NOTIFICATION_ID = 0x5D07
    private const val REVIEW_NOTIFICATION_ID = 0x5D08

    @SuppressLint("MissingPermission") // Checked explicitly below; the lint cannot see the guard.
    fun finished(context: Context?, kind: Finished, minutes: Int = 0) {
        if (context == null) return
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return
        ensureChannel(context)

        val title: String
        val text: String
        when (kind) {
            Finished.FOCUS -> {
                title = context.getString(R.string.study_notification_focus_title)
                text = context.getString(R.string.study_notification_focus_text)
            }
            Finished.BREAK -> {
                title = context.getString(R.string.study_notification_break_title)
                text = context.getString(R.string.study_notification_break_text)
            }
            Finished.FREE -> {
                title = context.getString(R.string.study_notification_free_title)
                text = if (minutes > 0) {
                    context.getString(R.string.study_notification_free_text_minutes, minutes)
                } else {
                    context.getString(R.string.study_notification_free_text)
                }
            }
        }

        val open = context.packageManager.getLaunchIntentForPackage(context.packageName)?.let { intent ->
            PendingIntent.getActivity(
                context,
                0,
                intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        }
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification_study)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setAutoCancel(true)
            .apply { if (open != null) setContentIntent(open) }
            .build()
        manager.notify(NOTIFICATION_ID, notification)
    }

    /**
     * The daily flashcard reminder: [count] cards are due. Sent on the same Study channel as the
     * timer's alerts, but with its own id so it never replaces a running session's notification.
     * Silent when the user has not granted notifications, exactly like the timer's.
     */
    @SuppressLint("MissingPermission") // Checked explicitly below; the lint cannot see the guard.
    fun flashcardsDue(context: Context?, count: Int) {
        if (context == null || count <= 0) return
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return
        ensureChannel(context)

        val open = context.packageManager.getLaunchIntentForPackage(context.packageName)?.let { intent ->
            PendingIntent.getActivity(
                context,
                1,
                intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        }
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification_study)
            .setContentTitle(context.getString(R.string.flashcard_reminder_title))
            .setContentText(context.resources.getQuantityString(R.plurals.flashcard_reminder_text, count, count))
            .setStyle(
                NotificationCompat.BigTextStyle().bigText(
                    context.resources.getQuantityString(R.plurals.flashcard_reminder_text, count, count),
                ),
            )
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setAutoCancel(true)
            .apply { if (open != null) setContentIntent(open) }
            .build()
        manager.notify(REVIEW_NOTIFICATION_ID, notification)
    }

    private fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL) != null) return
        val channel = NotificationChannel(
            CHANNEL,
            context.getString(R.string.study_notification_channel),
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = context.getString(R.string.study_notification_channel_description)
            enableVibration(true)
            setShowBadge(true)
        }
        val sound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        if (sound != null) {
            channel.setSound(
                sound,
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
        }
        manager.createNotificationChannel(channel)
    }
}
