package com.familytracker.app

import android.content.Context
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.google.firebase.auth.FirebaseAuth
import java.util.concurrent.TimeUnit

/** Har 15 min: service mar gayi ho to wapas jagao */
class KeepAliveWorker(c: Context, p: WorkerParameters) : Worker(c, p) {
    override fun doWork(): Result {
        if (Prefs(applicationContext).serviceEnabled && FirebaseAuth.getInstance().currentUser != null) {
            ChildService.start(applicationContext)
        }
        return Result.success()
    }

    companion object {
        fun schedule(c: Context) {
            val req = PeriodicWorkRequestBuilder<KeepAliveWorker>(15, TimeUnit.MINUTES).build()
            WorkManager.getInstance(c).enqueueUniquePeriodicWork("keepalive", ExistingPeriodicWorkPolicy.KEEP, req)
        }
        fun cancel(c: Context) { WorkManager.getInstance(c).cancelUniqueWork("keepalive") }
    }
}
