package com.bydcompanion.app.cloud

import android.content.Context
import com.bydcompanion.app.AppLog
import com.bydcompanion.app.CredentialManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * 扫码会话版车况读取（从 qinl-car-source-3.24.83 抽出最小只读子集）。
 * 只做：会话恢复 → vehicleRealTimeRequest → vehicleRealTimeResult 轮询 → 返回原始字段。
 */
object WatchCloud {
    private const val TAG = "WatchCloud"
    private const val RT_POLL = 10
    private const val RT_GAP_MS = 1200L

    @Volatile private var appCtx: Context? = null
    @Volatile private var loginLostAt = 0L
    @Volatile private var loginLostCode = ""
    @Volatile private var loginLostMsg = ""

    private const val KEY_LOST = "login_lost_code"

    fun attach(ctx: Context) {
        appCtx = ctx.applicationContext
        CredentialManager.init(ctx)
        val code = CredentialManager.get(KEY_LOST, "")
        if (code.isNotEmpty()) {
            loginLostAt = System.currentTimeMillis()
            loginLostCode = code
            loginLostMsg = "云端登录已失效，请重新扫码授权"
        }
    }

    fun markLoginLost(code: String, msg: String) {
        if (loginLostAt > 0L && loginLostCode == code) return
        loginLostAt = System.currentTimeMillis()
        loginLostCode = code
        loginLostMsg = msg
        CredentialManager.put(KEY_LOST, code)
        AppLog.add("[$TAG] 云端登录失效 code=$code $msg")
    }

    fun clearLoginLost() {
        CredentialManager.remove(KEY_LOST)
        if (loginLostAt <= 0L) return
        loginLostAt = 0L
        loginLostCode = ""
        loginLostMsg = ""
        AppLog.add("[$TAG] 云端登录已恢复")
    }

    fun isLoginLost(): Boolean = loginLostAt > 0L || CredentialManager.get(KEY_LOST, "").isNotEmpty()

    fun loginLostJson(): String = try {
        JSONObject()
            .put("lost", if (loginLostAt > 0L) 1 else 0)
            .put("code", loginLostCode)
            .put("msg", loginLostMsg)
            .toString()
    } catch (_: Throwable) { "{\"lost\":0}" }

    fun hasSession(): Boolean {
        val js = CredentialManager.get(WatchQrService.SESSION_KEY, "")
        if (js.isEmpty()) return false
        return try {
            val o = JSONObject(js)
            o.optString("sign_token", "").isNotEmpty() && o.optString("encry_token", "").isNotEmpty()
        } catch (_: Throwable) { false }
    }

    fun client(): WatchApiClient? {
        val js = CredentialManager.get(WatchQrService.SESSION_KEY, "")
        if (js.isEmpty()) return null
        val o = try { JSONObject(js) } catch (_: Throwable) { return null }
        val imei = o.optString("watch_imei", "")
        val encry = o.optString("encry_token", "")
        if (imei.isEmpty() || encry.isEmpty()) return null
        val c = WatchApiClient(watchImei = imei)
        c.setSession(
            signToken = o.optString("sign_token", "").ifEmpty { null },
            encryToken = encry,
            appChannel = o.optString("app_channel", "").ifEmpty { null },
            identifier = o.optString("identifier", "").ifEmpty { null },
            identifierType = o.optString("identifier_type", "").ifEmpty { null },
            objective = o.optString("objective", "").ifEmpty { null },
            vehicleBrand = o.optString("vehicle_brand", "").ifEmpty { null },
            appVersion = o.optString("app_version", "").ifEmpty { null },
            softType = o.optString("soft_type", "").ifEmpty { null },
            terminalType = o.optString("terminal_type", "").ifEmpty { null },
            passWord = o.optString("pass_word", "").ifEmpty { null },
            support = o.optString("support", "").ifEmpty { null },
            timeBase = o.optLong("time_base", 0L)
        )
        return c
    }

    private fun sessionObj(): JSONObject =
        try { JSONObject(CredentialManager.get(WatchQrService.SESSION_KEY, "{}")) }
        catch (_: Throwable) { JSONObject() }

    private fun basicOf(o: JSONObject): Triple<String, String, String> = Triple(
        o.optString("auto_type", "").trim(),
        o.optString("energy_type", "").trim().ifEmpty { "0" },
        o.optString("tbox_version", "").trim().ifEmpty { "1" }
    )

    /** 触发 + 轮询，返回车况原始 JSONObject（含 elecPercent / chargeState / totalMileage …）。 */
    suspend fun brief(minTimeMs: Long = 0L, pollMax: Int = RT_POLL): JSONObject =
        withContext(kotlinx.coroutines.Dispatchers.IO) {
            val ctx = appCtx ?: throw WatchApiError("上下文未就绪，请先打开 App 再试")
            WatchChan.init(ctx)
            if (!WatchChan.isReady) throw WatchApiError("加密通道不可用：" + WatchChan.lastError)

            val o = sessionObj()
            val c = client() ?: throw WatchApiError("本机没有扫码会话，请先扫码授权")
            val vin = o.optString("objective", "").trim()
                .ifEmpty { CredentialManager.get(CredentialManager.BLE_WATCH_VIN, "") }
                .ifEmpty { CredentialManager.get(CredentialManager.BYD_VIN, "") }
            if (vin.isEmpty()) throw WatchApiError("会话里没有 VIN（objective），请重新扫码")

            val (_, energyType, tboxVersion) = basicOf(o)
            val version = c.appVersion ?: WatchApiClient.WATCH_APP_VERSION
            val maxPoll = pollMax.coerceAtLeast(1)

            var serial = c.vehicleRealTimeRequest(vin, energyType, version, tboxVersion)
                .optString("requestSerial", "")
            if (serial.isEmpty()) throw WatchApiError("云端没回 requestSerial")

            var data: JSONObject? = null
            var stale = 0
            for (i in 0 until maxPoll) {
                val r = c.vehicleRealTimeResult(
                    vin, energyType, tboxVersion, serial, version, c.support.orEmpty()
                )
                val tRaw = r.opt("time")
                val tv = (tRaw as? Number)?.toLong()
                    ?: tRaw?.toString()?.trim()?.toLongOrNull() ?: 0L
                if (tv == 0L) {
                    if (i < maxPoll - 1) delay(RT_GAP_MS)
                    continue
                }
                if (minTimeMs > 0L && tv * 1000L < minTimeMs) {
                    stale++
                    val s2 = runCatching {
                        c.vehicleRealTimeRequest(vin, energyType, version, tboxVersion)
                            .optString("requestSerial", "")
                    }.getOrDefault("")
                    if (s2.isNotEmpty()) serial = s2
                    if (i < maxPoll - 1) delay(RT_GAP_MS)
                    continue
                }
                data = r
                break
            }
            if (data == null) throw WatchApiError(
                if (stale > 0) "车况全是陈旧快照（丢弃 $stale 次）"
                else "车况轮询超时（车机未上报，稍后重试）"
            )
            AppLog.add("[$TAG] 车况 OK：${data.length()} 字段 serial=${serial.take(8)}…")
            data
        }
}
