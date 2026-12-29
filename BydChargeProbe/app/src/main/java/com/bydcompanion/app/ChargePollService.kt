package com.bydcompanion.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.bydcompanion.app.cloud.WatchCloud

/**
 * 充电兜底低频轮询（默认关闭，仅在设置页手动开启后运行）。
 *
 * 定位：官方 App 充电通知仍是主触发器；本服务只在「没弹通知」时兜底补记。
 * - 按设定间隔（30 / 60 / 120 秒，默认 60 秒）拉一次车况快照，交给 ChargeEngine 纯快照推进状态机
 * - 检测到本轮监测内出现过充电、且当前已结束 → 自动停止
 * - 连续 3 次云端会话不可用，或累计超过 2 小时 → 自动停止
 * - 前台服务保证切后台后定时不被系统随意冻结；通知为低优先级，点击即可停止
 * - 不做常驻保活、不注册开机自启；进程被系统回收后，下次打开 App 会自动续上未关闭的开关
 */
class ChargePollService : Service() {

    companion object {
        const val ACTION_START = "com.bydcompanion.app.POLL_START"
        const val ACTION_STOP = "com.bydcompanion.app.POLL_STOP"
        const val ACTION_REFRESH = "com.bydcompanion.app.POLL_REFRESH"
        const val ACTION_STATE = "com.bydcompanion.app.POLL_STATE"

        private const val KEY_ENABLED = "poll_fallback_enabled"
        private const val KEY_INTERVAL = "poll_fallback_interval_sec"
        // 换 ID 避开 v2.77 已建 LOW 渠道（createNotificationChannel 不会更新已存在渠道的重要性）
        private const val CHANNEL = "charge_poll_v2"
        const val NOTIFICATION_ID = 202612
        private const val NOTI_ID = NOTIFICATION_ID
        private const val MAX_DURATION_MS = 2 * 3600_000L
        private const val MAX_FAILS = 3

        val INTERVALS = listOf(30, 60, 120)
        const val DEFAULT_INTERVAL_SEC = 60

        @Volatile private var alive = false

        fun enabled(): Boolean = CredentialManager.get(KEY_ENABLED, "0") == "1"
        fun setEnabled(on: Boolean) {
            CredentialManager.put(KEY_ENABLED, if (on) "1" else "0")
        }

        fun intervalSec(): Int =
            CredentialManager.get(KEY_INTERVAL, "$DEFAULT_INTERVAL_SEC").toIntOrNull()
                ?.takeIf { it in INTERVALS } ?: DEFAULT_INTERVAL_SEC

        fun setIntervalSec(sec: Int) {
            if (sec in INTERVALS) CredentialManager.put(KEY_INTERVAL, "$sec")
        }

        fun isRunning(): Boolean = alive

        fun start(ctx: Context) {
            val i = Intent(ctx, ChargePollService::class.java).setAction(ACTION_START)
            runCatching {
                if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i)
                else ctx.startService(i)
            }.onFailure {
                AppLog.add("[ChargePoll] 启动失败：${it.javaClass.simpleName} ${it.message}")
            }
        }

        fun stop(ctx: Context) {
            runCatching { ctx.stopService(Intent(ctx, ChargePollService::class.java)) }
        }

        /** 部分 ROM 首次创建渠道后常驻通知会延迟显示，开启后再主动贴一次。 */
        fun refreshNotification(ctx: Context) {
            runCatching {
                ctx.startService(Intent(ctx, ChargePollService::class.java).setAction(ACTION_REFRESH))
            }
        }

        /** 开关仍开但服务未运行（如进程被回收）时，打开 App 自动续上。 */
        fun ensureRunning(ctx: Context) {
            if (enabled() && !alive) start(ctx)
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private var tickRunnable: Runnable? = null
    private var startedAt = 0L
    private var sawActive = false
    private var failCount = 0
    private var intervalSec = DEFAULT_INTERVAL_SEC

    override fun onCreate() {
        super.onCreate()
        alive = true
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                setEnabled(false)
                tickRunnable?.let { handler.removeCallbacks(it) }
                tickRunnable = null
                runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
                sendBroadcast(Intent(ACTION_STATE).setPackage(packageName))
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_REFRESH -> {
                if (enabled() && alive) runCatching { startForeground(NOTI_ID, notification()) }
                return START_NOT_STICKY
            }
            ACTION_START, null -> {
                if (!enabled()) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                intervalSec = intervalSec()
                startedAt = System.currentTimeMillis()
                sawActive = false
                failCount = 0
                tickRunnable?.let { handler.removeCallbacks(it) }
                runCatching { startForeground(NOTI_ID, notification()) }
                    .onFailure {
                        AppLog.add("[ChargePoll] startForeground 失败：${it.javaClass.simpleName} ${it.message}")
                        stopSelf()
                        return START_NOT_STICKY
                    }
                sendBroadcast(Intent(ACTION_STATE).setPackage(packageName))
                scheduleNext()
            }
        }
        return START_NOT_STICKY
    }

