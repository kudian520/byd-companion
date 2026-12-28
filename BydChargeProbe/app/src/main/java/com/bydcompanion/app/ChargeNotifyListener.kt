package com.bydcompanion.app

import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 借官方比亚迪 App 的充电通知触发记账：平时本 App 完全休眠，不轮询、不常驻。
 * 官方「开始/结束充电提醒」里带「当前电量 xx%」，该值即时且准确，优先于可能滞后的云端快照；
 * 里程、功率等仍取自云端。通知须命中充电词与车辆词才响应，避免营销推送误触。
 *
 * 另提供通知链路自检：收到任意通知都会回执给「充电通知模拟器」并落盘最近一次诊断，
 * 便于在未扫码授权 / 未开通知使用权时直接判断链路是否打通。
 */
class ChargeNotifyListener : NotificationListenerService() {

    companion object {
        const val SIM_PKG = "com.byd.notify.simulator"
        const val ACTION_ACK = "com.byd.notify.simulator.NOTIFY_ACK"

        private val END_WORDS = listOf(
            "充电完成", "充电结束", "已充满", "充满电", "停止充电", "充电已停止",
            "结束充电", "充电中断", "充电异常", "充电已暂停", "暂停充电", "充电已取消",
            "charge complete", "charging complete", "charging stopped"
        )
        private val START_WORDS = listOf(
            "开始充电", "充电中", "正在充电", "已连接充电枪", "充电枪已连接",
            "插入充电枪", "充电已开始", "开始给车辆充电", "charging started", "charging"
        )
        private val VEHICLE_WORDS = listOf("车辆", "比亚迪", "电量", "电池", "续航", "充电枪", "SOC", "%")
        /** 官方文案「当前电量100%。」/「当前电量36%」中的真实电量，优先于可能滞后的云端快照。 */
        private val SOC_RE = Regex(
            """(?:当前电量|剩余电量|电量|SOC)\s*[:：]?\s*(\d{1,3}(?:\.\d+)?)\s*%""",
            RegexOption.IGNORE_CASE
        )
        private var lastStartMs = 0L
        private var lastEndMs = 0L
        private const val THROTTLE_MS = 30_000L

        /** 当前进程内真实的绑定态：进程被杀即自动归零，绝不用磁盘旧值冒充「已连接」。 */
        @Volatile private var connectedNow = false
        @Volatile private var connectedAtNow = ""

        /** 系统保存的通知使用权原始条目（用于自检展示）。 */
        fun enabledRaw(ctx: Context): String =
            android.provider.Settings.Secure.getString(
                ctx.contentResolver, "enabled_notification_listeners"
            ).orEmpty()

        /** 通过系统安全设置判断是否已授予通知使用权（精确匹配本应用组件）。 */
        fun isEnabled(ctx: Context): Boolean {
            val raw = enabledRaw(ctx)
            val prefix = "${ctx.packageName}/${ChargeNotifyListener::class.java.name}"
            return raw.split(':').any { it.startsWith(prefix) } || raw.contains(ctx.packageName)
        }

        /** 监听服务在「当前进程」是否真的已绑定到系统；进程被杀后必然为 false。 */
        fun connected(): Boolean = connectedNow

        /** 当前这次绑定的连接时间（仅在进程内有效）。 */
        fun connectedAt(): String = connectedAtNow

        /** 历史最近一次成功连接时间（磁盘存档，仅用于诊断对比「时间有没有往前走」）。 */
        fun lastConnectedAt(): String = CredentialManager.get("listener_connected_at", "")

        fun counts(): String {
            val c = CredentialManager.get("listener_connect_count", "0")
            val d = CredentialManager.get("listener_disconnect_count", "0")
            return "连接 $c 次 · 断开 $d 次"
        }

        /** 最近一次通知自检摘要，供设置页展示。 */
        fun lastProbe(): String = CredentialManager.get("notify_probe_text", "")
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        val at = SimpleDateFormat("MM-dd HH:mm:ss", Locale.CHINA).format(Date())
        connectedNow = true
        connectedAtNow = at
        // 先把绑定事实落盘，再做任何可能抛异常的初始化，避免初始化失败导致误判「未连接」
        runCatching {
            CredentialManager.init(this)
            CredentialManager.put("listener_connected", "1")
            CredentialManager.put("listener_connect_count",
                ((CredentialManager.get("listener_connect_count", "0").toIntOrNull() ?: 0) + 1).toString())
            CredentialManager.put("listener_connected_at", at)
            val line = "通知监听服务已连接"
            AppLog.add("[listener] $line")
            saveProbe(line)
        }.onFailure { android.util.Log.e("BydChargeProbe", "listener connected mark failed", it) }
        runCatching { ChargeEngine.init(this) }
            .onFailure { AppLog.add("[listener] 初始化失败: $it") }
        runCatching { ChargeStore.addEvent("a11y", "通知监听服务已连接") }
            .onFailure { AppLog.add("[listener] 事件落盘失败: $it") }
    }

