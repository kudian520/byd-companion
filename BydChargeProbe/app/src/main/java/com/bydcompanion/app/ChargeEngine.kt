package com.bydcompanion.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.bydcompanion.app.cloud.WatchCloud
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * 充电记录状态机：
 *   chargeState 0/15 → 1 : 开始充电，记起始时间 / SOC / 总里程 / EV / HEV
 *   chargeState 1 → 0/15 : 结束充电，补结束值落库
 * 触发源：官方 App 充电通知（唯一自动触发）+ 手动采样。
 * 未扫码授权时通知仍按 START/END 独立开/结单（起止时间与通知电量照记，里程等云端字段留空）；
 * 无定时闹钟、无常驻服务、不保活；云端读不到的字段一律留空，交由用户在记录编辑里手动补充。
 */
object ChargeEngine {
    const val ACTION_UPDATED = "com.bydcompanion.app.CHARGE_UPDATED"
    private const val CHANNEL = "charge_events"
    private const val KEY_AUTO = "auto_record_enabled"

    /** 自动记账总开关：关闭后不再自动建/结束记录，手动增删改不受影响。 */
    fun autoEnabled(): Boolean = CredentialManager.get(KEY_AUTO, "1") != "0"

    fun setAutoEnabled(enabled: Boolean) {
        CredentialManager.put(KEY_AUTO, if (enabled) "1" else "0")
    }

