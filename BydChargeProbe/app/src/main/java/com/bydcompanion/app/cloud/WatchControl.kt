package com.bydcompanion.app.cloud

import android.content.Context
import com.bydcompanion.app.AppLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * 扫码会话版云控（门锁 / 寻车 / 车窗 / 后备箱 / 熄火 共 8 条）。
 *
 * 时序对齐 qinl-car-source-3.24.83 WatchCloud.command：
 *   会话恢复 → 取新鲜 requestSerial（10 分钟复用）→ remoteAwakeRequest（失败不阻断）
 *   → remoteControl（commandPwd = getToken 响应 passWord，按指令选参数包）
 *   → 仅当响应带 uuid 时轮询 remoteControlResultPlain；无 uuid 按「云端已受理」返回。
 *   8 条指令均单发一条 remoteControl：尾门与四门锁在官方是独立两组码，
 *   OPENTRUNK 不前置 OPENDOOR，CLOSETRUNK 也不自动落锁（对齐官方手机 App 行为）。
 *   熄火对齐 WatchCloud.CMD_TYPE（3.15.114 定案）：off → CLOSEAIR（与关空调同指令，
 *   全 0 参数包）；VPDREMOTEPOWER / REMOTEPOWER 在扫码域 busy 或条件不满足，不再使用。
 *
 * 已知限制（3.20.11 实测定案）：比亚迪 HTTP 这个通道普遍回空 {}，不下发执行终态
 * （官方 App 靠 MQTT 推送）。所以结果如实显示「已下发」，绝不谎报「已成功」；
 * 下发后约 1.2 秒起由 [verify] 拉下发后的新鲜车况复核目标状态，并把整份快照一并返回，
 * 供界面按字段转正（含锁车联动自动升窗等联动变化），判出生效立即返回、不必死等。
 */
object WatchControl {

    enum class Cmd(val type: String, val title: String, val confirm: String) {
        LOCK("LOCKDOOR", "锁车", "确认向车辆下发「锁车」指令？"),
        UNLOCK("OPENDOOR", "解锁", "确认向车辆下发「解锁」指令？"),
        FIND("FINDCAR", "寻车", "确认下发「寻车」？车辆会响应灯光/鸣笛，方便找车。"),
        CLOSEWINDOW("CLOSEWINDOW", "关车窗", "确认下发「关车窗」？需车辆处于熄火状态。"),
        DOWNWINDOW("DOWNWINDOW", "车窗透气", "确认下发「车窗透气」？四窗各降透气档，需车辆熄火。"),
        OPENTRUNK("OPENTRUNK", "开后备箱", "确认下发「开后备箱」？需电动尾门，只开尾门、不解锁车辆。"),
        CLOSETRUNK("CLOSETRUNK", "关后备箱", "确认下发「关后备箱」？需电动尾门。"),
        OFF("CLOSEAIR", "熄火", "确认下发「熄火」？扫码通道底层为 CLOSEAIR（关空调指令），部分车型借此联动熄火。");

        /** 控制参数包：仅 DOWNWINDOW 要带四窗透气档位，其余统一全 0 包。 */
        val params: String get() = if (this == DOWNWINDOW) DOWNWINDOW_PARAMS else ZERO_PARAMS
    }

    data class Result(val ok: Boolean, val detail: String)

    private const val TAG = "WatchControl"
    private const val SERIAL_TTL_MS = 10 * 60 * 1000L
    private const val CTRL_POLL = 6
    private const val CTRL_GAP_MS = 1500L
    private const val LOCK_VERIFY_TRIES = 3
    private const val LOCK_VERIFY_FIRST_MS = 1200L
    private const val LOCK_VERIFY_GAP_MS = 1200L

    /** 门窗/后备箱/寻车的全 0 控制参数（官方 WatchControlParamsMap 默认构造）。 */
    private val ZERO_PARAMS: String = JSONObject().apply {
        put("acSwitch", 0); put("airControl", 0); put("airDefrost", 0)
        put("airFastTempDown", 0); put("airFastTempUp", 0); put("airVentilate", 0)
        put("circleMode", 0); put("copilotSettingTemp", 0); put("copilotVentilation", 0)
        put("defrost", 0); put("mainSettingTemp", 0); put("mainVentilation", 0)
        put("remoteMode", 0); put("timeSpan", 0); put("ventilate", 0)
        put("windLevel", 0); put("windMode", 0)
    }.toString()

