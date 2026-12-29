package com.bydcompanion.app

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** 兜底监测常驻通知的「停止监测」点击处理：关开关、停服务、撤通知并刷新界面。 */
class ChargePollReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != ChargePollService.ACTION_STOP) return
        AppLog.add("[ChargePoll] 点击通知停止兜底监测")
        ChargePollService.setEnabled(false)
        ChargePollService.stop(context)
        runCatching {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(ChargePollService.NOTIFICATION_ID)
        }
        runCatching {
            context.sendBroadcast(Intent(ChargePollService.ACTION_STATE).setPackage(context.packageName))
        }
    }
}
