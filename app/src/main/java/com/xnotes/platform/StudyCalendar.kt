package com.xnotes.platform

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import java.util.TimeZone

/**
 * Writes one finished Study Flow session into the user's calendar, starting now and lasting
 * [durationMinutes]. Returns false when the calendar permissions are missing, no writable calendar
 * exists, or the provider refuses the insert; it never throws.
 */
fun addStudySessionToCalendar(context: Context, title: String, durationMinutes: Int): Boolean {
    val minutes = durationMinutes.coerceAtLeast(1)
    if (context.checkSelfPermission(Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED ||
        context.checkSelfPermission(Manifest.permission.WRITE_CALENDAR) != PackageManager.PERMISSION_GRANTED
    ) {
        return false
    }
    val calendarId = runCatching { primaryWritableCalendarId(context) }.getOrNull() ?: return false
    val start = System.currentTimeMillis()
    val values = ContentValues().apply {
        put(CalendarContract.Events.CALENDAR_ID, calendarId)
        put(CalendarContract.Events.TITLE, title)
        put(CalendarContract.Events.DTSTART, start)
        put(CalendarContract.Events.DTEND, start + minutes * 60_000L)
        put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getDefault().id)
        put(CalendarContract.Events.HAS_ALARM, 0)
    }
    return runCatching {
        context.contentResolver.insert(CalendarContract.Events.CONTENT_URI, values) != null
    }.getOrDefault(false)
}

/** The account's primary calendar when it can take events, otherwise any writable one. */
private fun primaryWritableCalendarId(context: Context): Long? {
    val projection = arrayOf(
        CalendarContract.Calendars._ID,
        CalendarContract.Calendars.IS_PRIMARY,
        CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL,
    )
    val cursor = context.contentResolver.query(
        CalendarContract.Calendars.CONTENT_URI,
        projection,
        "${CalendarContract.Calendars.VISIBLE} = 1",
        null,
        null,
    ) ?: return null
    cursor.use {
        var writable: Long? = null
        while (it.moveToNext()) {
            if (it.getInt(2) < CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR) continue
            val id = it.getLong(0)
            if (it.getInt(1) == 1) return id
            if (writable == null) writable = id
        }
        return writable
    }
}