    /** 每轮开始时先判断上一轮是否已结单，再决定是否采样。 */
    private val tick: Runnable = Runnable {
        tickRunnable = null
        if (!enabled()) {
            stopSelf()
            return@Runnable
        }
        val elapsed = System.currentTimeMillis() - startedAt
        if (startedAt > 0L && elapsed > MAX_DURATION_MS) {
            finish("已达 2 小时上限，兜底监测自动停止")
            return@Runnable
        }
        val activeNow = runCatching { ChargeStore.active() != null }.getOrDefault(false)
        if (sawActive && !activeNow) {
            finish("检测到一次充电已完成，兜底监测自动停止")
            return@Runnable
        }
        if (activeNow) sawActive = true

        if (!WatchCloud.hasSession() || WatchCloud.isLoginLost()) {
            failCount++
            if (failCount >= MAX_FAILS) {
                finish("云端会话不可用，兜底监测自动停止，请重新扫码授权")
                return@Runnable
            }
        } else {
            failCount = 0
        }

        // 要求新鲜快照：避免拿到拔枪前的旧 chargeState 导致漏结单；60s 间隔下请求量依然很低
        ChargeEngine.sample("轮询兜底", forceFresh = true)
        scheduleNext()
    }

    private fun scheduleNext() {
        tickRunnable?.let { handler.removeCallbacks(it) }
        val r = Runnable { tick.run() }
        tickRunnable = r
        handler.postDelayed(r, intervalSec * 1000L)
    }

    private fun finish(msg: String) {
        setEnabled(false)
        tickRunnable?.let { handler.removeCallbacks(it) }
        tickRunnable = null
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        runCatching {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTI_ID + 1, Notification.Builder(this, "charge_events")
                .setSmallIcon(android.R.drawable.ic_menu_info_details)
                .setContentTitle("充电兜底监测已停止")
                .setContentText(msg)
                .setAutoCancel(true)
                .build())
        }
        sendBroadcast(Intent(ACTION_STATE).setPackage(packageName))
        stopSelf()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val ch = NotificationChannel(CHANNEL, "充电兜底监测", NotificationManager.IMPORTANCE_DEFAULT)
            .apply { setShowBadge(false); description = "低频兜底轮询期间显示，点击可停止" }
        nm.createNotificationChannel(ch)
        // 停止提示复用 ChargeEngine 的事件渠道，确保先于 notify 存在
        nm.createNotificationChannel(
            NotificationChannel("charge_events", "充电记录提醒", NotificationManager.IMPORTANCE_DEFAULT)
        )
    }

    private fun notification(): Notification {
        // 用静态广播代替 PendingIntent.getService：Android 8+ 后台 startService 易被系统拦截，
        // 只消掉通知却到不了 onStartCommand；广播会显式关开关并停服务。
        val pi = PendingIntent.getBroadcast(
            this, 0, Intent(this, ChargePollReceiver::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(this, CHANNEL)
        } else {
            @Suppress("DEPRECATION") Notification.Builder(this)
        }
        return builder
            .setSmallIcon(android.R.drawable.ic_menu_info_details)
            .setContentTitle("充电兜底监测中")
            .setContentText("每 $intervalSec 秒查一次车况 · 点此关闭")
            .setContentIntent(pi)
            .setAutoCancel(false)
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel, "停止监测", pi
            )
            .setCategory(Notification.CATEGORY_SERVICE)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setShowWhen(false)
            .apply {
                if (Build.VERSION.SDK_INT < 26) @Suppress("DEPRECATION") setPriority(Notification.PRIORITY_MIN)
            }
            .build()
    }

    override fun onDestroy() {
        tickRunnable?.let { handler.removeCallbacks(it) }
        tickRunnable = null
        alive = false
        sendBroadcast(Intent(ACTION_STATE).setPackage(packageName))
        super.onDestroy()
    }

    override fun onBind(intent: Intent?) = null
}
