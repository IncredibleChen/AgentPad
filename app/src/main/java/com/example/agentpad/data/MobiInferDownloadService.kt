package com.example.agentpad.data

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * MobiInfer 模型下载前台服务：
 * 25 GB 级模型包下载 / 校验在切后台或锁屏时不被系统冻结，并在通知栏展示进度。
 * 真正的下载逻辑仍由 [MobiInferHost.download] 承担（断点续传 + 大小校验）。
 */
class MobiInferDownloadService : Service() {

    companion object {
        private const val CHANNEL_ID = "mobiinfer_download"
        private const val NOTIF_ID = 18301
        const val ACTION_START = "com.example.agentpad.action.MI_DOWNLOAD_START"
        const val EXTRA_ENTRY_ID = "entry_id"

        fun start(ctx: Context, entryId: String) {
            val intent = Intent(ctx, MobiInferDownloadService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_ENTRY_ID, entryId)
            ContextCompat.startForegroundService(ctx, intent)
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, MobiInferDownloadService::class.java))
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var pollJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureChannel()
        val notif = buildNotification("准备下载…", 0, indeterminate = true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIF_ID, notif)
        }
        val id = intent?.getStringExtra(EXTRA_ENTRY_ID).orEmpty()
        val entry = MobiInferHost.state.value.catalog.firstOrNull { it.id == id }
        if (entry == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        pollJob?.cancel()
        pollJob = scope.launch {
            while (true) {
                val st = MobiInferHost.state.value
                if (st.downloadingId != id) break
                val pct = (st.downloadProgress.coerceIn(0f, 1f) * 100).toInt()
                val text = buildString {
                    append("$pct%")
                    if (st.downloadStatus.isNotBlank()) append(" · ").append(st.downloadStatus)
                }
                notify(buildNotification("正在下载 ${entry.name} ${entry.tier}", pct, text = text))
                delay(700)
            }
        }
        scope.launch {
            try {
                MobiInferHost.download(applicationContext, entry)
            } finally {
                pollJob?.cancel()
                val st = MobiInferHost.state.value
                val done = entry.id in st.downloaded
                notify(
                    buildNotification(
                        if (done) "下载完成：${entry.name} ${entry.tier}" else "下载已暂停：${entry.name} ${entry.tier}",
                        if (done) 100 else 0,
                        text = if (done) "点「加载」即可在本机使用，可回到 AgentPad 查看" else "已下载部分保留，可回到 AgentPad 继续下载",
                        ongoing = false,
                    ),
                )
                stopForeground(STOP_FOREGROUND_DETACH)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        pollJob?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, "MobiInfer 模型下载", NotificationManager.IMPORTANCE_LOW).apply {
                        description = "显示本地大模型下载进度"
                        setShowBadge(false)
                    },
                )
            }
        }
    }

    private fun buildNotification(title: String, progress: Int, text: String = "", indeterminate: Boolean = false, ongoing: Boolean = true): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(text)
            .setOnlyAlertOnce(true)
            .setOngoing(ongoing)
            .setProgress(100, progress.coerceIn(0, 100), indeterminate)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun notify(n: Notification) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIF_ID, n)
    }
}
