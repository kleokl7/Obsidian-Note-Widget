package com.kleanthi.obsidianwidget.widget

import android.content.Context
import android.util.Log
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.kleanthi.obsidianwidget.vault.VaultTaskIndex

/**
 * Builds and refreshes the vault task index off the widget's load path.
 * Widgets with a ```tasks block call [request] on every refresh; the scan
 * itself runs here and refreshes the widgets as it saves progress.
 */
class TaskIndexWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result {
        return try {
            VaultTaskIndex(applicationContext).scan(
                stop = { isStopped },
                onProgress = { WidgetRefresher.refreshAll(applicationContext) },
            )
            Result.success()
        } catch (t: Throwable) {
            Log.w("TaskIndexWorker", "scan failed", t)
            Result.retry()
        }
    }

    companion object {
        private const val WORK_NAME = "task_index"
        private const val FRESH_MS = 5 * 60_000L

        /** Starts a scan unless one is running or the last full scan is under 5 minutes old. */
        fun request(context: Context, force: Boolean = false) {
            val index = VaultTaskIndex(context)
            val fresh = index.isComplete &&
                System.currentTimeMillis() - index.lastScanAt < FRESH_MS
            if (fresh && !force) return
            WorkManager.getInstance(context).enqueueUniqueWork(
                WORK_NAME,
                ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<TaskIndexWorker>()
                    .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                    .build()
            )
        }
    }
}
