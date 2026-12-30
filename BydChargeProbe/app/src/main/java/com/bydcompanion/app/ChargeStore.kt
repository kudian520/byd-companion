package com.bydcompanion.app

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * 充电记录本地库（v4）。
 * 自动项：起始/结束 SOC、充电时总/EV/HEV 里程、起止时间、充电时长、
 *         与上一次充电相比期间行驶的总/EV/HEV 公里数、SOC 与度数互相推算补齐的电量信息。
 * 手填项：充电总费用、电费、服务费、充电场所、备注（充电度数手填优先，留空自动推算）。
 * 所有时间统一按北京时间（Asia/Shanghai）展示。
 */
object ChargeStore {
    private const val DB_NAME = "byd_charge_records.db"
    private const val DB_VER = 4
    private const val KEY_SNAPSHOT = "last_snapshot"
    private const val KEY_PRE_CHARGE = "pre_charge_snapshot"
    private const val KEY_CTRL_OVERRIDE = "ctrl_override"
    private const val CTRL_OVERRIDE_TTL_MS = 2 * 60 * 60 * 1000L
    const val DEFAULT_CAPACITY_KWH = 26.628
    /** 默认充电损耗补偿 8%：桩端度数 → 进电池净电量按 ×(1-8%) 折算。 */
    const val DEFAULT_LOSS_RATE = 0.08

    /** 从云端快照解析出的记账字段；读不到的一律为 null（空着，不臆造）。 */
    data class Snap(
        val soc: Double? = null,
        val totalOdo: Double? = null,
        val evOdo: Double? = null,
        val hevOdo: Double? = null,
        val chargeState: Int? = null,
        val gun: Int? = null,
        val power: Double? = null,
        val cloudMs: Long = 0L
    )

    data class Row(
        val id: Long = 0L,
        val startMs: Long = System.currentTimeMillis(),
        val endMs: Long? = null,
        val startSoc: Double? = null,
        val endSoc: Double? = null,
        val startOdo: Double? = null,
        val endOdo: Double? = null,
        val startEvOdo: Double? = null,
        val endEvOdo: Double? = null,
        val startHevOdo: Double? = null,
        val endHevOdo: Double? = null,
        val kwh: Double? = null,
        val totalFee: Double? = null,
        val energyFee: Double? = null,
        val serviceFee: Double? = null,
        val runTotal: Double? = null,
        val runEv: Double? = null,
        val runHev: Double? = null,
        val place: String = "",
        val note: String = "",
        val durationMinStored: Double? = null,
        val status: String = "complete",
        val srcStart: String = "",
        val srcEnd: String = ""
    ) {
        val isCharging: Boolean get() = status == "charging"
        /** 由起止时间自动结算的分钟数；老记录无存储值时按时间差推算。 */
        val durationMin: Double
            get() = durationMinStored?.takeIf { it > 0 }
                ?: endMs?.let { if (it > startMs) (it - startMs) / 60000.0 else 0.0 }
                ?: 0.0
        val socDelta: Double?
            get() = if (startSoc != null && endSoc != null && endSoc!! >= startSoc!!)
                endSoc!! - startSoc!! else null
        /** 桩端度数：手动填写优先，否则按 SOC 差 × 电池容量 ÷ 充电效率估算。 */
        fun kwhValue(capacity: Double = capacityKwh(), lossRate: Double = lossRate()): Double? =
            kwh ?: socDelta?.let { it / 100.0 * capacity / (1.0 - lossRate.coerceIn(0.0, 0.49)) }
        val kwhEstimated: Boolean get() = kwh == null
        fun odoDelta(a: Double?, b: Double?): Double? =
            if (a != null && b != null && b >= a) b - a else null
    }

    data class Summary(
        val count: Int,
        val totalKwh: Double,
        val totalFee: Double,
        val totalMinutes: Double,
        val chargingNow: Boolean
    )

    private var helper: Helper? = null

    /** 本地记录发生增删改/合并新增时的回调，用于自动上传坚果云备份。 */
    @Volatile var onChanged: (() -> Unit)? = null
    private fun changed() { onChanged?.invoke() }

