package com.bydcompanion.app.cloud

import android.content.Context
import android.graphics.Bitmap
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.bydcompanion.app.AppLog
import com.bydcompanion.app.CredentialManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * 扫码授权最小流程（从 qinl-car-source-3.24.83 WatchQrService 抽出只读子集）：
 * 校时 → 出码 → 官方比亚迪 App 扫码确认 → getToken → 落盘会话。
 * 砍掉了原版「必须拿到蓝牙钥匙 dk / 蓝牙密码才算成功」的门槛，只读车况不需要蓝牙钥匙。
 */
object WatchQrService {
    const val QR_PREFIX = "watchQRCode://yangwang=SEC_PRE"
    const val SESSION_KEY = "ble_watch_session"

    private const val POLL_MS = 2500L
    private const val ROUND_SECS = 110
    private const val MAX_ROUNDS = 6

    data class Event(
        val stage: String,       // init | qr | confirm | ok | fail
        val message: String,
        val qr: Bitmap? = null,
        val round: Int = 0
    )

    @Volatile private var running = false
    private var job: Job? = null

    fun isRunning(): Boolean = running

    fun cancel() {
        running = false
        job?.cancel()
        job = null
    }

    fun hasSession(): Boolean = CredentialManager.get(SESSION_KEY, "").isNotEmpty()

    fun clearSession() {
        CredentialManager.remove(SESSION_KEY)
    }

    fun start(context: Context, onEvent: (Event) -> Unit) {
        cancel()
        running = true
        job = CoroutineScope(Dispatchers.IO).launch {
            try {
                flow(context.applicationContext, onEvent)
            } catch (t: Throwable) {
                onEvent(Event("fail", "授权异常：${t.javaClass.simpleName} ${t.message}"))
            } finally {
                running = false
            }
        }
    }

