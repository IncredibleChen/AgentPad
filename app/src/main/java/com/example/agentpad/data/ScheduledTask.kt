package com.example.agentpad.data

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.agentpad.MainActivity
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale
import java.util.UUID

/** 本地定时任务：到点由系统闹钟触发通知，点击通知会在新任务中预填提示词（不自动发送）。 */
data class ScheduledTask(
    val id: String = UUID.randomUUID().toString(),
    val title: String = "定时任务",
    val prompt: String = "",
    val hour: Int = 9,
    val minute: Int = 0,
    val repeatDaily: Boolean = true,
    val enabled: Boolean = true,
    val createdAt: Long = System.currentTimeMillis(),
) {
    fun timeLabel(): String = String.format(Locale.US, "%02d:%02d", hour.coerceIn(0, 23), minute.coerceIn(0, 59))

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("title", title)
        put("prompt", prompt)
        put("hour", hour)
        put("minute", minute)
        put("repeatDaily", repeatDaily)
        put("enabled", enabled)
        put("createdAt", createdAt)
    }

    companion object {
        fun fromJson(o: JSONObject): ScheduledTask = ScheduledTask(
            id = o.optString("id", UUID.randomUUID().toString()),
            title = o.optString("title", "定时任务"),
            prompt = o.optString("prompt", ""),
            hour = o.optInt("hour", 9).coerceIn(0, 23),
            minute = o.optInt("minute", 0).coerceIn(0, 59),
            repeatDaily = o.optBoolean("repeatDaily", true),
            enabled = o.optBoolean("enabled", true),
            createdAt = o.optLong("createdAt", System.currentTimeMillis()),
        )
    }
}

/** 下一次触发时间：今天该时刻若已过去，则顺延到明天。 */
fun nextTriggerAt(hour: Int, minute: Int, now: Long = System.currentTimeMillis()): Long {
    val cal = Calendar.getInstance().apply {
        timeInMillis = now
        set(Calendar.HOUR_OF_DAY, hour.coerceIn(0, 23))
        set(Calendar.MINUTE, minute.coerceIn(0, 59))
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }
    if (cal.timeInMillis <= now) cal.add(Calendar.DAY_OF_YEAR, 1)
    return cal.timeInMillis
}

/** 用 AlarmManager 同步任务：每次增删改后重新登记；删除任务前调用 [cancel]。 */
object TaskScheduler {
    private fun pendingIntent(context: Context, task: ScheduledTask, withExtras: Boolean = true): PendingIntent {
        val intent = Intent(context, TaskAlarmReceiver::class.java)
            .setAction("com.example.agentpad.TASK_ALARM.${task.id}")
        if (withExtras) {
            intent.putExtra("title", task.title)
            intent.putExtra("prompt", task.prompt)
            intent.putExtra("repeatDaily", task.repeatDaily)
        }
        return PendingIntent.getBroadcast(
            context,
            task.id.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    fun sync(context: Context, tasks: List<ScheduledTask>) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        tasks.forEach { task ->
            val pi = pendingIntent(context, task)
            runCatching { am.cancel(pi) }
            if (!task.enabled) return@forEach
            val trigger = nextTriggerAt(task.hour, task.minute)
            runCatching {
                if (task.repeatDaily) {
                    am.setInexactRepeating(AlarmManager.RTC_WAKEUP, trigger, AlarmManager.INTERVAL_DAY, pi)
                } else {
                    am.set(AlarmManager.RTC_WAKEUP, trigger, pi)
                }
            }
        }
    }

    fun cancel(context: Context, task: ScheduledTask) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        runCatching { am.cancel(pendingIntent(context, task, withExtras = false)) }
    }
}

class TaskAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val title = intent.getStringExtra("title").orEmpty().ifBlank { "定时任务" }
        val prompt = intent.getStringExtra("prompt").orEmpty()
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "定时任务", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "AgentPad 本地定时任务到点提醒"
                },
            )
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, "android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val open = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_TASK_PROMPT, prompt)
        }
        val pi = PendingIntent.getActivity(
            context,
            title.hashCode(),
            open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val text = prompt.ifBlank { "到点提醒：点击打开 AgentPad 开始任务" }
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle("定时任务 · $title")
            .setContentText(text.take(80))
            .setStyle(NotificationCompat.BigTextStyle().bigText(text.take(400)))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        runCatching { nm.notify(title.hashCode(), notification) }
    }

    companion object {
        const val CHANNEL_ID = "agentpad_tasks"
    }
}
