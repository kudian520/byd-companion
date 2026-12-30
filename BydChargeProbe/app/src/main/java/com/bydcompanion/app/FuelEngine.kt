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
 * 「开始加油 / 结束加油」两段式自动记账：
 * - 点「开始加油」：取一次云端快照，记下起始油量与里程，状态落本地（重启 App 不丢）
 * - 点「结束加油」：强制取最新快照，记下结束油量，按油量差 × 油箱容积估算升数并自动建加油记录
 * - 不弹编辑框；云端未刷新或字段缺失时记录照样建立，留空字段供用户在列表里手动编辑补录
 */
object FuelEngine {
    const val ACTION_UPDATED = "com.bydcompanion.app.FUEL_UPDATED"
    private const val KEY_PENDING = "fuel_pending_json"
    private const val KEY_TANK = "fuel_tank_liters"
    private const val CHANNEL = "charge_events"
    private const val NOTI_ID = 202618

    /** 2026 款海狮 05 DM-i 220 领航版官方油箱容积 */
    const val DEFAULT_TANK_LITERS = 65.0
    private const val MIN_DELTA_PCT = 0.5

    data class Pending(
        val startMs: Long,
        val startOilPct: Double?,
        val startOdo: Double?,
        val startEvOdo: Double?,
        val startHevOdo: Double?,
        val fresh: Boolean
    ) {
        fun toJson(): JSONObject = JSONObject().apply {
            put("start_ms", startMs)
            put("start_oil_pct", startOilPct)
            put("start_odo", startOdo)
            put("start_ev_odo", startEvOdo)
            put("start_hev_odo", startHevOdo)
            put("fresh", fresh)
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var busy = false
    @Volatile private var appCtx: Context? = null

    fun init(ctx: Context) {
        val app = ctx.applicationContext
        appCtx = app
        CredentialManager.init(app)
        FuelStore.init(app)
    }

    fun isBusy(): Boolean = busy

    fun tankLiters(): Double =
        CredentialManager.get(KEY_TANK, "$DEFAULT_TANK_LITERS").toDoubleOrNull()
            ?.takeIf { it in 20.0..200.0 } ?: DEFAULT_TANK_LITERS

    fun setTankLiters(v: Double) {
        if (v in 20.0..200.0) CredentialManager.put(KEY_TANK, "$v")
    }

    fun pending(): Pending? {
        val raw = CredentialManager.get(KEY_PENDING, "")
        if (raw.isEmpty()) return null
        return runCatching {
            val o = JSONObject(raw)
            Pending(
                startMs = o.optLong("start_ms", 0L),
                startOilPct = numOrNull(o.opt("start_oil_pct")),
                startOdo = numOrNull(o.opt("start_odo")),
                startEvOdo = numOrNull(o.opt("start_ev_odo")),
                startHevOdo = numOrNull(o.opt("start_hev_odo")),
                fresh = o.optBoolean("fresh", false)
            )
        }.getOrNull()
    }

    private fun savePending(p: Pending?) {
        if (p == null) CredentialManager.remove(KEY_PENDING)
        else CredentialManager.put(KEY_PENDING, p.toJson().toString())
    }

    fun cancel() {
        savePending(null)
        appCtx?.let { broadcast(it) }
    }

    /** 按钮统一入口：没有进行中的会话就「开始」，否则「结束」。 */
    fun toggle(ctx: Context, fallback: JSONObject?) {
        if (busy) return
        synchronized(this) { if (busy) return; busy = true }
        val app = ctx.applicationContext
        broadcast(app)
        scope.launch {
            try {
                if (pending() == null) doStart(app, fallback) else doFinish(app, fallback)
            } catch (t: Throwable) {
                AppLog.add("[FuelEngine] 执行失败：${t.javaClass.simpleName} ${t.message}")
                runCatching { notify(app, "加油记录操作失败", t.message ?: "请稍后重试") }
            } finally {
                busy = false
                broadcast(app)
            }
        }
    }

    private suspend fun freshOrFallback(fallback: JSONObject?): Pair<JSONObject, Boolean> {
        if (WatchCloud.hasSession() && !WatchCloud.isLoginLost()) {
            val d = runCatching {
                WatchCloud.brief(minTimeMs = System.currentTimeMillis() - 2000L, pollMax = 6)
            }.getOrNull()
            if (d != null) return d to true
        }
        val cached = fallback ?: ChargeStore.lastSnapshot()
        return (cached ?: JSONObject()) to false
    }

    private suspend fun doStart(ctx: Context, fallback: JSONObject?) {
        val (snap, fresh) = freshOrFallback(fallback)
        val p = Pending(
            startMs = System.currentTimeMillis(),
            startOilPct = pct(snap, "oilPercent"),
            startOdo = odo(snap, "totalMileage"),
            startEvOdo = null,
            startHevOdo = hevOdo(snap),
            fresh = fresh
        )
        savePending(p.copy(startEvOdo = evOdo(p.startOdo, p.startHevOdo)))
        AppLog.add("[FuelEngine] 开始加油：油=${p.startOilPct}% 总里程=${p.startOdo} " +
            "HEV=${p.startHevOdo} 新鲜=$fresh")
        notify(
            ctx,
            "已开始加油",
            "起始油量 ${fmt(p.startOilPct)}% · 总里程 ${fmtKmText(p.startOdo)} km" +
                if (fresh) "" else "（云端未刷新，可编辑补录）"
        )
    }

    private suspend fun doFinish(ctx: Context, fallback: JSONObject?) {
        val p = pending() ?: return
        val (snap, fresh) = freshOrFallback(fallback)
        val endOil = pct(snap, "oilPercent")
        val delta = if (p.startOilPct != null && endOil != null) endOil - p.startOilPct else null
        val liters = delta?.takeIf { it >= MIN_DELTA_PCT }
            ?.let { r2(it / 100.0 * tankLiters()) }
        val price = liters?.let { FuelStore.defaultPrice() }
        val row = FuelStore.Row(
            startMs = p.startMs,
            liters = liters,
            totalFee = null,
            pricePerL = price,
            startOilPct = p.startOilPct,
            endOilPct = endOil,
            startOdo = p.startOdo,
            startEvOdo = p.startEvOdo,
            startHevOdo = p.startHevOdo,
            place = "",
            grade = "",
            note = if (liters == null) "起止油量未刷新，请手动补录升数 / 金额" else "",
            src = "自动记录"
        )
        val id = FuelStore.upsert(row)
        savePending(null)
        AppLog.add("[FuelEngine] 结束加油 #$id：${fmt(p.startOilPct)}% → ${fmt(endOil)}% " +
            "升数=$liters 新鲜=$fresh")
        notify(
            ctx,
            "加油记录已保存",
            if (liters != null) {
                val fee = liters * (price ?: FuelStore.defaultPrice())
                "约 ${String.format("%.1f", liters)} L · 预估 ${String.format("¥%.2f", fee)}，可在列表编辑"
            } else "云端油量未刷新，升数与金额可在列表手动补录"
        )
    }

    private fun broadcast(ctx: Context) {
        runCatching { ctx.sendBroadcast(Intent(ACTION_UPDATED).setPackage(ctx.packageName)) }
    }

    private fun numOrNull(v: Any?): Double? = when (v) {
        is Number -> v.toDouble().takeIf { it.isFinite() && it >= 0 }
        is String -> v.toDoubleOrNull().takeIf { it != null && it.isFinite() && it >= 0 }
        else -> null
    }

    private fun pct(d: JSONObject, key: String): Double? =
        numOrNull(d.opt(key))?.takeIf { it in 0.0..100.0 }

    private fun odo(d: JSONObject, key: String): Double? =
        numOrNull(d.opt(key))?.takeIf { it > 0.0 && it < 1_000_000.0 }

    private fun hevOdo(d: JSONObject): Double? {
        val total = odo(d, "totalMileage") ?: return null
        return odo(d, "hevMileage")?.takeIf { it in 0.0..total }
    }

    private fun evOdo(total: Double?, hev: Double?): Double? =
        if (total != null && hev != null) r2(total - hev) else null

    private fun r2(v: Double): Double = Math.round(v * 100.0) / 100.0
    private fun fmt(v: Double?): String = if (v == null) "--" else String.format("%.1f", v)
    private fun fmtKmText(v: Double?): String = if (v == null) "--" else String.format("%.1f", v)

    private fun notify(ctx: Context, title: String, body: String) {
        runCatching {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= 26) {
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL, "加油与充电记录提醒", NotificationManager.IMPORTANCE_DEFAULT)
                )
            }
            val pi = PendingIntent.getActivity(
                ctx, 0, Intent(ctx, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(ctx, CHANNEL)
            else @Suppress("DEPRECATION") Notification.Builder(ctx)
            nm.notify(NOTI_ID, builder
                .setSmallIcon(android.R.drawable.ic_menu_info_details)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(Notification.BigTextStyle().bigText(body))
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build())
        }
    }
}