    /**
     * 车窗透气（DOWNWINDOW）专属参数：官方 C1/b 对四窗各补 "5"（透气档）。
     * 实测只发全 0 包会「云端受理但车不动」；官方请求体没有 functionNo，不要加。
     */
    private val DOWNWINDOW_PARAMS: String = JSONObject().apply {
        put("downWindowsZq", "5")
        put("downWindowsYq", "5")
        put("downWindowsZh", "5")
        put("downWindowsYh", "5")
    }.toString()

    private val LOCK_KEYS = arrayOf(
        "leftFrontDoorLock", "rightFrontDoorLock", "leftRearDoorLock", "rightRearDoorLock"
    )
    private val WINDOW_KEYS = arrayOf(
        "leftFrontWindow", "rightFrontWindow", "leftRearWindow", "rightRearWindow"
    )

    /** 下发后复核结果：matched 判目标状态，snapshot 为拉到的下发后新鲜车况（可用于转正联动变化）。 */
    data class VerifyOutcome(
        val matched: Boolean?,
        val snapshot: JSONObject?,
        val detail: String
    )

    @Volatile private var appCtx: Context? = null
    @Volatile private var lastSerial = ""
    @Volatile private var lastSerialAt = 0L

    fun attach(ctx: Context) {
        appCtx = ctx.applicationContext
        WatchCloud.attach(ctx)
    }

    fun ready(): Boolean = WatchCloud.hasSession() && !WatchCloud.isLoginLost()

    private fun sessionObj(): JSONObject =
        try { JSONObject(com.bydcompanion.app.CredentialManager.get(WatchQrService.SESSION_KEY, "{}")) }
        catch (_: Throwable) { JSONObject() }

    private fun freshSerial(): String {
        val s = lastSerial
        return if (s.isNotEmpty() && System.currentTimeMillis() - lastSerialAt <= SERIAL_TTL_MS) s else ""
    }

    private fun rememberSerial(s: String) {
        if (s.isEmpty()) return
        lastSerial = s
        lastSerialAt = System.currentTimeMillis()
    }

    /** 下发一条指令。所有网络调用在 IO 协程内完成，失败返回 ok=false + 原因，不抛给 UI。 */
    suspend fun send(cmd: Cmd): Result = withContext(Dispatchers.IO) {
        try {
            val ctx = appCtx ?: throw WatchApiError("上下文未就绪，请先打开 App 再试")
            WatchChan.init(ctx)
            if (!WatchChan.isReady) throw WatchApiError("加密通道不可用：" + WatchChan.lastError)

            val c = WatchCloud.client() ?: throw WatchApiError("本机没有扫码会话，请先扫码授权")
            val o = sessionObj()
            val vin = o.optString("objective", "").trim()
                .ifEmpty { com.bydcompanion.app.CredentialManager.get(com.bydcompanion.app.CredentialManager.BLE_WATCH_VIN, "") }
                .ifEmpty { com.bydcompanion.app.CredentialManager.get(com.bydcompanion.app.CredentialManager.BYD_VIN, "") }
            if (vin.isEmpty()) throw WatchApiError("会话里没有 VIN，请重新扫码")

            val autoType = o.optString("auto_type", "").trim()
            val energyType = o.optString("energy_type", "").trim().ifEmpty { "0" }
            val tboxVersion = o.optString("tbox_version", "").trim().ifEmpty { "1" }
            val version = c.appVersion ?: WatchApiClient.WATCH_APP_VERSION
            val pwd = c.passWord
            if (pwd.isNullOrEmpty()) {
                throw WatchApiError("授权记录里没有云控口令，请重新扫码授权")
            }

            // 串号：10 分钟内复用；过期或无串号时先触发车况拿新串号
            val serial = freshSerial().ifEmpty {
                c.vehicleRealTimeRequest(vin, energyType, version, tboxVersion)
                    .optString("requestSerial", "")
            }
            if (serial.isEmpty()) throw WatchApiError("拿不到车况串号，无法云控")
            rememberSerial(serial)

            // 唤醒车机（失败不阻断，车可能醒着）
            runCatching { c.remoteAwake(vin) }
                .onFailure { AppLog.add("[$TAG] 唤醒失败（继续下发）：${it.message}") }

            val resp = c.remoteControl(
                vin, tboxVersion, serial, autoType, pwd, cmd.type, cmd.params, version
            )
            val uuid = resp.optString("uuid", "")
            if (uuid.isEmpty()) {
                AppLog.add("[$TAG] ${cmd.title}(${cmd.type}) → 云端已受理，无回执流水号")
                val tail = if (cmd == Cmd.LOCK) "，稍后用车况复核门锁" else "，请留意车辆响应"
                return@withContext Result(true, "${cmd.title}已下发（云端已受理，不回执行终态$tail）")
            }

            for (i in 0 until CTRL_POLL) {
                val plain = c.remoteControlResultPlain(vin, tboxVersion, uuid, cmd.type, version)
                if (plain.contains("\"res\":2")) {
                    AppLog.add("[$TAG] ${cmd.title}(${cmd.type}) → 车端已确认 res=2")
                    return@withContext Result(true, "${cmd.title}已下发（车端已确认）")
                }
                if (plain.contains("\"res\":3")) {
                    throw WatchApiError("车端执行失败（res=3），车辆可能离线或拒绝了该指令")
                }
                if (i < CTRL_POLL - 1) delay(CTRL_GAP_MS)
            }
            AppLog.add("[$TAG] ${cmd.title}(${cmd.type}) → 云端已受理，回执轮询未出终态")
            Result(true, "${cmd.title}已下发（云端已受理，未拿到执行终态）")
        } catch (t: Throwable) {
            val msg = when (t) {
                is WatchApiError -> t.message.orEmpty()
                else -> "${t.javaClass.simpleName}: ${t.message}"
            }
            AppLog.add("[$TAG] ${cmd.title} 下发失败：$msg")
            Result(false, "${cmd.title}下发失败：$msg")
        }
    }

