package space.woodpeckersnest.groceryrun

import android.app.Application
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import space.woodpeckersnest.groceryrun.data.AppDatabase
import space.woodpeckersnest.groceryrun.worker.CalendarSyncWorker
import java.util.concurrent.TimeUnit

// Custom Application class - holds the single AppContainer instance
// used to obtain repositories throughout the app's lifetime.
class GroceryRunApplication : Application() {
    lateinit var container: AppContainer
        private set

    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)

        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.NOT_REQUIRED)
            .build()

        val syncRequest = PeriodicWorkRequestBuilder<CalendarSyncWorker>(6, TimeUnit.HOURS)
            .setConstraints(constraints)
            .build()

        WorkManager.getInstance(this).enqueueUniquePeriodicWork(
            "CalendarSyncWork",
            ExistingPeriodicWorkPolicy.KEEP,
            syncRequest
        )

        syncCalendarOnMenuChanges()
    }

    // Queues a calendar sync whenever the menu content changes: entries added or
    // removed, recipes renamed or deleted. It also fires once at startup, which
    // covers a restart after importing a backup.
    private fun syncCalendarOnMenuChanges() {
        val menuEntryDao = AppDatabase.getInstance(this).menuEntryDao()
        applicationScope.launch {
            combine(menuEntryDao.observeAllEntries(), container.recipeRepository.allRecipes) { entries, recipes ->
                val recipeNames = recipes.associate { it.id to it.name }
                entries.map { it.date to recipeNames[it.recipeId] }
            }
                .distinctUntilChanged()
                .collect { CalendarSyncWorker.enqueue(this@GroceryRunApplication) }
        }
    }
}
