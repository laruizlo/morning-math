package io.github.laruizlo.morningmath

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Looks for new papers from time to time, also when the app is closed, and tells the user about them. */
class CheckService : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        thread {
            try {
                val fresh = Library(applicationContext).sync()
                if (fresh.isNotEmpty() && Preferences(applicationContext).notify) notifyAbout(this, fresh)
            } catch (e: Exception) {
                Log.w("MorningMath", "Couldn't check for new papers", e) // the next run tries again
            }
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters) = false

    companion object {
        private const val JOB = 1
        private const val CHANNEL = "new_papers"
        const val NOTIFICATION = 1

        /** [restart] applies changed settings to checks that are already planned. */
        fun schedule(context: Context, restart: Boolean = false) {
            val preferences = Preferences(context)
            val scheduler = context.getSystemService(JobScheduler::class.java)
            if (!restart && scheduler.getPendingJob(JOB) != null) return // scheduling again would restart the wait
            scheduler.schedule(
                JobInfo.Builder(JOB, ComponentName(context, CheckService::class.java))
                    .setPeriodic(TimeUnit.HOURS.toMillis(preferences.hoursBetweenChecks.toLong()))
                    .setRequiredNetworkType(
                        if (preferences.wifiOnly) JobInfo.NETWORK_TYPE_UNMETERED else JobInfo.NETWORK_TYPE_ANY,
                    )
                    .setPersisted(true)
                    .build(),
            )
        }

        fun notifyAbout(context: Context, papers: List<Paper>) {
            if (Build.VERSION.SDK_INT >= 33 &&
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) return
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, context.getString(R.string.channel_name), NotificationManager.IMPORTANCE_DEFAULT),
            )
            val titles = papers.map { plainTex(it.title) }
            val lines = Notification.InboxStyle()
            titles.forEach { lines.addLine(it) }
            val open = PendingIntent.getActivity(
                context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
            )
            manager.notify(
                NOTIFICATION,
                Notification.Builder(context, CHANNEL)
                    .setSmallIcon(R.drawable.ic_notification)
                    .setColor(context.getColor(R.color.icon_background))
                    .setContentTitle(context.resources.getQuantityString(R.plurals.new_papers, papers.size, papers.size))
                    .setContentText(titles.first())
                    .setStyle(lines)
                    .setContentIntent(open)
                    .setAutoCancel(true)
                    .build(),
            )
        }
    }
}
