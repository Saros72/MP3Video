package app.mp3video

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.net.Uri
import android.provider.Settings
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.FFmpegSessionCompleteCallback
import com.arthenica.ffmpegkit.LogCallback
import com.arthenica.ffmpegkit.ReturnCode
import com.arthenica.ffmpegkit.StatisticsCallback
import java.io.File

// Výsledek ukládání hotového souboru: text pro uživatele a případně adresa souboru (pro tlačítko Přehrát)
class SaveResult(val message: String, val uri: Uri? = null)

// Jedna úloha pro službu. Lambdy nesmí držet odkaz na aktivitu, služba může běžet déle než ona.
class RenderJob(
    val kind: JobState.Kind,
    val title: String,
    val command: String,
    val durationSec: Double,          // 0 = neznámá, ukazatel je pak neurčitý
    val target: Class<*>,             // obrazovka, která se otevře klepnutím na notifikaci
    val tempFile: File?,              // dočasný výstup, služba ho na konci smaže
    val runningText: String,          // text notifikace, když není známý průběh
    val cancelText: String,
    val failText: (Context, Int, String) -> String,
    val save: (Context) -> SaveResult,
)

// Sdílený stav úlohy. Aktivity ho jen čtou a po návratu se na běžící úlohu znovu napojí.
object JobState {
    enum class Kind { RENDER, CLI }
    enum class Phase { IDLE, RUNNING, SAVING, DONE, FAILED, CANCELLED }

    private val lock = Any()
    private val log = StringBuilder()
    private var logTotal = 0L

    @Volatile var kind: Kind? = null
    @Volatile var phase = Phase.IDLE
    @Volatile var progress = -1.0        // 0..1, -1 = neznámý
    @Volatile var message: String? = null
    @Volatile var resultUri: Uri? = null
    @Volatile var sessionId = -1L
    @Volatile var listener: (() -> Unit)? = null

    val active: Boolean get() = phase == Phase.RUNNING || phase == Phase.SAVING

    fun begin(k: Kind): Boolean {
        synchronized(lock) {
            if (active) return false
            kind = k
            phase = Phase.RUNNING
            progress = -1.0
            message = null
            resultUri = null
            sessionId = -1L
            log.setLength(0)
        }
        return true
    }

    fun finish(p: Phase, text: String, uri: Uri? = null) {
        synchronized(lock) {
            if (p == Phase.DONE) progress = 1.0
            message = text
            resultUri = uri
            if (kind == Kind.CLI) appendLocked("\n$text\n\n")
            phase = p
        }
        changed()
    }

    fun appendLog(s: String, notify: Boolean = true) {
        synchronized(lock) { appendLocked(s) }
        if (notify) changed()
    }

    private fun appendLocked(s: String) {
        log.append(s)
        logTotal += s.length
        if (log.length > 60000) log.delete(0, log.length - 40000)
    }

    // Text přidaný do logu od chvíle, kdy obrazovka naposledy zobrazila `shown` znaků
    fun logSince(shown: Long): Pair<String, Long> = synchronized(lock) {
        val n = (logTotal - shown).toInt().coerceIn(0, log.length)
        log.substring(log.length - n) to logTotal
    }

    fun logTotal(): Long = synchronized(lock) { logTotal }

    fun logTail(n: Int): String = synchronized(lock) { log.takeLast(n).toString() }

    fun clearLog() = synchronized(lock) { log.setLength(0) }

    fun changed() {
        listener?.invoke()
    }
}

// Při spuštění úlohy jednou požádá o oprávnění k notifikacím (Android 13+) a při dalším spuštění o výjimku
// z optimalizace baterie. Úloha běží i bez nich. Dva dialogy najednou se nezobrazují.
@SuppressLint("BatteryLife")
fun askStartupPermissions(activity: Activity) {
    val prefs = activity.getSharedPreferences("app_settings", Context.MODE_PRIVATE)

    if (Build.VERSION.SDK_INT >= 33 &&
        activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
        PackageManager.PERMISSION_GRANTED &&
        !prefs.getBoolean("notifications_asked", false)
    ) {
        prefs.edit().putBoolean("notifications_asked", true).apply()
        activity.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1001)
        return
    }

    val pm = activity.getSystemService(PowerManager::class.java)
    if (!pm.isIgnoringBatteryOptimizations(activity.packageName) &&
        !prefs.getBoolean("battery_asked", false)
    ) {
        prefs.edit().putBoolean("battery_asked", true).apply()
        try {
            activity.startActivity(
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                    .setData(Uri.parse("package:" + activity.packageName))
            )
        } catch (_: Throwable) {
        }
    }
}

// Služba na popředí: drží běžící ffmpeg, aby ho Android nezabil po odchodu z aplikace.
// Používá ji render videa i příkazový řádek.
class RenderService : Service() {

    companion object {
        const val ACTION_CANCEL = "app.mp3video.CANCEL"
        private const val CH_RUN = "render"
        private const val CH_DONE = "render_done"
        private const val ID_RUN = 1
        private const val ID_DONE = 2

        @Volatile private var pending: RenderJob? = null

        fun start(context: Context, job: RenderJob) {
            pending = job
            try {
                context.startForegroundService(Intent(context, RenderService::class.java))
            } catch (t: Throwable) {
                pending = null
                JobState.finish(
                    JobState.Phase.FAILED,
                    context.getString(R.string.err_render_failed) + "\n" + (t.message ?: "")
                )
            }
        }

        fun cancel() {
            val id = JobState.sessionId
            if (id >= 0) FFmpegKit.cancel(id)
        }
    }

