package com.albumwidget.app

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Looks for new photos in the album while the app is closed and puts the newest on the widget. */
class SyncJob : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        job = scope.launch {
            val worked = runCatching { check(applicationContext) }.isSuccess
            jobFinished(params, !worked)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        job?.cancel()
        return true
    }

    companion object {
        private const val JOB_ID = 1

        /** Turns the background check on at the chosen pace, or off when [hours] is 0. */
        fun schedule(context: Context, hours: Int) {
            // The background check is an extra; a phone that refuses it must still open the app.
            runCatching { scheduleOrThrow(context, hours) }
        }

        private fun scheduleOrThrow(context: Context, hours: Int) {
            val scheduler = context.getSystemService(JobScheduler::class.java)
            if (hours <= 0) {
                scheduler.cancel(JOB_ID)
                return
            }
            val period = hours * 3_600_000L
            // Scheduling again would restart the wait, so leave a matching job alone.
            if (scheduler.getPendingJob(JOB_ID)?.intervalMillis == period) return
            scheduler.schedule(
                JobInfo.Builder(JOB_ID, ComponentName(context, SyncJob::class.java))
                    .setPeriodic(period)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPersisted(true)
                    .build()
            )
        }

        /**
         * Reads the album again. If photos were added, the widget moves to the newest one;
         * if the photo it was showing is gone, it moves to a photo that still exists.
         */
        suspend fun check(context: Context) {
            val repo = AlbumRepo(context)
            val link = repo.albumUrl ?: return
            val before = repo.photos
            if (before.isEmpty()) return
            val shown = before[repo.currentIndex()]
            val after = repo.sync(link)
            val known = before.mapTo(HashSet()) { it.id }
            val target = after.lastOrNull { it.id !in known } ?: after[repo.currentIndex()]
            if (target.id != shown.id) {
                repo.setCurrent(after.indexOf(target))
                WidgetUpdater.render(context, target)
            }
        }
    }
}
