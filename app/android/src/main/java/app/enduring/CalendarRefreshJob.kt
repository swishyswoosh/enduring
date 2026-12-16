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
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class CalendarRefreshJob : JobService() {
    private class RunningRefresh(val parameters: JobParameters, val job: Job)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val running = mutableMapOf<Int, RunningRefresh>()

    override fun onStartJob(params: JobParameters): Boolean {
        val id = params.jobId
        running.remove(id)?.job?.cancel()
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val repository = CalendarRepository.open(this@CalendarRefreshJob)
                if (id == INITIAL_REFRESH_JOB_ID) repository.refreshInitialCalendar()
                else repository.refreshRemoteCalendars(skipInitial = INITIAL_REFRESH_JOB_ID in running)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Leave the retry to the periodic refresh and keep the saved excerpts available.
            } finally {
                if (running[id]?.parameters === params) {
                    running.remove(id)
                    jobFinished(params, false)
                }
            }
        }
        running[id] = RunningRefresh(params, job)
        job.start()
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        running.remove(params.jobId)?.job?.cancel()
        return true
    }

    override fun onDestroy() {
        running.clear()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        // Use high JobScheduler IDs to reduce overlap with WorkManager's widget retry jobs.
        private const val DAILY_REFRESH_JOB_ID = 0x454e44
        private const val INITIAL_REFRESH_JOB_ID = 0x454e45

        fun schedule(context: Context) = schedule(context, DAILY_REFRESH_JOB_ID, periodic = true)

        internal fun scheduleInitial(context: Context) = schedule(context, INITIAL_REFRESH_JOB_ID, periodic = false)

        internal fun initialPending(context: Context): Boolean =
            context.getSystemService(JobScheduler::class.java)?.getPendingJob(INITIAL_REFRESH_JOB_ID) != null

        private fun schedule(context: Context, id: Int, periodic: Boolean) {
            val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
            if (scheduler.getPendingJob(id) != null) return
            val job = JobInfo.Builder(id, ComponentName(context, CalendarRefreshJob::class.java))
                .setPersisted(true)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .apply { if (periodic) setPeriodic(TimeUnit.DAYS.toMillis(1)) }
                .build()
            scheduler.schedule(job)
        }
    }
}
