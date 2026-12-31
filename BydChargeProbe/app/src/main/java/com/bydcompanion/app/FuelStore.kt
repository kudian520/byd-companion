package com.bydcompanion.app

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject
import java.util.Date

/**
 * 加油记录本地真源：独立 SQLite 库，与充电记录 / 车机行程互不干扰。
 * 金额、升数、单价三者互相推算，手填值始终优先；距上次加油行驶按里程自动重算。
 */
object FuelStore {
    private const val DB_NAME = "byd_fuel_records.db"
    private const val DB_VER = 2
    private const val KEY_DEFAULT_PRICE = "fuel_default_price"
    private const val KEY_PRICE_AUTO = "fuel_price_auto"
    private const val KEY_PRICE_AUTO_META = "fuel_price_auto_meta"
    const val DEFAULT_PRICE = 7.50

    data class Row(
        val id: Long = 0L,
        val startMs: Long = System.currentTimeMillis(),
        val liters: Double? = null,
        val totalFee: Double? = null,
        val pricePerL: Double? = null,
        val startOilPct: Double? = null,
        val endOilPct: Double? = null,
        val startOdo: Double? = null,
        val startEvOdo: Double? = null,
        val startHevOdo: Double? = null,
        val runTotal: Double? = null,
        val runEv: Double? = null,
        val runHev: Double? = null,
        val usedLiters: Double? = null,
        val usedSrc: String = "",
        val place: String = "",
        val grade: String = "",
        val note: String = "",
        val src: String = "手动"
    ) {
        val litersEstimated: Boolean get() = liters == null
        val priceEstimated: Boolean get() = pricePerL == null
        fun litersValue(price: Double = defaultPrice()): Double? =
            liters ?: totalFee?.takeIf { it > 0 && price > 0 }?.let { r2(it / price) }
        fun totalFeeValue(): Double? =
            totalFee ?: run {
                val l = liters?.takeIf { it > 0 } ?: return@run null
                val p = pricePerL?.takeIf { it > 0 } ?: return@run null
                r2(l * p)
            }
        fun priceValue(): Double? = pricePerL ?: run {
            val l = liters?.takeIf { it > 0 } ?: return@run null
            val f = totalFee?.takeIf { it > 0 } ?: return@run null
            r2(f / l)
        }
    }

    data class Summary(val count: Int, val totalLiters: Double, val totalFee: Double)

    /** 金额 / 升数 / 单价互推结果；auto* 标记该值是否由推算自动补齐。 */
    data class FuelInfer(
        val liters: Double?,
        val totalFee: Double?,
        val pricePerL: Double?,
        val autoLiters: Boolean = false,
        val autoFee: Boolean = false,
        val autoPrice: Boolean = false
    )

    private var helper: Helper? = null

    /** 本地记录发生增删改/合并新增时的回调，用于自动上传坚果云备份。 */
    @Volatile var onChanged: (() -> Unit)? = null
    private fun changed() { onChanged?.invoke() }

    private fun r2(v: Double): Double = Math.round(v * 100.0) / 100.0

