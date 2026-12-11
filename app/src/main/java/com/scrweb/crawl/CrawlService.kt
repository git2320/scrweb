package com.scrweb.crawl

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.scrweb.MainActivity
import com.scrweb.R
import com.scrweb.data.IndexStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class CrawlService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var lastNotifyAt = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            val running = job
            if (running == null) {
                CrawlManager.update {
                    it.copy(running = false, error = "Download paused — resume it from the saved list.")
                }
                finish()
            } else {
                // Let the crawl write its resume state, then the job's finally stops the service.
                running.cancel()
            }
            return START_NOT_STICKY
        }

        val request = intent ?: return START_NOT_STICKY
        val resumeId = request.getStringExtra(EXTRA_RESUME_ID)
        val url = request.getStringExtra(EXTRA_URL)
        if (resumeId == null && url == null) return START_NOT_STICKY
        if (CrawlManager.state.value.running) return START_NOT_STICKY

        val options = CrawlOptions(
            depth = request.getIntExtra(EXTRA_DEPTH, 2),
            maxPages = request.getIntExtra(EXTRA_MAX_PAGES, 200),
            useSitemap = request.getBooleanExtra(EXTRA_SITEMAP, true),
            downloadVideos = request.getBooleanExtra(EXTRA_DOWNLOAD_VIDEOS, false),
            allowExternalAssets = request.getBooleanExtra(EXTRA_EXTERNAL_ASSETS, true)
        )

        createChannel()
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            buildNotification("Preparing offline copy…", "Starting download", true),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            } else {
                0
            }
        )

        wakeLock = (getSystemService(PowerManager::class.java))
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "scrweb:crawl")
            .apply {
                setReferenceCounted(false)
                acquire(60 * 60 * 1000L)
            }

        CrawlManager.update {
            it.copy(
                running = true,
                title = "",
                done = 0,
                total = 0,
                assets = 0,
                bytes = 0,
                currentUrl = "",
                siteId = null,
                error = null
            )
        }

        val appContext = applicationContext
        val indexStore = IndexStore(appContext)
        val existingTitle = resumeId?.let { indexStore.get(it)?.title }.orEmpty()
        CrawlManager.update { it.copy(title = existingTitle, siteId = resumeId) }

        job = scope.launch {
            try {
                val crawler = Crawler(
                    index = indexStore,
                    initialOptions = options,
                    onProgress = { progress ->
                        CrawlManager.update {
                            it.copy(
                                done = progress.done,
                                total = progress.total,
                                assets = progress.assets,
                                bytes = progress.bytes,
                                currentUrl = progress.currentUrl
                            )
                        }
                        maybeNotify(progress)
                    },
                    resumingSiteId = resumeId
                )
                val site = crawler.crawl(url)
                CrawlManager.update {
                    it.copy(
                        running = false,
                        title = site.title,
                        done = site.pageCount,
                        total = site.pageCount,
                        assets = site.assetCount,
                        bytes = site.bytes,
                        currentUrl = "",
                        siteId = site.id,
                        finishedTick = it.finishedTick + 1
                    )
                }
                notifyFinished(site.title, site.pageCount)
            } catch (e: CancellationException) {
                CrawlManager.update {
                    it.copy(running = false, error = "Download paused — resume it from the saved list.")
                }
                throw e
            } catch (e: Exception) {
                CrawlManager.update {
                    it.copy(running = false, error = e.message ?: "Download failed")
                }
            } finally {
                finish()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        job?.cancel()
        scope.cancel()
        releaseWakeLock()
        super.onDestroy()
    }

    private fun finish() {
        releaseWakeLock()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun releaseWakeLock() {
        try {
            wakeLock?.takeIf { it.isHeld }?.release()
        } catch (_: Exception) {
            // ignored
        }
        wakeLock = null
    }

    private fun maybeNotify(progress: CrawlProgress) {
        val now = System.currentTimeMillis()
        if (now - lastNotifyAt < 900) return
        lastNotifyAt = now
        val text = "${progress.done} pages · ${progress.assets} files"
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(
            NOTIFICATION_ID,
            buildNotification("Saving website offline…", text, false)
        )
    }

    private fun notifyFinished(title: String, pages: Int) {
        try {
            val manager = getSystemService(NotificationManager::class.java)
            val notification = NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_scrweb)
                .setContentTitle("Saved for offline")
                .setContentText("$title · $pages pages")
                .setContentIntent(contentIntent())
                .setAutoCancel(true)
                .build()
            manager.notify(FINISHED_ID, notification)
        } catch (_: Exception) {
            // Notification permission may be denied; the app still works.
        }
    }

    private fun buildNotification(title: String, text: String, indeterminate: Boolean): Notification {
        val cancelIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, CrawlService::class.java).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_scrweb)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(contentIntent())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(0, 0, indeterminate)
            .addAction(0, "Pause", cancelIntent)
            .build()
    }

    private fun contentIntent(): PendingIntent = PendingIntent.getActivity(
        this,
        1,
        Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    private fun createChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Offline downloads",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Progress while scrweb saves a website for offline reading."
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    companion object {
        const val ACTION_CANCEL = "com.scrweb.action.CANCEL_DOWNLOAD"
        private const val CHANNEL_ID = "scrweb_downloads"
        private const val NOTIFICATION_ID = 41
        private const val FINISHED_ID = 42
        private const val EXTRA_URL = "url"
        private const val EXTRA_DEPTH = "depth"
        private const val EXTRA_MAX_PAGES = "max_pages"
        private const val EXTRA_SITEMAP = "sitemap"
        private const val EXTRA_DOWNLOAD_VIDEOS = "download_videos"
        private const val EXTRA_EXTERNAL_ASSETS = "external_assets"
        private const val EXTRA_RESUME_ID = "resume_site_id"

        fun start(context: Context, url: String, options: CrawlOptions) {
            val intent = Intent(context, CrawlService::class.java)
                .putExtra(EXTRA_URL, url)
                .putExtra(EXTRA_DEPTH, options.depth)
                .putExtra(EXTRA_MAX_PAGES, options.maxPages)
                .putExtra(EXTRA_SITEMAP, options.useSitemap)
                .putExtra(EXTRA_DOWNLOAD_VIDEOS, options.downloadVideos)
                .putExtra(EXTRA_EXTERNAL_ASSETS, options.allowExternalAssets)
            ContextCompat.startForegroundService(context, intent)
        }

        fun resume(context: Context, siteId: String) {
            val intent = Intent(context, CrawlService::class.java)
                .putExtra(EXTRA_RESUME_ID, siteId)
            ContextCompat.startForegroundService(context, intent)
        }

        fun cancel(context: Context) {
            context.startService(
                Intent(context, CrawlService::class.java).setAction(ACTION_CANCEL)
            )
        }
    }
}
