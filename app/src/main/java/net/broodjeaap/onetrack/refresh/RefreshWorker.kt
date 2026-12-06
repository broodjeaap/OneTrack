package net.broodjeaap.onetrack.refresh

import android.Manifest
import android.app.ActivityManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import net.broodjeaap.onetrack.MainActivity
import net.broodjeaap.onetrack.OneTrackApp
import net.broodjeaap.onetrack.R
import net.broodjeaap.onetrack.carrier.TrackUpdate
import net.broodjeaap.onetrack.data.Parcel
import net.broodjeaap.onetrack.updateLauncherIcon
import java.util.concurrent.TimeUnit

const val CHANNEL_ID = "parcel_updates"
const val PERIODIC_WORK = "parcel-refresh"
const val MANUAL_WORK = "parcel-refresh-now"

fun createNotificationChannel(context: Context) {
    context.getSystemService(NotificationManager::class.java).createNotificationChannel(
        NotificationChannel(CHANNEL_ID, "Parcel updates", NotificationManager.IMPORTANCE_DEFAULT)
    )
}

fun schedulePeriodicRefresh(context: Context) {
    WorkManager.getInstance(context).enqueueUniquePeriodicWork(
        PERIODIC_WORK,
        ExistingPeriodicWorkPolicy.KEEP,
        PeriodicWorkRequestBuilder<RefreshWorker>(2, TimeUnit.HOURS)
            .setConstraints(Constraints(requiredNetworkType = NetworkType.CONNECTED))
            .build(),
    )
}

/** REPLACE so a parcel added during a running refresh is still picked up. */
fun refreshNow(context: Context) {
    WorkManager.getInstance(context)
        .enqueueUniqueWork(MANUAL_WORK, ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<RefreshWorker>().build())
}

/** True while the unique work [name] is queued or running. */
fun workActive(context: Context, name: String): Flow<Boolean> =
    WorkManager.getInstance(context).getWorkInfosForUniqueWorkFlow(name).map { infos ->
        infos.any { it.state == WorkInfo.State.RUNNING || it.state == WorkInfo.State.ENQUEUED }
    }

/** Runs [block]; returns null on success, else the message to show the user. Real cancellation is rethrown. */
internal suspend fun userError(timeoutMessage: String, block: suspend () -> Unit): String? = try {
    block()
    null
} catch (e: TimeoutCancellationException) { // before CancellationException: it is one
    timeoutMessage
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    e.message ?: e.javaClass.simpleName
}

class RefreshWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as OneTrackApp
        val repository = app.repository
        for (parcel in repository.parcels.first().filter { it.expected }) {
            val now = System.currentTimeMillis()
            val carrier = app.carriers.byId(parcel.carrierId)
            if (carrier == null) {
                repository.update(parcel.id) { it.copy(lastError = "Unsupported carrier: ${parcel.carrierId}", lastChecked = now) }
                continue
            }
            val error = userError("Timed out loading tracking page") {
                val u = carrier.track(parcel.trackingCode, parcel.postcode)
                repository.update(parcel.id) {
                    it.copy(
                        status = u.status,
                        statusText = u.statusText,
                        etaStart = u.etaStart,
                        etaEnd = u.etaEnd,
                        events = u.events,
                        otherIds = (it.otherIds + u.otherIds).distinct(), // kept, so a re-import stays recognized
                        lastChecked = now,
                        lastError = null,
                    )
                }
                if (parcel.lastChecked != null && (u.status != parcel.status || u.statusText != parcel.statusText)) {
                    notifyChange(parcel, u)
                }
            }
            if (error != null) repository.update(parcel.id) { it.copy(lastError = error, lastChecked = now) }
        }
        // While visible, MainActivity.onStop switches the icon instead.
        val process = ActivityManager.RunningAppProcessInfo().also { ActivityManager.getMyMemoryState(it) }
        if (process.importance > ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE) updateLauncherIcon(app, repository.parcels.first())
        return Result.success()
    }

    private fun notifyChange(parcel: Parcel, u: TrackUpdate) {
        val ctx = applicationContext
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val notification = NotificationCompat.Builder(ctx, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_active_foreground)
            .setContentTitle(parcel.label ?: parcel.trackingCode)
            .setContentText(u.statusText)
            .setAutoCancel(true)
            .setContentIntent(
                PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            )
            .build()
        NotificationManagerCompat.from(ctx).notify(parcel.id.hashCode(), notification)
    }
}
