package com.example.meditationapplication.service

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.meditationapplication.MeditationApp
import com.example.meditationapplication.data.repository.SyncResult
import java.time.Duration

/** Фонова синхронізація. Якщо сервер недоступний, WorkManager повторює її пізніше. */
class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val container = (applicationContext as MeditationApp).container
        return when (container.accountRepository.sync()) {
            SyncResult.RETRY -> Result.retry()
            else -> Result.success()
        }
    }
}

class SyncScheduler(private val context: Context) {

    /** Нова зміна замінює поточне завдання: повторна відправка на сервері безпечна. */
    fun request() {
        val work = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(Constraints(requiredNetworkType = NetworkType.CONNECTED))
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, Duration.ofSeconds(30))
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.REPLACE, work)
    }

    private companion object {
        const val WORK_NAME = "data_sync"
    }
}
