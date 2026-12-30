package com.bydcompanion.app

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray

/**
 * 充电记录各字段的可自定义预设值。
 * 表单里每个字段都可选「预设」快速填入，也可以直接手动输入；预设在「设置 → 字段预设」中增删。
 */
object PresetManager {
    const val START_SOC = "start_soc"
    const val END_SOC = "end_soc"
    const val KWH = "kwh"
    const val TOTAL_ODO = "total_odo"
    const val END_ODO = "end_odo"
    const val EV_ODO = "ev_odo"
    const val END_EV_ODO = "end_ev_odo"
    const val HEV_ODO = "hev_odo"
    const val END_HEV_ODO = "end_hev_odo"
    const val TOTAL_FEE = "total_fee"
    const val ENERGY_FEE = "energy_fee"
    const val SERVICE_FEE = "service_fee"
    const val PLACE = "place"
    const val NOTE = "note"
    const val FUEL_PLACE = "fuel_place"
    const val FUEL_GRADE = "fuel_grade"
    const val FUEL_LITERS = "fuel_liters"
    const val FUEL_PRICE = "fuel_price"
    const val FUEL_TOTAL_FEE = "fuel_total_fee"

    /** 字段 key -> 中文名（设置页与弹窗共用，顺序即展示顺序）。 */
    val FIELDS: LinkedHashMap<String, String> = linkedMapOf(
        PLACE to "充电场所",
        START_SOC to "开始电量 (%)",
        END_SOC to "结束电量 (%)",
        KWH to "充电度数 (kWh)",
        TOTAL_ODO to "总公里数 (km)",
        EV_ODO to "EV公里数 (km)",
        HEV_ODO to "HEV公里数 (km)",
        TOTAL_FEE to "充电总费用 (元)",
        ENERGY_FEE to "电费 (元)",
        SERVICE_FEE to "服务费 (元)",
        NOTE to "备注",
        FUEL_PLACE to "加油站",
        FUEL_GRADE to "油品标号",
        FUEL_LITERS to "加油量 (L)",
        FUEL_PRICE to "油价 (元/L)",
        FUEL_TOTAL_FEE to "加油金额 (元)"
    )

    private val DEFAULT_PLACE = listOf("家充", "单位", "公共快充", "高速服务区", "商场")
    private val DEFAULT_FUEL_PLACE = listOf("中国石化", "中国石油", "壳牌", "中化石油")
    private val DEFAULT_FUEL_GRADE = listOf("92#", "95#", "98#", "0# 柴油")
    private const val MAX_ITEMS = 30
    private var sp: SharedPreferences? = null

    fun init(ctx: Context) {
        if (sp != null) return
        sp = ctx.applicationContext.getSharedPreferences("charge_presets", Context.MODE_PRIVATE)
        if (!sp!!.contains("init_v1")) {
            sp!!.edit().putString(PLACE, JSONArray(DEFAULT_PLACE).toString()).putBoolean("init_v1", true).apply()
        }
        if (!sp!!.contains("init_v2")) {
            sp!!.edit()
                .putString(FUEL_PLACE, JSONArray(DEFAULT_FUEL_PLACE).toString())
                .putString(FUEL_GRADE, JSONArray(DEFAULT_FUEL_GRADE).toString())
                .putBoolean("init_v2", true).apply()
        }
    }

    private fun prefs(): SharedPreferences = sp ?: throw IllegalStateException("PresetManager 未初始化")

    fun list(key: String): List<String> {
        val raw = prefs().getString(key, "") ?: return emptyList()
        if (raw.isEmpty()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            ArrayList<String>().apply {
                for (i in 0 until arr.length()) {
                    val s = arr.optString(i).trim()
                    if (s.isNotEmpty()) add(s)
                }
            }
        }.getOrDefault(emptyList())
    }

    fun add(key: String, value: String): Boolean {
        val v = value.trim().take(60)
        if (v.isEmpty()) return false
        val cur = list(key).toMutableList()
        if (cur.contains(v)) return false
        if (cur.size >= MAX_ITEMS) return false
        cur.add(v)
        prefs().edit().putString(key, JSONArray(cur).toString()).apply()
        return true
    }

    fun remove(key: String, value: String) {
        val cur = list(key).filter { it != value }
        prefs().edit().putString(key, JSONArray(cur).toString()).apply()
    }
}