    private suspend fun flow(ctx: Context, onEvent: (Event) -> Unit) {
        onEvent(Event("init", "正在初始化原厂加密通道…"))
        CredentialManager.init(ctx)
        WatchChan.init(ctx)
        if (!WatchChan.isReady) {
            onEvent(Event("fail", "加密通道不可用：${WatchChan.lastError}"))
            return
        }
        val self = WatchChan.selftest(ctx)
        if (self.isNotEmpty()) {
            onEvent(Event("fail", "通道自检未通过：\n$self"))
            return
        }
        AppLog.add("[扫码] 加密通道自检通过")

        for (ver in 1..MAX_ROUNDS) {
            if (!running) return
            val c = WatchApiClient()
            runCatching { c.serverTime() }
                .onFailure { AppLog.add("[扫码] 校时失败（继续）：${it.message}") }

            val info = try {
                c.createQrCode()
            } catch (t: Throwable) {
                AppLog.add("[扫码] 第 $ver 轮出码失败：${t.message}")
                onEvent(Event("init", "第 $ver 轮出码失败，3 秒后重试：${t.message}", round = ver))
                delay(3000)
                continue
            }
            val uuid = info.optString("uuid", "")
            if (uuid.isEmpty()) {
                AppLog.add("[扫码] 没有 uuid：${info.toString().take(160)}")
                onEvent(Event("init", "云端未返回 uuid，3 秒后重试", round = ver))
                delay(3000)
                continue
            }

            val qrText = QR_PREFIX + uuid
            val bmp = try { renderQr(qrText, 560) } catch (t: Throwable) {
                onEvent(Event("fail", "二维码渲染失败：${t.message}"))
                return
            }
            onEvent(Event("qr", "请用「比亚迪官方 App」扫这张码并点确认（第 $ver 轮）", qr = bmp, round = ver))
            AppLog.add("[扫码] 出码成功 uuid=${uuid.take(16)}…")

            val t0 = System.currentTimeMillis()
            var lastCs = ""
            var confirmed = false
            while (System.currentTimeMillis() - t0 < ROUND_SECS * 1000L) {
                if (!running) return
                val st = try {
                    c.qrCodeStatus(uuid)
                } catch (t: Throwable) {
                    AppLog.add("[扫码] 状态轮询异常：${t.message}")
                    delay(POLL_MS)
                    continue
                }
                val cs = st.optString("codeStatus", "")
                if (cs.isNotEmpty() && cs != lastCs) {
                    lastCs = cs
                    AppLog.add("[扫码] codeStatus=$cs")
                }
                if (!c.appChannel.isNullOrEmpty()) {
                    confirmed = true
                    break
                }
                delay(POLL_MS)
            }
            if (!confirmed) {
                AppLog.add("[扫码] 第 $ver 轮二维码超时，自动换新码")
                onEvent(Event("init", "第 $ver 轮未确认，自动换新码…", round = ver))
                continue
            }

            onEvent(Event("confirm", "已确认，正在换取云端令牌…", round = ver))
            var tokenOk = false
            repeat(3) { attempt ->
                try {
                    c.getToken(uuid)
                    tokenOk = true
                } catch (t: Throwable) {
                    AppLog.add("[扫码] getToken 第 ${attempt + 1} 次失败：${t.message}")
                }
                if (!tokenOk) delay(2000)
            }
            if (!tokenOk) {
                onEvent(Event("init", "换取令牌失败，重新出码…", round = ver))
                continue
            }
            AppLog.add("[扫码] 令牌就绪 encryToken=${c.encryToken?.take(6)}… objective=${c.objective}")

            // 可选：取车辆基本信息（VIN / 能源类型 / T-Box 版本）；失败则只用 token 中的 objective
            var autoType = ""
            var energyType = ""
            var tboxVersion = ""
            runCatching { c.vehicleInfo() }.onSuccess { vi ->
                fun deep(o: Any?, keys: Array<String>): String {
                    if (o is JSONObject) {
                        for (k in keys) {
                            val v = o.opt(k)
                            if (v is String && v.isNotEmpty()) return v
                            if (v is Number) return v.toString()
                        }
                        val it = o.keys()
                        while (it.hasNext()) {
                            val r = deep(o.opt(it.next()), keys)
                            if (r.isNotEmpty()) return r
                        }
                    }
                    return ""
                }
                autoType = deep(vi, arrayOf("autoType"))
                energyType = deep(vi, arrayOf("energyType"))
                tboxVersion = deep(vi, arrayOf("tboxVersion"))
                AppLog.add("[扫码] vehicleInfo OK autoType=$autoType energyType=$energyType tboxVersion=$tboxVersion")
            }.onFailure { AppLog.add("[扫码] vehicleInfo 未取到（用车况默认值）：${it.message}") }

            val vin = c.objective.orEmpty()
            if (vin.isEmpty()) {
                onEvent(Event("fail", "云端未返回车辆 VIN（objective），请重新扫码"))
                return
            }

            val o = JSONObject()
            fun p(k: String, v: Any?) {
                if (v == null) return
                val s = v.toString()
                if (s.isEmpty()) return
                runCatching { o.put(k, s) }
            }
            p("watch_imei", c.watchImei)
            p("sign_token", c.signToken)
            p("encry_token", c.encryToken)
            p("app_channel", c.appChannel)
            p("identifier", c.identifier)
            p("identifier_type", c.identifierType)
            p("objective", vin)
            p("vehicle_brand", c.vehicleBrand)
            p("app_version", c.appVersion)
            p("soft_type", c.softType)
            p("terminal_type", c.terminalType)
            p("pass_word", c.passWord)
            p("support", c.support)
            p("auto_type", autoType)
            p("energy_type", energyType.ifEmpty { "0" })
            p("tbox_version", tboxVersion.ifEmpty { "1" })
            o.put("time_base", c.timeBase)
            CredentialManager.put(SESSION_KEY, o.toString())
            CredentialManager.put(CredentialManager.BLE_WATCH_VIN, vin)

            WatchCloud.clearLoginLost()
            onEvent(Event("ok", "授权成功，VIN=${vin.take(6)}…****${vin.takeLast(4)}", round = ver))
            return
        }
        onEvent(Event("fail", "连续 $MAX_ROUNDS 轮二维码都未被确认，请用官方比亚迪 App 扫码并点「确认」"))
    }

    private fun renderQr(text: String, size: Int): Bitmap {
        val hints = HashMap<EncodeHintType, Any>()
        hints[EncodeHintType.MARGIN] = 1
        hints[EncodeHintType.ERROR_CORRECTION] = ErrorCorrectionLevel.M
        hints[EncodeHintType.CHARACTER_SET] = "UTF-8"
        val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, hints)
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        for (y in 0 until size) {
            for (x in 0 until size) {
                bmp.setPixel(x, y, if (m.get(x, y)) 0xFF000000.toInt() else 0xFFFFFFFF.toInt())
            }
        }
        return bmp
    }
}
