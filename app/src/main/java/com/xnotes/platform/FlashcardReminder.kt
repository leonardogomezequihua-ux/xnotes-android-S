package com.xnotes.platform

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import java.time.ZonedDateTime

/**
 * The daily "cards are due" reminder. There is no WorkManager in this app and no server to push
 * anything, so a repeating inexact alarm is the right tool: once a day, at nine in the morning,
 * a broadcast reads `flashcards.json` and posts a notification only when something is actually due.
 *
 * The alarm is (re)armed whenever the app starts and after a reboot or an update, since Android
 * drops pending alarms across both. Inexact means the system may batch it with other wake-ups;
 * that is deliberate, a study reminder does not need a guaranteed minute.
 */
object FlashcardReminder {

    private const val HOUR = 9

    /** Arm the once-a-day reminder; safe to call on every launch. */
    fun schedule(context: Context) {
        val manager = context.getSystemService(AlarmManager::class.java) ?: return
        val pending = alarm(context)
        manager.cancel(pending)
        runCatching {
            manager.setInexactRepeating(
                AlarmManager.RTC_WAKEUP,
                nextTriggerMillis(),
                AlarmManager.INTERVAL_DAY,
                pending,
            )
        }
    }

    /** Nine in the morning, today if it has not passed yet and tomorrow otherwise. */
    internal fun nextTriggerMillis(now: ZonedDateTime = ZonedDateTime.now()): Long {
        var next = now.toLocalDate().atTime(HOUR, 0).atZone(now.zone)
        if (!next.isAfter(now)) next = next.plusDays(1)
        return next.toInstant().toEpochMilli()
    }

    private fun alarm(context: Context): PendingIntent {
        val intent = Intent(context, Receiver::class.java).setAction(ACTION_REVIEW)
        return PendingIntent.getBroadcast(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    const val ACTION_REVIEW = "com.xnotes.action.FLASHCARD_REVIEW"

    /**
     * The alarm's receiver, and the reboot listener in the same class: Android clears a repeating
     * alarm when the device restarts, and a study reminder that silently stops after a reboot would
     * be worse than none.
     */
    class Receiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_BOOT_COMPLETED,
                Intent.ACTION_MY_PACKAGE_REPLACED,
                -> {
                    schedule(context)
                    return
                }
            }
            val due = FlashcardStore.dueCount(JsonStore.flashcards(context))
            if (due > 0) StudyNotifications.flashcardsDue(context, due)
        }
    }
}