    private class Helper(ctx: Context) : SQLiteOpenHelper(ctx.applicationContext, DB_NAME, null, DB_VER) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS fuel_records (" +
                    "_id INTEGER PRIMARY KEY AUTOINCREMENT," +
                    "start_ms INTEGER NOT NULL," +
                    "liters REAL, total_fee REAL, price_per_l REAL," +
                    "start_oil_pct REAL, end_oil_pct REAL," +
                    "start_odo REAL, start_ev_odo REAL, start_hev_odo REAL," +
                    "run_total REAL, run_ev REAL, run_hev REAL," +
                    "used_liters REAL, used_src TEXT," +
                    "place TEXT, grade TEXT, note TEXT, src TEXT)"
            )
        }

        override fun onUpgrade(db: SQLiteDatabase, oldV: Int, newV: Int) {
            if (oldV < 2) {
                runCatching { db.execSQL("ALTER TABLE fuel_records ADD COLUMN used_liters REAL") }
                runCatching { db.execSQL("ALTER TABLE fuel_records ADD COLUMN used_src TEXT") }
            }
        }
    }

    fun init(ctx: Context) {
        CredentialManager.init(ctx.applicationContext)
        if (helper == null) helper = Helper(ctx)
    }

    private fun db(): SQLiteDatabase =
        (helper ?: throw IllegalStateException("FuelStore 未初始化")).writableDatabase

    fun defaultPrice(): Double =
        CredentialManager.get(KEY_DEFAULT_PRICE, DEFAULT_PRICE.toString()).toDoubleOrNull()
            ?.takeIf { it > 0.1 && it < 50.0 } ?: DEFAULT_PRICE

    fun setDefaultPrice(v: Double) {
        if (v > 0.1 && v < 50.0) CredentialManager.put(KEY_DEFAULT_PRICE, v.toString())
    }

    /** 默认油价是否由 IP 定位自动更新；首次安装默认自动，手动点「保存」后转为手动。 */
    fun priceAuto(): Boolean = CredentialManager.get(KEY_PRICE_AUTO, "1") != "0"

    fun setPriceAuto(auto: Boolean) {
        CredentialManager.put(KEY_PRICE_AUTO, if (auto) "1" else "0")
    }

    /** 最近一次自动获取的描述，如「河北 92# 7.79 元/L（2026-12-25）」。 */
    fun priceAutoMeta(): String = CredentialManager.get(KEY_PRICE_AUTO_META, "")

    fun setPriceAutoMeta(v: String) {
        CredentialManager.put(KEY_PRICE_AUTO_META, v)
    }

    /**
     * 金额 / 升数 / 单价互相推算，只补空缺项，手填值优先：
     * 两值齐 → 算第三个；只有一个且有默认油价 → 补默认油价再算另两个。
     */
    fun inferFuel(
        liters: Double?, totalFee: Double?, pricePerL: Double?,
        autoLiters: Boolean = false, autoFee: Boolean = false, autoPrice: Boolean = false,
        defaultPrice: Double = defaultPrice()
    ): FuelInfer {
        var l = liters?.takeIf { it > 0.0 }
        var f = totalFee?.takeIf { it > 0.0 }
        var p = pricePerL?.takeIf { it > 0.0 }
        var aL = autoLiters
        var aF = autoFee
        var aP = autoPrice
        if (p == null && l != null && f != null) {
            p = r2(f / l)
            aP = true
        }
        if (p == null) {
            p = defaultPrice.takeIf { it > 0.0 }
            aP = p != null
        }
        if (l == null && f != null && p != null && p > 0.0) {
            l = r2(f / p)
            aL = true
        }
        if (f == null && l != null && p != null) {
            f = r2(l * p)
            aF = true
        }
        if (l != null && f != null && p == null) {
            p = r2(f / l)
            aP = true
        }
        return FuelInfer(l, f, p, aL, aF, aP)
    }

    fun list(limit: Int = 10000, keyword: String = ""): List<Row> {
        val kw = keyword.trim()
        val like = "%$kw%"
        val sql = if (kw.isEmpty()) {
            "SELECT * FROM fuel_records ORDER BY start_ms DESC, _id DESC LIMIT ?"
        } else {
            "SELECT * FROM fuel_records WHERE place LIKE ? OR grade LIKE ? OR note LIKE ? OR src LIKE ? " +
                "OR CAST(start_ms AS TEXT) LIKE ? OR CAST(liters AS TEXT) LIKE ? OR CAST(total_fee AS TEXT) LIKE ? " +
                "ORDER BY start_ms DESC, _id DESC LIMIT ?"
        }
        val args = if (kw.isEmpty()) arrayOf(limit.toString())
        else arrayOf(like, like, like, like, like, like, like, limit.toString())
        val out = ArrayList<Row>()
        db().rawQuery(sql, args).use {
            while (it.moveToNext()) out.add(read(it))
        }
        return out
    }

    fun get(id: Long): Row? {
        db().rawQuery("SELECT * FROM fuel_records WHERE _id=?", arrayOf(id.toString())).use {
            return if (it.moveToFirst()) read(it) else null
        }
    }

    fun summary(rows: List<Row> = list()): Summary {
        var liters = 0.0
        var fee = 0.0
        rows.forEach {
            liters += it.litersValue() ?: 0.0
            fee += it.totalFeeValue() ?: 0.0
        }
        return Summary(rows.size, liters, fee)
    }

    /** 手动新增或编辑整条记录；id>0 更新，id=0 插入；随后重算行驶里程。 */
    fun upsert(r: Row): Long {
        val inf = inferFuel(r.liters, r.totalFee, r.pricePerL)
        val out = valuesOf(r.copy(liters = inf.liters, totalFee = inf.totalFee, pricePerL = inf.pricePerL))
        val id = if (r.id > 0L) {
            db().update("fuel_records", out, "_id=?", arrayOf(r.id.toString()))
            r.id
        } else {
            db().insert("fuel_records", null, out)
        }
        recalcRunDistances()
        changed()
        return id
    }

    fun delete(id: Long): Boolean {
        val ok = db().delete("fuel_records", "_id=?", arrayOf(id.toString())) > 0
        if (ok) {
            recalcRunDistances()
            changed()
        }
        return ok
    }

    /** 取本次加油时间之前最近一次有里程读数的记录，供表单实时预览行驶差。 */
    fun prevOdometer(beforeMs: Long, excludeId: Long = 0L): Triple<Double?, Double?, Double?> {
        var total: Double? = null
        var ev: Double? = null
        var hev: Double? = null
        db().rawQuery(
            "SELECT * FROM fuel_records WHERE start_ms < ? AND _id != ? ORDER BY start_ms DESC, _id DESC",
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

    /** 按加油时间顺序重算「距上次加油期间行驶」，油站补录历史记录后也能自动对齐。 */
    fun recalcRunDistances() {
        val all = ArrayList<Row>()
        db().rawQuery("SELECT * FROM fuel_records ORDER BY start_ms ASC, _id ASC", null).use {
            while (it.moveToNext()) all.add(read(it))
        }
        var prevTotal: Double? = null
        var prevEv: Double? = null
        var prevHev: Double? = null
        for (r in all) {
            val v = ContentValues()
            putD(v, "run_total", diff(r.startOdo, prevTotal))
            putD(v, "run_ev", diff(r.startEvOdo, prevEv))
            putD(v, "run_hev", diff(r.startHevOdo, prevHev))
            db().update("fuel_records", v, "_id=?", arrayOf(r.id.toString()))
            if (r.startOdo != null) prevTotal = r.startOdo
            if (r.startEvOdo != null) prevEv = r.startEvOdo
            if (r.startHevOdo != null) prevHev = r.startHevOdo
        }
        recalcUsedLiters()
    }

    /**
     * 重算「上次加油 → 本次加油期间耗了多少升油」：
     * C 优先：筛选落在 [上次.startMs, 本次.startMs] 的车机行程，累加真实 fuel_l（来源标记「行程统计」）；
     * A 兜底：无行程油耗数据时按 (上次.endOilPct - 本次.startOilPct) × 油箱容积估算（「油表估算」）；
     * 手动填写的值（used_src="手动"）不自动覆盖。车机行程同步后也应调用本方法。
     */
    fun recalcUsedLiters() {
        val all = ArrayList<Row>()
        db().rawQuery("SELECT * FROM fuel_records ORDER BY start_ms ASC, _id ASC", null).use {
            while (it.moveToNext()) all.add(read(it))
        }
        val trips = runCatching { CarTripStore.load() }.getOrDefault(ArrayList())
        val tank = runCatching { FuelEngine.tankLiters() }.getOrDefault(FuelEngine.DEFAULT_TANK_LITERS)
        for (i in all.indices) {
            val r = all[i]
            if (r.usedSrc == "手动" && r.usedLiters != null) continue
            val prev = if (i > 0) all[i - 1] else null
            var used: Double? = null
            var src = ""
            if (prev != null) {
                val between = trips.filter { t -> t.startMs >= prev.startMs && t.startMs <= r.startMs }
                val hasFuel = between.any { !it.fuelL.isNaN() }
                if (hasFuel) {
                    val sum = between.fold(0.0) { acc, t ->
                        acc + (if (t.fuelL.isNaN()) 0.0 else t.fuelL.coerceAtLeast(0.0))
                    }
                    used = r2(sum)
                    src = "行程统计"
                } else if (prev.endOilPct != null && r.startOilPct != null && prev.endOilPct > r.startOilPct) {
                    used = r2((prev.endOilPct - r.startOilPct) / 100.0 * tank)
                    src = "油表估算"
                }
            }
            val v = ContentValues().apply {
                putD(this, "used_liters", used)
                put("used_src", src)
            }
            db().update("fuel_records", v, "_id=?", arrayOf(r.id.toString()))
        }
    }

    private fun diff(cur: Double?, prev: Double?): Double? {
        if (cur == null || prev == null || cur < prev) return null
        val d = cur - prev
        return if (d <= 1_000_000.0) r2(d) else null
    }

    private fun putD(v: ContentValues, k: String, d: Double?) {
        if (d == null) v.putNull(k) else v.put(k, d)
    }

    private fun valuesOf(r: Row): ContentValues = ContentValues().apply {
        put("start_ms", r.startMs)
        putD(this, "liters", r.liters)
        putD(this, "total_fee", r.totalFee)
        putD(this, "price_per_l", r.pricePerL)
        putD(this, "start_oil_pct", r.startOilPct)
        putD(this, "end_oil_pct", r.endOilPct)
        putD(this, "start_odo", r.startOdo)
        putD(this, "start_ev_odo", r.startEvOdo)
        putD(this, "start_hev_odo", r.startHevOdo)
        putD(this, "run_total", r.runTotal)
        putD(this, "run_ev", r.runEv)
        putD(this, "run_hev", r.runHev)
        putD(this, "used_liters", r.usedLiters)
        put("used_src", r.usedSrc.trim())
        put("place", r.place.trim())
        put("grade", r.grade.trim())
        put("note", r.note.trim())
        put("src", r.src.ifEmpty { "手动" })
    }

    private fun read(c: Cursor): Row {
        fun d(name: String): Double? {
            val i = c.getColumnIndex(name)
            if (i < 0 || c.isNull(i)) return null
            val v = c.getDouble(i)
            return if (v < 0 || v.isNaN()) null else v
        }
        fun s(name: String): String {
            val i = c.getColumnIndex(name)
            return if (i < 0 || c.isNull(i)) "" else c.getString(i).orEmpty()
        }
        return Row(
            id = c.getLong(c.getColumnIndexOrThrow("_id")),
            startMs = c.getLong(c.getColumnIndexOrThrow("start_ms")),
            liters = d("liters"),
            totalFee = d("total_fee"),
            pricePerL = d("price_per_l"),
            startOilPct = d("start_oil_pct"),
            endOilPct = d("end_oil_pct"),
            startOdo = d("start_odo"),
            startEvOdo = d("start_ev_odo"),
            startHevOdo = d("start_hev_odo"),
            runTotal = d("run_total"),
            runEv = d("run_ev"),
            runHev = d("run_hev"),
            usedLiters = d("used_liters"),
            usedSrc = s("used_src"),
            place = s("place"),
            grade = s("grade"),
            note = s("note"),
            src = s("src").ifEmpty { "手动" }
        )
    }

    fun formatTable(): String {
        val rows = list()
        if (rows.isEmpty()) return "暂无加油记录。可在「充电记录 → 加油」手动补录。"
        val f = ChargeStore.fmt("yyyy-MM-dd HH:mm")
        val sb = StringBuilder("── 加油记录（共 ${rows.size} 条）──\n")
        rows.forEachIndexed { i, r ->
            sb.append("${i + 1}. ").append(f.format(Date(r.startMs))).append('\n')
            sb.append("   加油量: ${r.litersValue() ?: "--"} L")
                .append("  金额: ¥${r.totalFeeValue() ?: "--"}")
                .append("  单价: ${r.priceValue() ?: "--"} 元/L\n")
            sb.append("   加油时里程: 总 ${r.startOdo ?: "--"} / EV ${r.startEvOdo ?: "--"} / HEV ${r.startHevOdo ?: "--"} km\n")
            sb.append("   距上次加油行驶: 总 +${r.runTotal ?: "--"} / EV +${r.runEv ?: "--"} / HEV +${r.runHev ?: "--"} km\n")
            sb.append("   期间耗油: ${r.usedLiters?.let { "$it L" } ?: "--"}${r.usedSrc.takeIf { it.isNotEmpty() }?.let { "（$it）" } ?: ""}\n")
            sb.append("   油站: ${r.place.ifEmpty { "--" }}  标号: ${r.grade.ifEmpty { "--" }}\n")
            if (r.note.isNotEmpty()) sb.append("   备注: ${r.note}\n")
        }
        return sb.toString()
    }

    // ────────────────────────── 云端备份（坚果云 WebDAV） ──────────────────────────

    fun exportJson(): JSONObject {
        val arr = JSONArray()
        for (r in list()) {
            val o = JSONObject()
            o.put("start_ms", r.startMs)
            fun p(k: String, v: Any?) { if (v != null) o.put(k, v) }
            p("liters", r.liters)
            p("total_fee", r.totalFee)
            p("price_per_l", r.pricePerL)
            p("start_oil_pct", r.startOilPct)
            p("end_oil_pct", r.endOilPct)
            p("start_odo", r.startOdo)
            p("start_ev_odo", r.startEvOdo)
            p("start_hev_odo", r.startHevOdo)
            p("run_total", r.runTotal)
            p("run_ev", r.runEv)
            p("run_hev", r.runHev)
            p("used_liters", r.usedLiters)
            p("used_src", r.usedSrc.ifEmpty { null })
            p("place", r.place.ifEmpty { null })
            p("grade", r.grade.ifEmpty { null })
            p("note", r.note.ifEmpty { null })
            p("src", r.src.ifEmpty { null })
            arr.put(o)
        }
        return JSONObject()
            .put("app", "com.bydcompanion.app")
            .put("type", "fuel_records")
            .put("ver", 1)
            .put("exported_at", System.currentTimeMillis())
            .put("records", arr)
    }

    /** 合并云端备份：按加油时间去重，不覆盖本地已有记录。返回 (新增, 跳过)。 */
    fun mergeFromJson(root: JSONObject): Pair<Int, Int> {
        val arr = root.optJSONArray("records")
            ?: throw IllegalArgumentException("备份文件格式不对：缺少 records")
        fun dOf(o: JSONObject, k: String): Double? =
            if (o.isNull(k)) null else o.optDouble(k, Double.NaN).takeIf { !it.isNaN() }
        fun sOf(o: JSONObject, k: String): String = o.optString(k, "").orEmpty()

        val keys = HashSet<Long>()
        for (r in list()) keys.add(r.startMs)
        var added = 0
        var skipped = 0
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val start = if (o.isNull("start_ms")) null else o.optLong("start_ms", 0L).takeIf { it > 0L }
            if (start == null || !keys.add(start)) { skipped++; continue }
            val r = Row(
                startMs = start,
                liters = dOf(o, "liters"),
                totalFee = dOf(o, "total_fee"),
                pricePerL = dOf(o, "price_per_l"),
                startOilPct = dOf(o, "start_oil_pct"),
                endOilPct = dOf(o, "end_oil_pct"),
                startOdo = dOf(o, "start_odo"),
                startEvOdo = dOf(o, "start_ev_odo"),
                startHevOdo = dOf(o, "start_hev_odo"),
                runTotal = dOf(o, "run_total"),
                runEv = dOf(o, "run_ev"),
                runHev = dOf(o, "run_hev"),
                usedLiters = dOf(o, "used_liters"),
                usedSrc = sOf(o, "used_src"),
                place = sOf(o, "place"),
                grade = sOf(o, "grade"),
                note = sOf(o, "note"),
                src = sOf(o, "src").ifEmpty { "云端" }
            )
            val inf = inferFuel(r.liters, r.totalFee, r.pricePerL)
            db().insert("fuel_records", null, valuesOf(r.copy(liters = inf.liters, totalFee = inf.totalFee, pricePerL = inf.pricePerL)))
            added++
        }
        if (added > 0) {
            recalcRunDistances()
            changed()
        }
        return added to skipped
    }
}
