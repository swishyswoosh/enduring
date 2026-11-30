package app.enduring

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class CalendarRefreshJob : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var running: Pair<JobParameters, Job>? = null

    override fun onStartJob(params: JobParameters): Boolean {
        running?.second?.cancel()
        val job = scope.launch {
            try {
                CalendarRepository.open(this@CalendarRefreshJob).refreshRemoteCalendars()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // The next scheduled run can retry without discarding cached entries.
            } finally {
                if (running?.first === params) {
                    running = null
                    jobFinished(params, false)
                }
            }
        }
        running = params to job
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        if (running?.first?.jobId == params.jobId) {
            val job = running?.second
            running = null
            job?.cancel()
        }
        return true
    }

    override fun onDestroy() {
        running = null
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        // Keep this away from the low IDs allocated incrementally by widget work.
        private const val DAILY_REFRESH_JOB_ID = 0x454e44

        fun schedule(context: Context) {
            val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
            if (scheduler.getPendingJob(DAILY_REFRESH_JOB_ID) != null) return
            val job = JobInfo.Builder(DAILY_REFRESH_JOB_ID, ComponentName(context, CalendarRefreshJob::class.java))
                .setPersisted(true)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPeriodic(TimeUnit.DAYS.toMillis(1))
                .build()
            scheduler.schedule(job)
        }
    }
}
