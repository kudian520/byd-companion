package com.bydcompanion.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 车机历史行程的本地缓存（唯一行程来源：坚果云 BydCompanion/car_trips.json）。
 *
 * 车机启动时只读 EC_database.db 并整份上传，手机仅下载查看，不回传、不合并。
 */
object CarTripStore {

    data class Trip(
        var startMs: Long = 0,
        var endMs: Long = 0,
        var distanceKm: Double = Double.NaN,
        var energyKwh: Double = Double.NaN,
        var fuelL: Double = Double.NaN,
        var extra: String = "",
        var source: String = ""
    ) {
        fun startTime(): String = fmt(startMs)
        fun endTime(): String = fmt(endMs)
        fun duration(): String {
            if (startMs <= 0 || endMs <= 0) return "-"
            val s = (endMs - startMs) / 1000
            if (s < 0) return "-"
            if (s < 60) return "${s}秒"
            if (s < 3600) return "${s / 60}分${s % 60}秒"
            return "${s / 3600}小时${(s % 3600) / 60}分"
        }
    }

    private fun fmt(ms: Long): String =
        if (ms <= 0) "-" else SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(Date(ms))

    private const val CACHE_FILE = "car_trips_cache.json"
    private lateinit var ctx: Context

    fun init(c: Context) { ctx = c.applicationContext }

    private fun cacheFile(): File = File(ctx.filesDir, CACHE_FILE)

    fun load(): MutableList<Trip> {
        val f = cacheFile()
        if (!f.exists()) return ArrayList()
        val arr = runCatching { JSONObject(f.readText()).optJSONArray("trips") }.getOrNull()
            ?: return ArrayList()
        return parse(arr)
    }

    fun save(trips: List<Trip>) {
        val arr = JSONArray()
        for (t in trips) {
            arr.put(JSONObject().apply {
                put("start_ms", t.startMs)
                put("end_ms", t.endMs)
                putOpt("distance_km", if (t.distanceKm.isNaN()) null else t.distanceKm)
                putOpt("energy_kwh", if (t.energyKwh.isNaN()) null else t.energyKwh)
                putOpt("fuel_l", if (t.fuelL.isNaN()) null else t.fuelL)
                put("source", t.source)
            })
        }
        runCatching {
            cacheFile().writeText(JSONObject().apply {
                put("app", "com.bydcompanion.app")
                put("type", "car_trips")
                put("ver", 1)
                put("trips", arr)
            }.toString())
        }
    }

    /** 解析车机版 car_trips.json 并整份替换本地缓存，返回条数。 */
    fun replace(text: String): Int {
        val arr = runCatching { JSONObject(text).optJSONArray("trips") }.getOrNull()
            ?: return 0
        val list = parse(arr)
        save(list)
        return list.size
    }

    private fun num(o: JSONObject, key: String): Double {
        val v = o.opt(key)
        if (v == null || v == JSONObject.NULL) return Double.NaN
        return v.toString().toDoubleOrNull()?.takeIf { it.isFinite() } ?: Double.NaN
    }

    private fun parse(arr: JSONArray): MutableList<Trip> {
        val out = ArrayList<Trip>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val start = o.optLong("start_ts", o.optLong("start_ms", 0L))
            if (start <= 0L) continue
            out.add(Trip(
                startMs = start,
                endMs = o.optLong("end_ts", o.optLong("end_ms", 0L)),
                distanceKm = num(o, "km").let { if (it.isNaN()) num(o, "distance_km") else it },
                energyKwh = num(o, "kwh").let { if (it.isNaN()) num(o, "energy_kwh") else it },
                fuelL = num(o, "fuel_l"),
                source = "车机"
            ))
        }
        out.sortByDescending { it.startMs }
        return out
    }
}
