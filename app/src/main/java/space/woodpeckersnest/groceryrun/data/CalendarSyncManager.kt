package space.woodpeckersnest.groceryrun.data

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.Color
import android.provider.CalendarContract
import java.time.LocalDate
import java.time.ZoneOffset

data class CalendarInfo(
    val id: Long,
    val displayName: String,
    val accountName: String,
    val accountType: String
)

object CalendarSyncManager {

    private const val LOCAL_ACCOUNT_NAME = "Grocery Run App"

    // Marker stored in the description of every event created by the app.
    // Events without it belong to the user and must never be modified or deleted.
    private const val EVENT_MARKER = "Grocery Run - Menu"

    // Number of calendar days kept, ending on the latest day with a menu.
    private const val RETENTION_DAYS = 7L

    private const val TITLE_SEPARATOR = " · "

    private class ExistingEvent(val id: Long, val start: Long, val title: String)

    // Only calendars the app can write to are listed.
    fun getAvailableCalendars(context: Context): List<CalendarInfo> {
        val list = mutableListOf<CalendarInfo>()
        val projection = arrayOf(
            CalendarContract.Calendars._ID,
            CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
            CalendarContract.Calendars.ACCOUNT_NAME,
            CalendarContract.Calendars.ACCOUNT_TYPE
        )
        val uri = CalendarContract.Calendars.CONTENT_URI
        val selection = "${CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL} >= ?"
        val selectionArgs = arrayOf(CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR.toString())

        try {
            context.contentResolver.query(uri, projection, selection, selectionArgs, null)?.use { cursor ->
                val idCol = cursor.getColumnIndex(CalendarContract.Calendars._ID)
                val displayNameCol = cursor.getColumnIndex(CalendarContract.Calendars.CALENDAR_DISPLAY_NAME)
                val accountNameCol = cursor.getColumnIndex(CalendarContract.Calendars.ACCOUNT_NAME)
                val accountTypeCol = cursor.getColumnIndex(CalendarContract.Calendars.ACCOUNT_TYPE)

                while (cursor.moveToNext()) {
                    val id = if (idCol >= 0) cursor.getLong(idCol) else -1L
                    val displayName = if (displayNameCol >= 0) cursor.getString(displayNameCol) ?: "Calendar" else "Calendar"
                    val accountName = if (accountNameCol >= 0) cursor.getString(accountNameCol) ?: "" else ""
                    val accountType = if (accountTypeCol >= 0) cursor.getString(accountTypeCol) ?: "" else ""

                    if (id != -1L) {
                        list.add(CalendarInfo(id, displayName, accountName, accountType))
                    }
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return list
    }

    // Returns the app's local calendar, creating it if it does not exist yet.
    // Meant for users who don't use remote sync.
    fun createLocalGroceryRunCalendar(context: Context): Long? {
        findLocalGroceryRunCalendar(context)?.let { return it }

        val createUri = CalendarContract.Calendars.CONTENT_URI
            .buildUpon()
            .appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, "true")
            .appendQueryParameter(CalendarContract.Calendars.ACCOUNT_NAME, LOCAL_ACCOUNT_NAME)
            .appendQueryParameter(CalendarContract.Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL)
            .build()

        val values = ContentValues().apply {
            put(CalendarContract.Calendars.ACCOUNT_NAME, LOCAL_ACCOUNT_NAME)
            put(CalendarContract.Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL)
            put(CalendarContract.Calendars.NAME, "Grocery Run Menu")
            put(CalendarContract.Calendars.CALENDAR_DISPLAY_NAME, "Grocery Run (Locale)")
            put(CalendarContract.Calendars.CALENDAR_COLOR, Color.parseColor("#E96A25"))
            put(CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL, CalendarContract.Calendars.CAL_ACCESS_OWNER)
            put(CalendarContract.Calendars.OWNER_ACCOUNT, "grocery.run@local")
            put(CalendarContract.Calendars.VISIBLE, 1)
            put(CalendarContract.Calendars.SYNC_EVENTS, 1)
        }

        try {
            val resultUri = context.contentResolver.insert(createUri, values)
            return resultUri?.lastPathSegment?.toLong()
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return null
    }

    private fun findLocalGroceryRunCalendar(context: Context): Long? {
        val selection = "${CalendarContract.Calendars.ACCOUNT_NAME} = ? AND ${CalendarContract.Calendars.ACCOUNT_TYPE} = ?"
        val selectionArgs = arrayOf(LOCAL_ACCOUNT_NAME, CalendarContract.ACCOUNT_TYPE_LOCAL)
        try {
            context.contentResolver.query(
                CalendarContract.Calendars.CONTENT_URI,
                arrayOf(CalendarContract.Calendars._ID),
                selection,
                selectionArgs,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) return cursor.getLong(0)
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return null
    }

    // Makes the app's events in the calendar mirror the menu: one all-day event
    // per day, recipes listed in the order they were added, limited to the
    // RETENTION_DAYS ending on the latest day with a menu.
    // menu: date -> recipe names, already in the wanted order.
    fun syncMenuToCalendar(
        context: Context,
        calendarId: Long,
        menu: Map<LocalDate, List<String>>
    ): Boolean {
        try {
            if (calendarId == -1L) return false

            val contentResolver = context.contentResolver
            val latest = menu.keys.maxOrNull()

            // Wanted events, keyed by start time (UTC midnight, as required for all-day events)
            val wanted = menu
                .filterKeys { latest != null && it > latest.minusDays(RETENTION_DAYS) }
                .map { (date, names) -> date.toUtcMillis() to names.joinToString(TITLE_SEPARATOR) }
                .toMap()
                .toMutableMap()

            // Update or delete what is already there, leaving unchanged events alone
            findAppEvents(context, calendarId).forEach { event ->
                val eventUri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, event.id)
                val title = wanted.remove(event.start)
                if (title == null) {
                    // Outside the window, emptied day, or duplicate of an already matched day
                    contentResolver.delete(eventUri, null, null)
                } else {
                    if (title != event.title) {
                        val values = ContentValues().apply { put(CalendarContract.Events.TITLE, title) }
                        contentResolver.update(eventUri, values, null, null)
                    }
                    removeReminders(context, event.id)
                }
            }

            // Insert the days that have no event yet
            var success = true
            wanted.forEach { (start, title) ->
                val values = ContentValues().apply {
                    put(CalendarContract.Events.CALENDAR_ID, calendarId)
                    put(CalendarContract.Events.TITLE, title)
                    put(CalendarContract.Events.DESCRIPTION, EVENT_MARKER)
                    put(CalendarContract.Events.DTSTART, start)
                    put(CalendarContract.Events.DTEND, start + 24L * 60 * 60 * 1000)
                    put(CalendarContract.Events.ALL_DAY, 1)
                    put(CalendarContract.Events.EVENT_TIMEZONE, "UTC")
                    put(CalendarContract.Events.HAS_ALARM, 0)
                }
                val uri = contentResolver.insert(CalendarContract.Events.CONTENT_URI, values)
                if (uri == null) {
                    success = false
                } else {
                    removeReminders(context, ContentUris.parseId(uri))
                }
            }
            return success
        } catch (e: Exception) {
            e.printStackTrace()
            return false
        }
    }

    // Deletes every event created by the app, e.g. when the user switches calendar.
    fun removeMenuEvents(context: Context, calendarId: Long) {
        syncMenuToCalendar(context, calendarId, emptyMap())
    }

    private fun findAppEvents(context: Context, calendarId: Long): List<ExistingEvent> {
        val projection = arrayOf(
            CalendarContract.Events._ID,
            CalendarContract.Events.DTSTART,
            CalendarContract.Events.TITLE
        )
        val selection = "${CalendarContract.Events.CALENDAR_ID} = ? AND " +
                "${CalendarContract.Events.DESCRIPTION} = ? AND ${CalendarContract.Events.DELETED} = 0"
        val selectionArgs = arrayOf(calendarId.toString(), EVENT_MARKER)

        val events = mutableListOf<ExistingEvent>()
        context.contentResolver.query(
            CalendarContract.Events.CONTENT_URI, projection, selection, selectionArgs, null
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                events.add(ExistingEvent(cursor.getLong(0), cursor.getLong(1), cursor.getString(2) ?: ""))
            }
        }
        return events
    }

    // Some calendars attach default reminders to new events: strip them.
    private fun removeReminders(context: Context, eventId: Long) {
        context.contentResolver.delete(
            CalendarContract.Reminders.CONTENT_URI,
            "${CalendarContract.Reminders.EVENT_ID} = ?",
            arrayOf(eventId.toString())
        )
    }

    private fun LocalDate.toUtcMillis(): Long = atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
}
