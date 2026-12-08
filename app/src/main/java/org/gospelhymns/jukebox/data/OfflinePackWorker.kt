package org.gospelhymns.jukebox.data

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.delay
import org.gospelhymns.jukebox.AudioMix
import org.gospelhymns.jukebox.GospelApp
import org.gospelhymns.jukebox.ui.Zh
import java.util.concurrent.TimeUnit

/** Downloads lyrics and audio for a chosen list, one hymn at a time. */
class OfflinePackWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val numbers = inputData.getIntArray(NUMBERS) ?: return Result.failure()
        val app = applicationContext as GospelApp
        var failures = 0
        numbers.forEachIndexed { index, number ->
            if (isStopped) return Result.success()
            setProgress(workDataOf("done" to index, "total" to numbers.size, "current" to number))
            runCatching { setForeground(foreground(index, numbers.size)) }
            val fetched = try {
                val loaded = app.repository.open(number)
                val audio = app.audioLibrary.ensure(loaded.detail, AudioMix.Vocal)
                !loaded.fromCache || audio
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failures += 1
                false
            }
            if (fetched) delay(PAUSE_MS)
        }
        val note = if (failures > 0) Zh.downloadsFailed else ""
        setProgress(workDataOf("done" to numbers.size, "total" to numbers.size, "current" to -1, "note" to note))
        return Result.success()
    }

    private fun foreground(done: Int, total: Int): ForegroundInfo {
        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "詩歌下載", NotificationManager.IMPORTANCE_LOW),
            )
        }
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(Zh.downloadPackRunning)
            .setContentText("$done / $total")
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .build()
        return if (Build.VERSION.SDK_INT >= 29) {
            ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        const val NAME = "offline-pack"
        private const val NUMBERS = "numbers"
        private const val CHANNEL = "offline-pack"
        private const val NOTIFICATION_ID = 43
        private const val PAUSE_MS = 1_500L

        fun enqueue(context: Context, numbers: IntArray, wifiOnly: Boolean) {
            val network = if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED
            val request = OneTimeWorkRequestBuilder<OfflinePackWorker>()
                .setInputData(workDataOf(NUMBERS to numbers))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(network).build())
                .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(NAME, ExistingWorkPolicy.REPLACE, request)
        }
    }
}