    override fun onListenerDisconnected() {
        connectedNow = false
        connectedAtNow = ""
        CredentialManager.init(this)
        CredentialManager.put("listener_connected", "0")
        CredentialManager.put("listener_disconnect_count",
            ((CredentialManager.get("listener_disconnect_count", "0").toIntOrNull() ?: 0) + 1).toString())
        CredentialManager.put("listener_disconnected_at",
            SimpleDateFormat("MM-dd HH:mm:ss", Locale.CHINA).format(Date()))
        AppLog.add("[listener] 通知监听服务已断开")
        if (Build.VERSION.SDK_INT >= 26 && isEnabled(this)) {
            runCatching {
                requestRebind(android.content.ComponentName(this, ChargeNotifyListener::class.java))
                AppLog.add("[listener] 断开后已请求系统重新绑定")
            }.onFailure { AppLog.add("[listener] 重绑请求失败: $it") }
        }
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        runCatching { handlePosted(sbn) }.onFailure {
            val msg = "通知处理异常: ${it.javaClass.simpleName} ${it.message ?: ""}"
            AppLog.add("[listener] $msg")
            runCatching { CredentialManager.init(this); saveProbe(msg) }
            runCatching { ack("主App内部异常", "", -1.0, "", "") }
        }
    }

    private fun handlePosted(sbn: StatusBarNotification?) {
        val n = sbn ?: return
        val pkg = n.packageName.orEmpty()
        if (pkg == packageName) return

        CredentialManager.init(this)
        val ex = n.notification?.extras ?: return
        val parts = listOf(
            ex.getCharSequence("android.title"),
            ex.getCharSequence("android.text"),
            ex.getCharSequence("android.bigText")
        ).filterNotNull().map { it.toString().trim() }.filter { it.isNotEmpty() }
        if (parts.isEmpty()) return
        val text = parts.joinToString(" | ")
        val lower = text.lowercase(java.util.Locale.ROOT)
        val stamp = SimpleDateFormat("MM-dd HH:mm:ss", Locale.CHINA).format(Date())

        // 比亚迪官方 App 优先；其他 App 需同时含充电词与车辆词，避免手机自身充电通知误触
        val bydPkg = pkg.lowercase(java.util.Locale.ROOT).contains("byd")
        val hasVehicle = VEHICLE_WORDS.any { text.contains(it, ignoreCase = true) }
        val endHit = END_WORDS.firstOrNull { lower.contains(it) }
        val startHit = if (endHit == null) START_WORDS.firstOrNull { lower.contains(it) } else null

        val notifSoc = SOC_RE.find(text)?.groupValues?.get(1)?.toDoubleOrNull()
            ?.takeIf { it in 0.0..100.0 }
        val dir = when {
            endHit != null -> "END"
            startHit != null -> "START"
            else -> ""
        }
        val now = System.currentTimeMillis()
        val reason = when {
            dir.isEmpty() -> "未命中充电关键词"
            !bydPkg && !hasVehicle -> "未命中车辆关键词"
            dir == "END" && now - lastEndMs < THROTTLE_MS -> "30 秒内重复结束通知，已节流"
            dir == "START" && now - lastStartMs < THROTTLE_MS -> "30 秒内重复开始通知，已节流"
            else -> "OK"
        }

        // 先回执，保证模拟器端立刻可见，即便尚未扫码授权或自动记录关闭
        ack(reason, dir, notifSoc, pkg, text)
        val probeLine = "$stamp 收到 $pkg [$dir${if (notifSoc != null) " ${notifSoc.toInt()}%" else ""}] $reason"
        AppLog.add("[notify] $probeLine")
        saveProbe(probeLine)

        if (reason != "OK") {
            if (dir.isNotEmpty() || pkg == SIM_PKG) {
                ChargeStore.init(this)
                ChargeStore.addEvent("notify_skip", "$pkg [$dir/$reason] ${text.take(140)}")
            }
            return
        }

        if (dir == "END") lastEndMs = now else lastStartMs = now
        ChargeEngine.init(this)
        ChargeStore.addEvent(
            "notify",
            "$pkg [$dir/${endHit ?: startHit}] 通知电量=${notifSoc?.let { "${it.toInt()}%" } ?: "--"} ${text.take(180)}"
        )
        ChargeEngine.sample("通知:$dir:$pkg", notifSoc = notifSoc, notifDir = dir)
    }

    private fun saveProbe(line: String) {
        CredentialManager.put("notify_probe_text", line.take(240))
    }

    private fun ack(reason: String, dir: String, soc: Double?, pkg: String, text: String) {
        val now = System.currentTimeMillis()
        // 主 App 侧落盘回执，供模拟器通过 AckProvider 主动轮询读取（不依赖跨应用广播能否送达）
        runCatching {
            CredentialManager.init(this)
            CredentialManager.put("ack_reason", reason)
            CredentialManager.put("ack_dir", dir)
            CredentialManager.put("ack_soc", (soc ?: -1.0).toString())
            CredentialManager.put("ack_pkg", pkg)
            CredentialManager.put("ack_text", text.take(200))
            CredentialManager.put("ack_at", now.toString())
        }
        runCatching {
            sendBroadcast(
                Intent(ACTION_ACK).setPackage(SIM_PKG)
                    .putExtra("reason", reason)
                    .putExtra("dir", dir)
                    .putExtra("soc", soc ?: -1.0)
                    .putExtra("pkg", pkg)
                    .putExtra("text", text.take(200))
                    .putExtra("at", now)
            )
        }.onFailure { AppLog.add("[notify] 回执发送失败: $it") }
    }
}