    private class Helper(ctx: Context) : SQLiteOpenHelper(ctx.applicationContext, DB_NAME, null, DB_VER) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS charges (" +
                    "_id INTEGER PRIMARY KEY AUTOINCREMENT," +
                    "start_ms INTEGER NOT NULL," +
                    "end_ms INTEGER," +
                    "start_soc REAL, end_soc REAL," +
                    "start_odo REAL, end_odo REAL," +
                    "start_ev_odo REAL, end_ev_odo REAL," +
                    "start_hev_odo REAL, end_hev_odo REAL," +
                    "kwh REAL, total_fee REAL, energy_fee REAL, service_fee REAL," +
                    "place TEXT, note TEXT, duration_min REAL," +
                    "run_total REAL, run_ev REAL, run_hev REAL," +
                    "status TEXT, src_start TEXT, src_end TEXT)"
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS events (" +
                    "_id INTEGER PRIMARY KEY AUTOINCREMENT," +
                    "at_ms INTEGER NOT NULL, kind TEXT, text TEXT)"
            )
        }

        override fun onUpgrade(db: SQLiteDatabase, oldV: Int, newV: Int) {
            onCreate(db)
            // 兼容 v1 老库：逐列补齐，不丢已有记录
            val cols = HashSet<String>()
            db.rawQuery("PRAGMA table_info(charges)", null).use {
                while (it.moveToNext()) cols.add(it.getString(1).lowercase(Locale.ROOT))
            }
            val adds = listOf(
                "start_ev_odo REAL", "end_ev_odo REAL",
                "start_hev_odo REAL", "end_hev_odo REAL",
                "kwh REAL", "total_fee REAL", "energy_fee REAL", "service_fee REAL",
                "place TEXT", "note TEXT", "duration_min REAL",
                "run_total REAL", "run_ev REAL", "run_hev REAL"
            )
            for (a in adds) {
                val name = a.substringBefore(' ')
                if (!cols.contains(name)) db.execSQL("ALTER TABLE charges ADD COLUMN $a")
            }
        }
    }

    fun init(ctx: Context) {
        CredentialManager.init(ctx)
        if (helper == null) helper = Helper(ctx)
    }

    private fun db(): SQLiteDatabase =
        (helper ?: throw IllegalStateException("ChargeStore 未初始化")).writableDatabase

    /** 北京时间格式化器（不依赖设备时区）。 */
    fun fmt(pattern: String): SimpleDateFormat =
        SimpleDateFormat(pattern, Locale.CHINA).apply { timeZone = TimeZone.getTimeZone("Asia/Shanghai") }

    fun capacityKwh(): Double =
        CredentialManager.get("capacity_kwh", DEFAULT_CAPACITY_KWH.toString()).toDoubleOrNull()
            ?.takeIf { it > 0.1 && it < 200.0 } ?: DEFAULT_CAPACITY_KWH

    fun setCapacityKwh(v: Double) {
        if (v > 0.1 && v < 200.0) CredentialManager.put("capacity_kwh", v.toString())
    }

    /** 充电损耗补偿比例（0 ~ 30%）：仅影响自动推算，手填度数优先不被覆盖。 */
    fun lossRate(): Double =
        CredentialManager.get("charge_loss_rate", DEFAULT_LOSS_RATE.toString()).toDoubleOrNull()
            ?.takeIf { it >= 0.0 && it <= 0.30 } ?: DEFAULT_LOSS_RATE

    fun setLossRate(v: Double) {
        if (v >= 0.0 && v <= 0.30) CredentialManager.put("charge_loss_rate", v.toString())
    }

    /** 起止 SOC 与充电度数互相推算的结果；auto* 标记该值是否由推算自动补齐。 */
    data class EnergyInfer(
        val startSoc: Double?,
        val endSoc: Double?,
        val kwh: Double?,
        val autoKwh: Boolean = false,
        val autoStartSoc: Boolean = false,
        val autoEndSoc: Boolean = false
    )

    /**
     * 按电池容量与损耗补偿在起止 SOC 与桩端充电度数之间互相推算，补齐空缺项（手填优先）：
     * 两 SOC 齐且度数空 → 算桩端度数（净电量 ÷ 效率）；度数 + 一个 SOC → 算另一个 SOC（桩端 × 效率）；
     * 仅度数 → 结束 SOC 默认 100，再算开始 SOC。
     */
    fun inferEnergy(
        startSoc: Double?, endSoc: Double?, kwh: Double?,
        autoKwh: Boolean = false, autoStartSoc: Boolean = false, autoEndSoc: Boolean = false,
        capacity: Double = capacityKwh(), lossRate: Double = lossRate()
    ): EnergyInfer {
        fun clampSoc(v: Double): Double = Math.round(v.coerceIn(0.0, 100.0)).toDouble()
        val eff = (1.0 - lossRate).coerceIn(0.5, 1.0)
        var s = startSoc?.takeIf { it in 0.0..100.0 }
        var e = endSoc?.takeIf { it in 0.0..100.0 }
        var k = kwh?.takeIf { it > 0.0 }
        var aK = autoKwh
        var aS = autoStartSoc
        var aE = autoEndSoc
        if (k == null && s != null && e != null && e >= s) {
            k = Math.round((e - s) / 100.0 * capacity / eff * 100) / 100.0
            aK = true
        }
        if (k != null) {
            val deltaSoc = k * eff / capacity * 100.0
            if (s == null) {
                s = clampSoc(if (e != null) e - deltaSoc else 100.0 - deltaSoc)
                aS = true
            }
            if (e == null) {
                e = clampSoc(s + deltaSoc)
                aE = true
            }
        }
        return EnergyInfer(s, e, k, aK, aS, aE)
    }

    fun saveLastSnapshot(d: JSONObject) {
        runCatching { CredentialManager.put(KEY_SNAPSHOT, d.toString()) }
    }

    fun lastSnapshot(): JSONObject? =
        CredentialManager.get(KEY_SNAPSHOT, "").takeIf { it.isNotEmpty() }
            ?.let { runCatching { JSONObject(it) }.getOrNull() }

    /**
     * 本地控制态覆盖层：云控下发后先记住结果，避免每次都要点「刷新车况」。
     * 仅在 2 小时内有效；手动刷新车况或云端出现更新的快照时清除，恢复以云端为准。
     */
    fun saveCtrlOverride(d: JSONObject, at: Long = System.currentTimeMillis()) {
        runCatching { CredentialManager.put(KEY_CTRL_OVERRIDE, JSONObject().put("at", at).put("d", d).toString()) }
    }

    fun ctrlOverride(): Pair<Long, JSONObject>? {
        val raw = CredentialManager.get(KEY_CTRL_OVERRIDE, "").takeIf { it.isNotEmpty() } ?: return null
        val o = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        val at = o.optLong("at", 0L)
        val d = runCatching { o.optJSONObject("d") }.getOrNull()
        if (at <= 0L || d == null || System.currentTimeMillis() - at > CTRL_OVERRIDE_TTL_MS) {
            clearCtrlOverride()
            return null
        }
        return at to d
    }

    fun clearCtrlOverride() {
        runCatching { CredentialManager.remove(KEY_CTRL_OVERRIDE) }
    }

    /** 保存「未充电时的基准快照」，用于充电漏记后的事后补记。 */
    fun savePreCharge(d: JSONObject, at: Long = System.currentTimeMillis()) {
        val o = JSONObject().put("at", at).put("d", d)
        runCatching { CredentialManager.put(KEY_PRE_CHARGE, o.toString()) }
    }

    fun preCharge(): Pair<Long, JSONObject>? {
        val raw = CredentialManager.get(KEY_PRE_CHARGE, "")
        if (raw.isEmpty()) return null
        return runCatching {
            val o = JSONObject(raw)
            o.getLong("at") to o.getJSONObject("d")
        }.getOrNull()
    }

    // ────────────────────────── 快照解析 ──────────────────────────

    private fun num(d: JSONObject, vararg keys: String): Double? {
        for (k in keys) {
            val v = d.opt(k) ?: continue
            val n = when (v) {
                is Number -> v.toDouble()
                is String -> v.trim().toDoubleOrNull()
                else -> null
            }
            if (n != null && n.isFinite() && n >= 0 && n < 1_000_000_000.0) return n
        }
        return null
    }

    private fun intOf(d: JSONObject, vararg keys: String): Int? {
        for (k in keys) {
            val v = d.opt(k) ?: continue
            val n = when (v) {
                is Number -> v.toInt()
                is String -> v.trim().toIntOrNull()
                else -> null
            }
            if (n != null) return n
        }
        return null
    }

    /** 把云端 JSON 解析成记账快照；无效值（-999/-1/null/负数）一律当空。 */
    fun parseSnap(d: JSONObject): Snap {
        val total = num(d, "totalMileage")
        val hev = num(d, "hevMileage")
        val ev = if (total != null && hev != null && total >= hev) total - hev else null
        val tSec = num(d, "time")?.toLong() ?: 0L
        return Snap(
            soc = num(d, "elecPercent")?.takeIf { it <= 100.0 },
            totalOdo = total,
            evOdo = ev,
            hevOdo = hev,
            chargeState = intOf(d, "chargeState"),
            gun = intOf(d, "chargeGunConnectStatus", "chargeGunConnectStatusRaw"),
            power = num(d, "chargingPower", "rate")?.takeIf { it < 1000.0 },
            cloudMs = if (tSec > 0) tSec * 1000L else 0L
        )
    }

    // ────────────────────────── 增删改查 ──────────────────────────

    fun get(id: Long): Row? {
        db().rawQuery("SELECT * FROM charges WHERE _id=?", arrayOf(id.toString())).use {
            return if (it.moveToFirst()) read(it) else null
        }
    }

    fun active(): Row? {
        db().rawQuery("SELECT * FROM charges WHERE status='charging' ORDER BY _id DESC LIMIT 1", null).use {
            return if (it.moveToFirst()) read(it) else null
        }
    }

    /** 取本次充电之前最近一次有里程读数的充电记录（总 / EV / HEV），供表单实时预览行驶里程。 */
    fun prevOdometer(beforeMs: Long, excludeId: Long = 0L): Triple<Double?, Double?, Double?> {
        var total: Double? = null
        var ev: Double? = null
        var hev: Double? = null
        db().rawQuery(
            "SELECT * FROM charges WHERE start_ms < ? AND _id != ? ORDER BY start_ms DESC, _id DESC",
            arrayOf(beforeMs.toString(), excludeId.toString())
        ).use {
            while (it.moveToNext()) {
                val r = read(it)
                if (total == null) total = r.startOdo
                if (ev == null) ev = r.startEvOdo
                if (hev == null) hev = r.startHevOdo
                if (total != null && ev != null && hev != null) break
            }
        }
        return Triple(total, ev, hev)
    }

    private fun diffOdometer(cur: Double?, old: Double?): Double? =
        if (cur != null && old != null && cur >= old) cur - old else null

    /**
     * 按时间顺序，以上一次充电时的里程读数为基准，算出两次充电之间行驶的
     * 总公里 / EV / HEV（充电期间车辆静止，结束里程无意义，故不再使用结束里程）。
     */
    fun recalcRunDistances() {
        val all = ArrayList<Row>()
        db().rawQuery("SELECT * FROM charges ORDER BY start_ms ASC, _id ASC", null).use {
            while (it.moveToNext()) all.add(read(it))
        }
        var prevTotal: Double? = null
        var prevEv: Double? = null
        var prevHev: Double? = null
        for (r in all) {
            val v = ContentValues()
            putD(v, "run_total", diffOdometer(r.startOdo, prevTotal))
            putD(v, "run_ev", diffOdometer(r.startEvOdo, prevEv))
            putD(v, "run_hev", diffOdometer(r.startHevOdo, prevHev))
            db().update("charges", v, "_id=?", arrayOf(r.id.toString()))
            if (r.startOdo != null) prevTotal = r.startOdo
            if (r.startEvOdo != null) prevEv = r.startEvOdo
            if (r.startHevOdo != null) prevHev = r.startHevOdo
        }
    }

    fun list(limit: Int = 500, keyword: String = ""): List<Row> {
        val kw = keyword.trim()
        val sql = if (kw.isEmpty()) {
            "SELECT * FROM charges ORDER BY start_ms DESC, _id DESC LIMIT ?"
        } else {
            val like = "%$kw%"
            "SELECT * FROM charges WHERE place LIKE ? OR note LIKE ? OR src_start LIKE ? OR src_end LIKE ? " +
                "OR CAST(start_ms AS TEXT) LIKE ? OR CAST(kwh AS TEXT) LIKE ? OR CAST(total_fee AS TEXT) LIKE ? " +
                "ORDER BY start_ms DESC, _id DESC LIMIT ?"
        }
        val args = if (kw.isEmpty()) arrayOf(limit.toString()) else
            arrayOf(kw, kw, kw, kw, kw, kw, kw, limit.toString())
        val out = ArrayList<Row>()
        db().rawQuery(sql, args).use {
            while (it.moveToNext()) out.add(read(it))
        }
        return out
    }

    fun summary(rows: List<Row> = list()): Summary {
        var kwh = 0.0
        var fee = 0.0
        var minutes = 0.0
        var chargingNow = false
        rows.forEach {
            if (it.isCharging) chargingNow = true
            kwh += it.kwhValue() ?: 0.0
            fee += it.totalFee ?: 0.0
            minutes += it.durationMin
        }
        return Summary(rows.size, kwh, fee, minutes, chargingNow)
    }

    /** 自动开新记录：只填当前快照能读到的字段，其余留空。 */
    fun open(s: Snap, at: Long, trigger: String): Long {
        val v = valuesOf(
            Row(
                startMs = at,
                startSoc = s.soc,
                startOdo = s.totalOdo,
                startEvOdo = s.evOdo,
                startHevOdo = s.hevOdo,
                status = "charging",
                srcStart = trigger
            )
        )
        val id = db().insert("charges", null, v)
        recalcRunDistances()
        changed()
        return id
    }

    /** 自动结束记录：只补结束时间与电量；充电期间车辆未行驶，不覆写里程。 */
    fun finish(id: Long, s: Snap, at: Long, trigger: String) {
        val cur = get(id)
        val dur = cur?.let { if (at > it.startMs) (at - it.startMs) / 60000.0 else 0.0 }
        val v = ContentValues().apply {
            put("end_ms", at)
            put("end_soc", s.soc)
            put("status", "complete")
            put("src_end", trigger)
        }
        putD(v, "duration_min", dur)
        db().update("charges", v, "_id=?", arrayOf(id.toString()))
        recalcRunDistances()
        changed()
    }

    /** 手动新增或编辑整条记录；id>0 更新，id=0 插入；随后重算行驶里程。 */
    fun upsert(r: Row): Long {
        val energy = inferEnergy(r.startSoc, r.endSoc, r.kwh)
        val v = valuesOf(r.copy(startSoc = energy.startSoc, endSoc = energy.endSoc, kwh = energy.kwh))
        val out = if (r.id > 0L) {
            db().update("charges", v, "_id=?", arrayOf(r.id.toString()))
            r.id
        } else {
            db().insert("charges", null, v)
        }
        recalcRunDistances()
        changed()
        return out
    }

    fun delete(id: Long): Boolean {
        val ok = db().delete("charges", "_id=?", arrayOf(id.toString())) > 0
        if (ok) {
            recalcRunDistances()
            changed()
        }
        return ok
    }

    private fun putD(v: ContentValues, k: String, d: Double?) {
        if (d == null) v.putNull(k) else v.put(k, d)
    }

    private fun putL(v: ContentValues, k: String, l: Long?) {
        if (l == null) v.putNull(k) else v.put(k, l)
    }

    private fun valuesOf(r: Row): ContentValues = ContentValues().apply {
        put("start_ms", r.startMs)
        putL(this, "end_ms", r.endMs)
        putD(this, "start_soc", r.startSoc)
        putD(this, "end_soc", r.endSoc)
        putD(this, "start_odo", r.startOdo)
        putD(this, "end_odo", r.endOdo)
        putD(this, "start_ev_odo", r.startEvOdo)
        putD(this, "end_ev_odo", r.endEvOdo)
        putD(this, "start_hev_odo", r.startHevOdo)
        putD(this, "end_hev_odo", r.endHevOdo)
        putD(this, "kwh", r.kwh)
        putD(this, "total_fee", r.totalFee)
        putD(this, "energy_fee", r.energyFee)
        putD(this, "service_fee", r.serviceFee)
        put("place", r.place.trim())
        put("note", r.note.trim())
        putD(this, "run_total", r.runTotal)
        putD(this, "run_ev", r.runEv)
        putD(this, "run_hev", r.runHev)
        // 充电时长由起止时间自动结算，保证编辑起止时间后同步更新
        putD(this, "duration_min", r.endMs?.let { if (it > r.startMs) (it - r.startMs) / 60000.0 else 0.0 })
        put("status", if (r.endMs == null) "charging" else "complete")
        put("src_start", r.srcStart)
        put("src_end", r.srcEnd)
    }

    private fun read(c: Cursor): Row {
        fun d(name: String): Double? {
            val i = c.getColumnIndex(name)
            if (i < 0 || c.isNull(i)) return null
            val v = c.getDouble(i)
            return if (v < 0) null else v
        }
        fun s(name: String): String {
            val i = c.getColumnIndex(name)
            return if (i < 0 || c.isNull(i)) "" else c.getString(i).orEmpty()
        }
        fun l(name: String): Long? {
            val i = c.getColumnIndex(name)
            return if (i < 0 || c.isNull(i)) null else c.getLong(i).takeIf { it > 0L }
        }
        return Row(
            id = c.getLong(c.getColumnIndexOrThrow("_id")),
            startMs = c.getLong(c.getColumnIndexOrThrow("start_ms")),
            endMs = l("end_ms"),
            startSoc = d("start_soc"),
            endSoc = d("end_soc"),
            startOdo = d("start_odo"),
            endOdo = d("end_odo"),
            startEvOdo = d("start_ev_odo"),
            endEvOdo = d("end_ev_odo"),
            startHevOdo = d("start_hev_odo"),
            endHevOdo = d("end_hev_odo"),
            kwh = d("kwh"),
            totalFee = d("total_fee"),
            energyFee = d("energy_fee"),
            serviceFee = d("service_fee"),
                runTotal = d("run_total"),
                runEv = d("run_ev"),
                runHev = d("run_hev"),
                place = s("place"),
                note = s("note"),
                durationMinStored = d("duration_min"),
            status = s("status").ifEmpty { "complete" },
            srcStart = s("src_start"),
            srcEnd = s("src_end")
        )
    }

    // ────────────────────────── 事件与诊断 ──────────────────────────

    fun addEvent(kind: String, text: String) {
        val v = ContentValues().apply {
            put("at_ms", System.currentTimeMillis())
            put("kind", kind)
            put("text", text.take(300))
        }
        db().insert("events", null, v)
    }

    fun events(limit: Int = 60): List<Pair<Long, String>> {
        val out = ArrayList<Pair<Long, String>>()
        val f = fmt("MM-dd HH:mm:ss")
        db().rawQuery("SELECT at_ms, kind, text FROM events ORDER BY _id DESC LIMIT ?", arrayOf(limit.toString())).use {
            while (it.moveToNext()) {
                out.add(Pair(it.getLong(0), f.format(Date(it.getLong(0))) + " [" + it.getString(1) + "] " + it.getString(2)))
            }
        }
        return out
    }

    fun clearRecords() {
        db().execSQL("DELETE FROM charges")
        db().execSQL("DELETE FROM events")
        changed()
    }

    fun formatTable(capacity: Double = capacityKwh()): String {
        val rows = list()
        if (rows.isEmpty()) return "暂无充电记录。\n开启通知使用权后，官方比亚迪 App 弹充电通知时会自动采样并记录。"
        val f = fmt("yyyy-MM-dd HH:mm")
        val sb = StringBuilder("── 充电记录（共 ${rows.size} 条，容量 $capacity kWh，损耗补偿 ${(lossRate() * 100).toInt()}%）──\n")
        rows.forEachIndexed { i, r ->
            sb.append("${i + 1}. ").append(f.format(Date(r.startMs))).append(" → ")
                .append(r.endMs?.let { f.format(Date(it)) } ?: "充电中…").append('\n')
            sb.append("   SOC: ${r.startSoc ?: "--"}% → ${r.endSoc ?: "--"}%")
                .append("  度数: ${r.kwhValue(capacity) ?: "--"} 度${if (r.kwhEstimated) "(估算)" else "(实填)"}\n")
            sb.append("   充电时里程: 总 ${r.startOdo ?: "--"} / EV ${r.startEvOdo ?: "--"} / HEV ${r.startHevOdo ?: "--"} km\n")
            sb.append("   距上次充电行驶: 总 +${r.runTotal ?: "--"} / EV +${r.runEv ?: "--"} / HEV +${r.runHev ?: "--"} km\n")
            sb.append("   费用: ${r.totalFee ?: "--"} 元 (电费 ${r.energyFee ?: "--"} / 服务费 ${r.serviceFee ?: "--"})")
                .append("  场所: ${r.place.ifEmpty { "--" }}\n")
            if (r.note.isNotEmpty()) sb.append("   备注: ${r.note}\n")
        }
        return sb.toString()
    }

    // ────────────────────────── 云端备份（坚果云 WebDAV） ──────────────────────────

    /** 导出全部充电记录为 JSON（不含本地 _id，便于跨设备合并）。 */
    fun exportJson(): JSONObject {
        val arr = JSONArray()
        for (r in list(10000)) {
            val o = JSONObject()
            o.put("start_ms", r.startMs)
            fun p(k: String, v: Any?) { if (v != null) o.put(k, v) }
            p("end_ms", r.endMs)
            p("start_soc", r.startSoc)
            p("end_soc", r.endSoc)
            p("start_odo", r.startOdo)
            p("end_odo", r.endOdo)
            p("start_ev_odo", r.startEvOdo)
            p("end_ev_odo", r.endEvOdo)
            p("start_hev_odo", r.startHevOdo)
            p("end_hev_odo", r.endHevOdo)
            p("kwh", r.kwh)
            p("total_fee", r.totalFee)
            p("energy_fee", r.energyFee)
            p("service_fee", r.serviceFee)
            p("run_total", r.runTotal)
            p("run_ev", r.runEv)
            p("run_hev", r.runHev)
            p("place", r.place.ifEmpty { null })
            p("note", r.note.ifEmpty { null })
            p("duration_min", r.durationMinStored)
            p("status", r.status)
            p("src_start", r.srcStart.ifEmpty { null })
            p("src_end", r.srcEnd.ifEmpty { null })
            arr.put(o)
        }
        return JSONObject()
            .put("app", "com.bydcompanion.app")
            .put("ver", 1)
            .put("exported_at", System.currentTimeMillis())
            .put("records", arr)
    }

    /** 合并云端备份：按「开始时间 + 结束时间 + 起始 SOC」去重，不覆盖本地已有记录。返回 (新增, 跳过)。 */
    fun mergeFromJson(root: JSONObject): Pair<Int, Int> {
        val arr = root.optJSONArray("records")
            ?: throw IllegalArgumentException("备份文件格式不对：缺少 records")
        fun keyOf(start: Long, end: Long?, soc: Double?): String =
            "$start|${end ?: 0L}|${soc ?: -1.0}"
        fun dOf(o: JSONObject, k: String): Double? =
            if (o.isNull(k)) null else o.optDouble(k, Double.NaN).takeIf { !it.isNaN() }
        fun lOf(o: JSONObject, k: String): Long? =
            if (o.isNull(k)) null else o.optLong(k, 0L).takeIf { it > 0L }
        fun sOf(o: JSONObject, k: String): String = o.optString(k, "").orEmpty()

        val keys = HashSet<String>()
        for (r in list(10000)) keys.add(keyOf(r.startMs, r.endMs, r.startSoc))
        var added = 0
        var skipped = 0
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val start = lOf(o, "start_ms")
            if (start == null) { skipped++; continue }
            val end = lOf(o, "end_ms")
            val soc = dOf(o, "start_soc")
            if (!keys.add(keyOf(start, end, soc))) { skipped++; continue }
            val r = Row(
                id = 0L,
                startMs = start,
                endMs = end,
                startSoc = soc,
                endSoc = dOf(o, "end_soc"),
                startOdo = dOf(o, "start_odo"),
                endOdo = dOf(o, "end_odo"),
                startEvOdo = dOf(o, "start_ev_odo"),
                endEvOdo = dOf(o, "end_ev_odo"),
                startHevOdo = dOf(o, "start_hev_odo"),
                endHevOdo = dOf(o, "end_hev_odo"),
                kwh = dOf(o, "kwh"),
                totalFee = dOf(o, "total_fee"),
                energyFee = dOf(o, "energy_fee"),
                serviceFee = dOf(o, "service_fee"),
                runTotal = dOf(o, "run_total"),
                runEv = dOf(o, "run_ev"),
                runHev = dOf(o, "run_hev"),
                place = sOf(o, "place"),
                note = sOf(o, "note"),
                durationMinStored = dOf(o, "duration_min"),
                status = sOf(o, "status").ifEmpty { if (end == null) "charging" else "complete" },
                srcStart = sOf(o, "src_start"),
                srcEnd = sOf(o, "src_end")
            )
            db().insert("charges", null, valuesOf(r))
            added++
        }
        if (added > 0) {
            recalcRunDistances()
            changed()
        }
        return added to skipped
    }
}