    private var wakeLock: PowerManager.WakeLock? = null
    private var currentJob: RenderJob? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            cancel()
            if (!JobState.active) stopSelf()
            return START_NOT_STICKY
        }

        val job = pending
        pending = null
        createChannels()
        // Po startForegroundService je nutné do pár sekund zavolat startForeground
        startForeground(
            ID_RUN,
            runningNotification(job, -1.0),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        )

        if (job == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        currentJob = job
        acquireWakeLock()
        execute(job)
        return START_NOT_STICKY
    }

    // Systém hlídá dobu běhu služby; po vypršení úlohu zrušíme a službu ukončíme
    override fun onTimeout(startId: Int, fgsType: Int) {
        timeout()
    }

    override fun onTimeout(startId: Int) {
        timeout()
    }

    private fun timeout() {
        cancel()
        Handler(Looper.getMainLooper()).postDelayed({ stopSelf() }, 3000)
    }

    override fun onDestroy() {
        releaseWakeLock()
        super.onDestroy()
    }

    private fun execute(job: RenderJob) {
        var lastPercent = -1
        val session = FFmpegKit.executeAsync(
            job.command,
            FFmpegSessionCompleteCallback { s -> finishJob(job, s.returnCode) },
            LogCallback { l -> JobState.appendLog(l.message, notify = job.kind == JobState.Kind.CLI) },
            StatisticsCallback { st ->
                if (job.durationSec > 0) {
                    val p = (st.time.toDouble() / 1000.0 / job.durationSec).coerceIn(0.0, 1.0)
                    JobState.progress = p
                    val percent = (p * 100).toInt()
                    if (percent != lastPercent) {
                        lastPercent = percent
                        postNotification(ID_RUN, runningNotification(job, p))
                    }
                    JobState.changed()
                }
            }
        )
        JobState.sessionId = session.sessionId
    }

    private fun finishJob(job: RenderJob, rc: ReturnCode?) {
        try {
            when {
                ReturnCode.isSuccess(rc) -> {
                    JobState.phase = JobState.Phase.SAVING
                    JobState.changed()
                    try {
                        val result = job.save(applicationContext)
                        JobState.finish(JobState.Phase.DONE, result.message, result.uri)
                    } catch (t: Throwable) {
                        JobState.finish(
                            JobState.Phase.FAILED,
                            getString(R.string.err_save, t.message ?: t.toString())
                        )
                    }
                }
                ReturnCode.isCancel(rc) ->
                    JobState.finish(JobState.Phase.CANCELLED, job.cancelText)
                else -> JobState.finish(
                    JobState.Phase.FAILED,
                    job.failText(applicationContext, rc?.value ?: -1, JobState.logTail(600))
                )
            }
        } finally {
            job.tempFile?.delete()
            releaseWakeLock()
            stopForeground(STOP_FOREGROUND_REMOVE)
            postResultNotification(job)
            stopSelf()
        }
    }

    // ---------- Notifikace ----------

    private fun createChannels() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CH_RUN, getString(R.string.notif_channel_run), NotificationManager.IMPORTANCE_LOW)
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_DONE, getString(R.string.notif_channel_done), NotificationManager.IMPORTANCE_DEFAULT)
        )
    }

    private fun postNotification(id: Int, n: Notification) {
        getSystemService(NotificationManager::class.java).notify(id, n)
    }

    private fun openIntent(job: RenderJob?): PendingIntent {
        val target = job?.target ?: MainActivity::class.java
        return PendingIntent.getActivity(
            this,
            0,
            Intent(this, target).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    private fun runningNotification(job: RenderJob?, p: Double): Notification {
        val text = if (p >= 0) {
            getString(R.string.status_rendering_pct, (p * 100).toInt())
        } else {
            job?.runningText ?: getString(R.string.status_rendering)
        }
        val cancelIntent = PendingIntent.getService(
            this,
            0,
            Intent(this, RenderService::class.java).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val cancelAction = Notification.Action.Builder(
            Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel),
            getString(R.string.btn_cancel),
            cancelIntent
        ).build()

        val builder = Notification.Builder(this, CH_RUN)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle(job?.title ?: "MP3Video")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent(job))
            .addAction(cancelAction)
        if (p >= 0) builder.setProgress(1000, (p * 1000).toInt(), false)
        else builder.setProgress(0, 0, true)
        if (Build.VERSION.SDK_INT >= 31) {
            builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        }
        return builder.build()
    }

    // Oznámení o výsledku, ale jen když uživatel zrovna není v aplikaci
    private fun postResultNotification(job: RenderJob) {
        if (JobState.listener != null) return
        val text = (JobState.message ?: "").lineSequence().firstOrNull().orEmpty()
        val n = Notification.Builder(this, CH_DONE)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(job.title)
            .setContentText(text)
            .setAutoCancel(true)
            .setContentIntent(openIntent(job))
            .build()
        postNotification(ID_DONE, n)
    }

    // ---------- Wake lock ----------

    private fun acquireWakeLock() {
        val pm = getSystemService(PowerManager::class.java)
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "mp3video:render").apply {
            setReferenceCounted(false)
            acquire(6 * 60 * 60 * 1000L)
        }
    }

    private fun releaseWakeLock() {
        try {
            wakeLock?.takeIf { it.isHeld }?.release()
        } catch (_: Throwable) {
        }
        wakeLock = null
    }
}
