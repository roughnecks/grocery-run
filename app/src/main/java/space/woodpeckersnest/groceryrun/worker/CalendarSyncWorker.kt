package space.woodpeckersnest.groceryrun.worker

import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import space.woodpeckersnest.groceryrun.data.AppDatabase
import space.woodpeckersnest.groceryrun.data.CalendarSyncManager
import space.woodpeckersnest.groceryrun.data.repository.UserPreferencesRepository
import space.woodpeckersnest.groceryrun.ui.viewmodel.MenuDayEntry
import java.time.DayOfWeek
import java.time.LocalDate

class CalendarSyncWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        return try {
            val userPrefs = UserPreferencesRepository(applicationContext)
            val selectedCalendarId = userPrefs.selectedCalendarId

            if (selectedCalendarId != -1L && hasCalendarPermissions(applicationContext)) {
                val db = AppDatabase.getInstance(applicationContext)
                val monday = LocalDate.now().with(DayOfWeek.MONDAY)
                val sunday = monday.plusDays(6)

                val entries = db.menuEntryDao().getEntriesInRangeSync(monday.toString(), sunday.toString())
                val recipes = db.recipeDao().getAllRecipesList()
                val recipeMap = recipes.associateBy { it.id }

                val menuDayEntries = entries
                    .mapNotNull { entry ->
                        val name = recipeMap[entry.recipeId]?.name ?: return@mapNotNull null
                        MenuDayEntry(entry, name)
                    }
                    .groupBy { it.entry.date }

                CalendarSyncManager.syncWeekMenuToCalendar(applicationContext, selectedCalendarId, monday, menuDayEntries)
            }
            Result.success()
        } catch (e: Exception) {
            e.printStackTrace()
            Result.retry()
        }
    }

    private fun hasCalendarPermissions(context: Context): Boolean {
        return ContextCompat.checkSelfPermission(context, android.Manifest.permission.WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(context, android.Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED
    }
}