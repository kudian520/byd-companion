package com.bydcompanion.app

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * 按公网 IP 定位省份，拉取当地 92# 汽油最新价并写入设置页「默认油价」。
 * 数据源：myip.ipip.net（IP 归属）+ v2.xxapi.cn/api/oilPrice（全国各省发改委调价后油价）。
 * 两个接口均免密钥、HTTPS、国内直连；任何一步失败都静默保留原值，不影响启动。
 */
object FuelPriceAuto {
    private const val IP_URL = "https://myip.ipip.net"
    private const val OIL_URL = "https://v2.xxapi.cn/api/oilPrice"
    private const val TIMEOUT_MS = 8000

    private val PROVINCES = listOf(
        "北京", "天津", "上海", "重庆", "河北", "山西", "辽宁", "吉林", "黑龙江",
        "江苏", "浙江", "安徽", "福建", "江西", "山东", "河南", "湖北", "湖南",
        "广东", "海南", "四川", "贵州", "云南", "陕西", "甘肃", "青海",
        "内蒙古", "广西", "西藏", "宁夏", "新疆"
    )

    data class Result(val province: String, val price: Double, val date: String) {
        val meta: String get() = "$province 92# ${String.format("%.2f", price)} 元/L（$date）"
    }

    /** 冷启动调用：仅当处于自动模式时刷新，通常不弹提示。 */
    fun refreshIfAuto(context: Context, onDone: ((Result?) -> Unit)? = null) {
        if (!FuelStore.priceAuto()) return
        refresh(context, onDone)
    }

    /** 手动点「自动」调用：强制拉取一次并切回自动模式，回调在主线程。 */
    fun refresh(context: Context, onDone: ((Result?) -> Unit)? = null) {
        CoroutineScope(Dispatchers.IO).launch {
            val result = runCatching { fetch() }.getOrNull()
            if (result != null) {
                FuelStore.setDefaultPrice(result.price)
                FuelStore.setPriceAuto(true)
                FuelStore.setPriceAutoMeta(result.meta)
                AppLog.add("[油价] 自动获取 ${result.meta}")
            } else {
                AppLog.add("[油价] 自动获取失败，保留原值")
            }
            if (onDone != null) withContext(Dispatchers.Main) { onDone(result) }
        }
    }

    private fun fetch(): Result? {
        val ipText = get(IP_URL) ?: return null
        val province = parseProvince(ipText) ?: return null
        val json = get(OIL_URL) ?: return null
        val arr = JSONObject(json).optJSONArray("data") ?: return null
        var best: Result? = null
        for (i in 0 until arr.length()) {
            val row = arr.optJSONObject(i) ?: continue
            val region = row.optString("regionName", "")
            if (!region.contains(province) && !province.contains(region)) continue
            val price = row.optDouble("n92", Double.NaN)
            if (price.isNaN() || price <= 0.1 || price >= 50.0) continue
            val date = row.optString("date", "")
            best = Result(province, Math.round(price * 100.0) / 100.0, date)
            break
        }
        return best
    }

    /** 从「当前 IP：x.x.x.x  来自于：中国 河北 邯郸  电信」提取标准省名。 */
    private fun parseProvince(text: String): String? {
        val after = text.substringAfter("来自于：", text)
        val tokens = after.split(Regex("\\s+")).filter { it.isNotBlank() }
        val idx = tokens.indexOfFirst { it.startsWith("中国") }
        val raw = tokens.getOrNull(idx + 1) ?: tokens.firstOrNull() ?: return null
        return PROVINCES.firstOrNull { raw.contains(it) || it.contains(raw) }
    }

    private fun get(url: String): String? = runCatching {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = TIMEOUT_MS
        conn.readTimeout = TIMEOUT_MS
        conn.requestMethod = "GET"
        conn.setRequestProperty("User-Agent", "BydCompanion/2.97")
        conn.inputStream.use { it.bufferedReader(Charsets.UTF_8).readText() }
    }.getOrNull()

    /** 设置页默认油价下方的状态提示。 */
    fun statusText(): String =
        if (FuelStore.priceAuto()) {
            FuelStore.priceAutoMeta().takeIf { it.isNotEmpty() }?.let { "自动获取：$it" }
                ?: "自动获取：按 IP 定位省份，冷启动时更新 92# 油价"
        } else {
            "手动设定（点「自动」恢复按定位更新）"
        }
}
