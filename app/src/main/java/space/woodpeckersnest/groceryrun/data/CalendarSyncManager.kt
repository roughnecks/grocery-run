package space.woodpeckersnest.groceryrun.data

import android.content.ContentValues
import android.content.Context
import android.graphics.Color
import android.provider.CalendarContract
import space.woodpeckersnest.groceryrun.ui.viewmodel.MenuDayEntry
import java.time.LocalDate
import java.time.ZoneId

data class CalendarInfo(
    val id: Long,
    val displayName: String,
    val accountName: String,
    val accountType: String
)

object CalendarSyncManager {

    fun getAvailableCalendars(context: Context): List<CalendarInfo> {
        val list = mutableListOf<CalendarInfo>()
        val projection = arrayOf(
            CalendarContract.Calendars._ID,
            CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
            CalendarContract.Calendars.ACCOUNT_NAME,
            CalendarContract.Calendars.ACCOUNT_TYPE
        )
        val uri = CalendarContract.Calendars.CONTENT_URI

        try {
            context.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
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

    // Creates a new local calendar on the phone for users who don't use remote sync
    fun createLocalGroceryRunCalendar(context: Context): Long? {
        val createUri = CalendarContract.Calendars.CONTENT_URI
            .buildUpon()
            .appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, "true")
            .appendQueryParameter(CalendarContract.Calendars.ACCOUNT_NAME, "Grocery Run App")
            .appendQueryParameter(CalendarContract.Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL)
            .build()

        val values = ContentValues().apply {
            put(CalendarContract.Calendars.ACCOUNT_NAME, "Grocery Run App")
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

    fun syncWeekMenuToCalendar(
        context: Context,
        calendarId: Long,
        monday: LocalDate,
        menuEntries: Map<String, List<MenuDayEntry>>
    ): Boolean {
        try {
            if (calendarId == -1L) return false

            val contentResolver = context.contentResolver
            val utcZone = ZoneId.of("UTC")

            val startDateUtcMs = monday.atStartOfDay(utcZone).toInstant().toEpochMilli()
            val endDateUtcMs = monday.plusDays(7).atStartOfDay(utcZone).toInstant().toEpochMilli()

            // Delete existing grocery run entries for this week range to avoid duplicates
            val deleteUri = CalendarContract.Events.CONTENT_URI
            val selection = "${CalendarContract.Events.CALENDAR_ID} = ? AND ${CalendarContract.Events.DTSTART} >= ? AND ${CalendarContract.Events.DTSTART} < ?"
            val selectionArgs = arrayOf(calendarId.toString(), startDateUtcMs.toString(), endDateUtcMs.toString())
            contentResolver.delete(deleteUri, selection, selectionArgs)

            // Insert current week entries ordered by creation ID
            menuEntries.forEach { (dateStr, entries) ->
                val date = LocalDate.parse(dateStr)
                val dayStartUtcMs = date.atStartOfDay(utcZone).toInstant().toEpochMilli()
                val dayEndUtcMs = date.plusDays(1).atStartOfDay(utcZone).toInstant().toEpochMilli()

                val sortedEntries = entries.sortedBy { it.entry.id }

                sortedEntries.forEach { entry ->
                    val values = ContentValues().apply {
                        put(CalendarContract.Events.CALENDAR_ID, calendarId)
                        put(CalendarContract.Events.TITLE, entry.recipeName)
                        put(CalendarContract.Events.DESCRIPTION, "Grocery Run - Menu")
                        put(CalendarContract.Events.DTSTART, dayStartUtcMs)
                        put(CalendarContract.Events.DTEND, dayEndUtcMs)
                        put(CalendarContract.Events.ALL_DAY, 1)
                        put(CalendarContract.Events.EVENT_TIMEZONE, "UTC")
                    }
                    contentResolver.insert(CalendarContract.Events.CONTENT_URI, values)
                }
            }
            return true
        } catch (e: Exception) {
            e.printStackTrace()
            return false
        }
    }
}