    private data class Req(
        val trigger: String,
        val forceFresh: Boolean = false,
        val notifSoc: Double? = null,
        val notifDir: String? = null
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var running = false
    @Volatile private var appCtx: Context? = null
    @Volatile private var lostNotified = ""
    /** 采样进行中到达的触发不丢弃，只保留最新一条，本次结束后补跑。 */
    private var pending: Req? = null

    fun init(ctx: Context) {
        val app = ctx.applicationContext
        appCtx = app
        WatchCloud.attach(app)
        ChargeStore.init(app)
        PresetManager.init(app)
    }

    @JvmOverloads
    fun sample(
        trigger: String,
        forceFresh: Boolean = false,
        notifSoc: Double? = null,
        notifDir: String? = null
    ) {
        if (!WatchCloud.hasSession()) {
            val dir = notifDir
            if (dir == "START" || dir == "END") {
                // 未扫码授权也照常记账：以官方通知方向开/结单、通知电量作 SOC，
                // 里程等云端字段一律留空；不覆盖此前可能保存的完整车况快照。
                val cached = ChargeStore.lastSnapshot()
                val d = JSONObject().apply {
                    if (notifSoc != null) put("elecPercent", notifSoc)
                    put("chargeState", if (dir == "START") 1 else 0)
                }
                ChargeStore.addEvent(
                    "notify_only",
                    "未扫码授权，按通知记账（$dir${if (notifSoc != null) " SOC=${notifSoc.toInt()}%" else ""}，里程留空）"
                )
                handleSnapshot(d, trigger, notifSoc, dir)
                if (cached != null) ChargeStore.saveLastSnapshot(cached)
                return
            }
            ChargeStore.addEvent("skip", "未扫码授权且无充电通知，跳过采样（$trigger）")
            return
        }
        if (!autoEnabled() && !trigger.startsWith("手动")) {
            ChargeStore.addEvent("skip", "自动记录已关闭，忽略触发（$trigger）")
            return
        }
        val req = Req(trigger, forceFresh, notifSoc, notifDir)
        synchronized(this) {
            if (running) {
                pending = req
                ChargeStore.addEvent(
                    "queue",
                    "采样进行中，已排队补触发（$trigger" +
                        "${if (notifSoc != null) " 通知电量=${notifSoc.toInt()}%" else ""}）"
                )
                return
            }
            running = true
        }
        scope.launch {
            var next: Req? = null
            try {
                val minTime = if (req.forceFresh) System.currentTimeMillis() - 2000L else 0L
                val d = WatchCloud.brief(minTimeMs = minTime, pollMax = 6)
                handleSnapshot(d, req.trigger, req.notifSoc, req.notifDir)
            } catch (t: Throwable) {
                val msg = t.message ?: t.javaClass.simpleName
                ChargeStore.addEvent("err", "$trigger 采样失败：$msg")
                if (WatchCloud.isLoginLost() && WatchCloud.loginLostJson().contains("\"code\"")) {
                    val code = runCatching { JSONObject(WatchCloud.loginLostJson()).optString("code") }.getOrDefault("")
                    if (code.isNotEmpty() && code != lostNotified) {
                        lostNotified = code
                        appCtx?.let { notify(it, "云端登录失效", "请打开 App 重新扫码授权") }
                    }
                }
                // 云端暂时不可达时，通知自带准确电量，仍可用缓存里程推进本次开/结单
                if (req.notifSoc != null && (req.notifDir == "START" || req.notifDir == "END")) {
                    ChargeStore.lastSnapshot()?.let { cached ->
                        ChargeStore.addEvent("fallback", "云端不可用，改用本地快照 + 通知电量推进状态机")
                        runCatching { handleSnapshot(cached, req.trigger, req.notifSoc, req.notifDir) }
                    }
                }
            } finally {
                synchronized(this) {
                    running = false
                    next = pending
                    pending = null
                }
            }
            next?.let { sample(it.trigger, it.forceFresh, it.notifSoc, it.notifDir) }
        }
    }

    /** 解析云端快照并推进状态机；通知电量优先于可能滞后的云端快照。 */
    @JvmOverloads
    fun handleSnapshot(
        d: JSONObject,
        trigger: String,
        notifSoc: Double? = null,
        notifDir: String? = null
    ) {
        val effectiveD = if (notifSoc != null) {
            JSONObject(d.toString()).put("elecPercent", notifSoc)
        } else d
        ChargeStore.saveLastSnapshot(effectiveD)
        val c0 = appCtx
        if (!autoEnabled()) {
            ChargeStore.addEvent("skip", "自动记录已关闭，仅刷新实时快照（$trigger）")
            c0?.sendBroadcast(Intent(ACTION_UPDATED).setPackage(c0.packageName))
            return
        }
        val s = ChargeStore.parseSnap(effectiveD)
        // 官方充电通知即时到达，云端状态可能滞后几分钟：START/END 通知优先驱动状态机
        val byNotify = notifDir == "START" || notifDir == "END"
        val charging = if (byNotify) notifDir == "START" else s.chargeState == 1
        val off = if (byNotify) notifDir == "END" else s.chargeState == 0 || s.chargeState == 15
        val now = System.currentTimeMillis()
        val active = ChargeStore.active()
        val c = appCtx

        ChargeStore.addEvent(
            "sample",
            "$trigger SOC=${s.soc?.toInt() ?: "--"}%${if (byNotify) "(通知)" else ""} " +
                "cs=${s.chargeState} gun=${s.gun} " +
                "odo=${s.totalOdo?.toInt() ?: "--"} ev=${s.evOdo?.toInt() ?: "--"} " +
                "hev=${s.hevOdo?.toInt() ?: "--"} P=${s.power ?: "--"} " +
                "云端=${if (s.cloudMs > 0) s.cloudMs else "--"}"
        )

        when {
            charging && active == null -> {
                val id = ChargeStore.open(s, now, trigger)
                ChargeStore.addEvent("start", "开始充电 #$id @ $now, SOC=${s.soc?.toInt() ?: "--"}%")
                if (c != null) notify(
                    c, "开始充电",
                    "起始电量 ${s.soc?.toInt() ?: "--"}% · 总里程 ${s.totalOdo?.toInt() ?: "--"} km"
                )
            }
            charging && active != null -> {
                ChargeStore.addEvent("keep", "充电中 #${active.id}，SOC=${s.soc?.toInt() ?: "--"}%")
            }
            off && active != null -> {
                ChargeStore.finish(active.id, s, now, trigger)
                val aSoc = active.startSoc
                val bSoc = s.soc
                val delta = if (aSoc != null && bSoc != null && bSoc >= aSoc) bSoc - aSoc else null
                val kwh = delta?.let {
                    String.format("%.2f", it / 100.0 * ChargeStore.capacityKwh() / (1.0 - ChargeStore.lossRate()))
                } ?: "--"
                ChargeStore.addEvent(
                    "end",
                    "充电结束 #${active.id}，${aSoc?.toInt() ?: "--"}% → ${bSoc?.toInt() ?: "--"}%，约 $kwh 度"
                )
                if (c != null) notify(
                    c, "充电完成",
                    if (delta != null) "${aSoc?.toInt()}% → ${bSoc?.toInt()}%（+${String.format("%.1f", delta)}%，约 $kwh 度）"
                    else "已结束，电量或度数缺失可在 App 内手动补填"
                )
                ChargeStore.savePreCharge(effectiveD, now)
            }
            off && active == null -> {
                if (trigger.startsWith("通知:END")) {
                    tryBackfill(s, now, trigger, c)
                }
                ChargeStore.savePreCharge(effectiveD, now)
            }
            else -> ChargeStore.addEvent("idle", "状态未知，无需记账（$trigger）")
        }
        c?.sendBroadcast(Intent(ACTION_UPDATED).setPackage(c.packageName))
    }

    /**
     * 夜间充电时手机休眠、结束通知没赶上的事后补记：
     * 用「上次未充电基准快照」与当前 SOC 差值判定，12 小时内涨 ≥3% 视为已完成的一段充电。
     */
    private fun tryBackfill(s: ChargeStore.Snap, now: Long, trigger: String, c: Context?) {
        val pre = ChargeStore.preCharge() ?: return
        val (at, old) = pre
        val oldS = ChargeStore.parseSnap(old)
        val oldSoc = oldS.soc ?: return
        val soc = s.soc ?: return
        val delta = soc - oldSoc
        val gap = now - at
        if (delta < 3.0 || gap < 60_000L || gap > 12 * 3600_000L) return
        val id = ChargeStore.open(oldS, at, "补记·上次采样")
        ChargeStore.finish(id, s, now, trigger)
        ChargeStore.addEvent(
            "backfill",
            "补记充电 #$id，${oldSoc.toInt()}% → ${soc.toInt()}%（+${String.format("%.1f", delta)}%）"
        )
        if (c != null) notify(c, "补记充电完成", "${oldSoc.toInt()}% → ${soc.toInt()}%（+${String.format("%.1f", delta)}%）")
    }

    private fun notify(c: Context, title: String, body: String) {
        val nm = c.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (Build.VERSION.SDK_INT >= 26) {
            val ch = NotificationChannel(CHANNEL, "充电记录提醒", NotificationManager.IMPORTANCE_DEFAULT)
            nm.createNotificationChannel(ch)
        }
        val b = Notification.Builder(c, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_info_details)
            .setContentTitle(title)
            .setContentText(body)
            .setAutoCancel(true)
            .setWhen(System.currentTimeMillis())
        val pi = PendingIntent.getActivity(
            c, 1002, Intent(c, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        b.setContentIntent(pi)
        runCatching { nm.notify(2001, b.build()) }
            .onFailure { AppLog.add("[ChargeEngine] 通知发送失败: $it") }
    }
}