    private fun validInt(d: JSONObject, key: String): Int? {
        val n = d.opt(key)?.toString()?.trim()?.toIntOrNull() ?: return null
        return if (n < 0 || n == 999 || n == -999) null else n
    }

    /** 按指令判定新鲜快照里的目标状态；缺判据字段返回 null。 */
    private fun stateMatched(cmd: Cmd, d: JSONObject): Boolean? {
        val locks = LOCK_KEYS.map { validInt(d, it) }
        val wins = WINDOW_KEYS.map { validInt(d, it) }
        return when (cmd) {
            Cmd.LOCK -> if (locks.all { it != null }) locks.all { it == 2 } else null
            Cmd.UNLOCK -> if (locks.all { it != null }) locks.all { it != 2 } else null
            Cmd.CLOSEWINDOW -> if (wins.all { it != null }) wins.all { it == 1 } else null
            Cmd.DOWNWINDOW -> if (wins.all { it != null }) wins.all { it == 5 } else null
            Cmd.OPENTRUNK -> validInt(d, "trunkLid")?.let { it == 1 }
            Cmd.CLOSETRUNK -> validInt(d, "trunkLid")?.let { it == 0 }
            Cmd.OFF -> validInt(d, "powerGear")?.let { it == 1 }
            Cmd.FIND -> null
        }
    }

    /**
     * 下发后约 1.2 秒起快速拉新鲜车况复核目标状态，判出生效立即返回。
     * 最多试 [LOCK_VERIFY_TRIES] 次、每次间隔 1.2 秒（约 1.2~5 秒），避免死等。
     * minTimeMs 用 sentAtMs - 1000L：既只认下发后的新快照（避免旧快照误报），
     * 也容忍 1 秒的秒级时间戳/设备时钟误差。
     * 无论是否命中，只要拉到了新鲜快照就一并返回，供界面同步锁车联动升窗等变化。
     */
    suspend fun verify(cmd: Cmd, sentAtMs: Long): VerifyOutcome = withContext(Dispatchers.IO) {
        if (cmd == Cmd.FIND) return@withContext VerifyOutcome(null, null, "寻车无状态判据")
        var hasEvidence = false
        var lastSnapshot: JSONObject? = null
        for (i in 0 until LOCK_VERIFY_TRIES) {
            delay(if (i == 0) LOCK_VERIFY_FIRST_MS else LOCK_VERIFY_GAP_MS)
            try {
                val d = WatchCloud.brief(minTimeMs = sentAtMs - 1000L, pollMax = 2)
                lastSnapshot = d
                val matched = stateMatched(cmd, d)
                if (matched != null) hasEvidence = true
                AppLog.add("[$TAG] ${cmd.title}复核第 ${i + 1} 次：" +
                    when (matched) {
                        true -> "已生效"
                        false -> "未看到目标状态"
                        null -> "判据不足（字段未上报）"
                    })
                if (matched == true) return@withContext VerifyOutcome(true, d, "已生效")
            } catch (t: Throwable) {
                AppLog.add("[$TAG] ${cmd.title}复核第 ${i + 1} 次未取到新鲜车况：${t.message}")
            }
        }
        VerifyOutcome(
            if (hasEvidence) false else null,
            lastSnapshot,
            if (hasEvidence) "暂未看到目标状态" else "未取得新鲜车况判据"
        )
    }

    suspend fun verifyLock(sentAtMs: Long): VerifyOutcome = verify(Cmd.LOCK, sentAtMs)
}
