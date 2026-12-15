package com.hometv.app.receiver

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.hometv.app.R

/**
 * 预约节目到点提醒。
 * 与原版"预约/已预约/可预约"功能对应：到点发出通知提醒观看。
 */
class AppointmentReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val name = intent.getStringExtra(EXTRA_CHANNEL) ?: return
        val title = intent.getStringExtra(EXTRA_PROGRAM) ?: ""
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "节目预约提醒", NotificationManager.IMPORTANCE_HIGH)
            )
        }
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("预约提醒：$name")
            .setContentText("节目《$title》开始了")
            .setAutoCancel(true)
            .build()
        nm.notify((EXTRA_PREFIX + name + title).hashCode(), notification)
    }

    companion object {
        const val CHANNEL_ID = "appointment"
        const val EXTRA_CHANNEL = "channel"
        const val EXTRA_PROGRAM = "program"
        private const val EXTRA_PREFIX = "appt_"

        /** 重新排布所有未到期的预约（启动 / 开机 / 变更后调用） */
        fun reschedule(context: Context, appointments: Map<String, Long>) {
            val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            // 先清掉旧闹钟
            for ((name, time) in appointments) cancel(context, am, name, time)
            val now = System.currentTimeMillis()
            for ((name, time) in appointments) {
                if (time <= now) continue
                val pi = pending(context, name, "", time)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !am.canScheduleExactAlarms()) {
                        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, time, pi)
                    } else {
                        am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, time, pi)
                    }
                } else {
                    am.setExact(AlarmManager.RTC_WAKEUP, time, pi)
                }
            }
        }

        fun schedule(context: Context, channel: String, program: String, time: Long) {
            val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val pi = pending(context, channel, program, time)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !am.canScheduleExactAlarms()) {
                    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, time, pi)
                } else {
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, time, pi)
                }
            } else {
                am.setExact(AlarmManager.RTC_WAKEUP, time, pi)
            }
        }

        fun cancel(context: Context, channel: String, time: Long) {
            val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            cancel(context, am, channel, time)
        }

        private fun cancel(context: Context, am: AlarmManager, channel: String, time: Long) {
            am.cancel(pending(context, channel, "", time))
        }

        private fun pending(context: Context, channel: String, program: String, time: Long): PendingIntent {
            val intent = Intent(context, AppointmentReceiver::class.java)
                .putExtra(EXTRA_CHANNEL, channel)
                .putExtra(EXTRA_PROGRAM, program)
            var flags = PendingIntent.FLAG_UPDATE_CURRENT
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                flags = flags or PendingIntent.FLAG_IMMUTABLE
            }
            return PendingIntent.getBroadcast(
                context,
                (EXTRA_PREFIX + channel + time).hashCode(),
                intent,
                flags
            )
        }
    }
}
