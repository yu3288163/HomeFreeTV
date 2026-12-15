package com.hometv.app.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.hometv.app.App
import com.hometv.app.ui.PlayerActivity

/**
 * 开机自启（需在设置中开启）。
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val settings = (context.applicationContext as App).settings
        if (action == Intent.ACTION_BOOT_COMPLETED || action == "android.intent.action.REBOOT") {
            if (settings.bootAutoStart) {
                context.startActivity(
                    Intent(context, PlayerActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        } else if (action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            // 应用更新后重排未到期预约
            if (settings.allAppointments().isNotEmpty()) {
                AppointmentReceiver.reschedule(context, settings.allAppointments())
            }
        }
    }
}
