package net.broodjeaap.onetrack.refresh

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.flow.first
import net.broodjeaap.onetrack.data.AccountState
import net.broodjeaap.onetrack.web.NotLoggedInException
import net.broodjeaap.onetrack.OneTrackApp
import java.time.Duration
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

const val DAILY_SYNC_WORK = "account-sync"
const val SYNC_WORK = "account-sync-now"
const val DAILY_SYNC_HOUR = 6

/** Daily account sync, first run at the next [DAILY_SYNC_HOUR]:00 so new parcels are there in the morning. */
fun scheduleDailySync(context: Context) {
    val now = ZonedDateTime.now()
    var next = now.withHour(DAILY_SYNC_HOUR).withMinute(0).withSecond(0).withNano(0)
    if (!next.isAfter(now)) next = next.plusDays(1)
    WorkManager.getInstance(context).enqueueUniquePeriodicWork(
        DAILY_SYNC_WORK,
        ExistingPeriodicWorkPolicy.KEEP,
        PeriodicWorkRequestBuilder<AccountSyncWorker>(1, TimeUnit.DAYS)
            .setInitialDelay(Duration.between(now, next))
            .setConstraints(Constraints(requiredNetworkType = NetworkType.CONNECTED))
            .build(),
    )
}

private const val ONLY_CARRIER = "carrier"

/** Syncs connected accounts now; [carrierId] is also checked when not (yet) connected, e.g. right after logging in. */
fun syncAccountsNow(context: Context, carrierId: String? = null) {
    val request = OneTimeWorkRequestBuilder<AccountSyncWorker>().setInputData(workDataOf(ONLY_CARRIER to carrierId)).build()
    WorkManager.getInstance(context).enqueueUniqueWork(SYNC_WORK, ExistingWorkPolicy.REPLACE, request)
}

/**
 * Imports new undelivered parcels from every connected carrier account, then refreshes them.
 * "Connected" follows the session: a successful sync sets it, a redirect to the login page clears it.
 */
class AccountSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as OneTrackApp
        val states = app.accounts.accounts.first()
        val alsoCheck = inputData.getString(ONLY_CARRIER)
        var added = false
        for (carrier in app.carriers.all) {
            val state = states[carrier.id] ?: AccountState()
            if (carrier.accountUrl == null || (!state.connected && carrier.id != alsoCheck)) continue
            val error = userError("Timed out loading account page") {
                val parcels = try {
                    carrier.fetchAccountParcels()
                } catch (e: NotLoggedInException) {
                    app.accounts.update(carrier.id) { it.copy(connected = false, lastError = null) }
                    return@userError
                }
                for (p in parcels) {
                    if (p.trackingCode !in state.imported && app.repository.add(carrier.id, p.trackingCode, p.postcode, p.label)) {
                        added = true
                    }
                }
                // Only codes still listed are kept, so the list stays bounded.
                app.accounts.update(carrier.id) {
                    it.copy(connected = true, lastSync = System.currentTimeMillis(), lastError = null, imported = parcels.map { p -> p.trackingCode })
                }
            }
            if (error != null) app.accounts.update(carrier.id) { it.copy(lastError = error) }
        }
        if (added) refreshNow(applicationContext)
        return Result.success()
    }
}
