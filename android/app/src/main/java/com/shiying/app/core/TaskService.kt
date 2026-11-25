package com.shiying.app.core

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.shiying.app.R

/**
 * 生成期保活用的前台服务。
 *
 * 为什么必须要有：一次生图 3~5 分钟，用户切出去回微信是常态。
 * 没有前台服务，系统在几分钟内就会把进程回收，任务直接消失——
 * 用户看到的是「回来就没了，还得再点一次」。
 *
 * 这个服务不干活，只负责「让进程活着 + 通知栏有个说明」。
 * 真正的任务在 TaskRunner 的协程里跑，服务只是给它撑一把伞。
 */
class TaskService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTIFICATION_ID, buildNotification())
        return START_NOT_STICKY
    }

    private fun buildNotification(): Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("拾影")
            .setContentText("正在生成，请保持拾影在后台运行")
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setSilent(true)
            .build()

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "生成任务", NotificationManager.IMPORTANCE_LOW).apply {
                description = "生成图片时保持任务运行"
                setShowBadge(false)
            },
        )
    }

    companion object {
        private const val CHANNEL_ID = "shiying-task"
        private const val NOTIFICATION_ID = 1001

        fun start(context: Context) {
            runCatching {
                context.startForegroundService(Intent(context, TaskService::class.java))
            }
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, TaskService::class.java)) }
        }
    }
}
