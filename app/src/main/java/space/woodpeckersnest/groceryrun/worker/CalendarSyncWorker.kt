package space.woodpeckersnest.groceryrun.worker

import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import space.woodpeckersnest.groceryrun.data.AppDatabase
import space.woodpeckersnest.groceryrun.data.CalendarSyncManager
import space.woodpeckersnest.groceryrun.data.repository.UserPreferencesRepository
import java.time.LocalDate

class CalendarSyncWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        return try {
            // A failed sync is not retried here: the next menu change or periodic run does it,
            // and a pending retry would delay the syncs queued after it.
            syncNow(applicationContext)
            Result.success()
        } catch (e: Exception) {
            e.printStackTrace()
            Result.retry()
        }
    }

    companion object {
        private const val ONE_TIME_WORK_NAME = "CalendarSyncNow"

        // Prevents concurrent syncs (periodic, on change, manual) from creating duplicates.
        private val mutex = Mutex()

        // Queues a sync; requests are run one after another.
        fun enqueue(context: Context) {
            WorkManager.getInstance(context).enqueueUniqueWork(
                ONE_TIME_WORK_NAME,
                ExistingWorkPolicy.APPEND_OR_REPLACE,
                OneTimeWorkRequestBuilder<CalendarSyncWorker>().build()
            )
        }

        // Syncs the whole menu to the selected calendar.
        // Returns false if no calendar is selected, permissions are missing or writing failed.
        suspend fun syncNow(context: Context): Boolean = mutex.withLock {
            withContext(Dispatchers.IO) {
                val calendarId = UserPreferencesRepository(context).selectedCalendarId
                if (calendarId == -1L || !hasCalendarPermissions(context)) return@withContext false

                val db = AppDatabase.getInstance(context)
                val recipeNames = db.recipeDao().getAllRecipesList().associate { it.id to it.name }

                // Entries come ordered by ID, so each day keeps the order shown in the app
                val menu = db.menuEntryDao().getAllEntries()
                    .mapNotNull { entry ->
                        val name = recipeNames[entry.recipeId] ?: return@mapNotNull null
                        LocalDate.parse(entry.date) to name
                    }
                    .groupBy({ it.first }, { it.second })

                CalendarSyncManager.syncMenuToCalendar(context, calendarId, menu)
            }
        }

        private fun hasCalendarPermissions(context: Context): Boolean {
            return ContextCompat.checkSelfPermission(context, android.Manifest.permission.WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED &&
                    ContextCompat.checkSelfPermission(context, android.Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED
        }
    }
}
