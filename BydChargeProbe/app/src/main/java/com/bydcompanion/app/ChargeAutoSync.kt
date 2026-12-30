package com.bydcompanion.app

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.security.MessageDigest

/**
 * 消费记录与坚果云的自动对齐：
 *  1. 打开 App 时下载云端 charges.json 与 fuel_records.json，与本地按主键去重合并；
 *  2. 本地充电 / 加油记录只要有增删改/合并新增，各自按指纹防抖自动上传备份；内容指纹未变则不上传。
 * 两份备份彼此独立，互不影响，也不动车机行程 car_trips.json。
 * 无闹钟、无常驻服务，全部由打开 App 或本地数据变更驱动。
 */
object ChargeAutoSync {
    /** 由界面注入：统一显示网络进度条与结果通知。 */
    interface NetListener {
        fun begin(label: String): Int
        fun step(id: Int, label: String)
        fun end(id: Int)
        fun result(title: String, body: String, ok: Boolean, manual: Boolean)
    }

    @Volatile var netListener: NetListener? = null

    private const val KEY_HASH = "charge_backup_hash"
    private const val KEY_LAST_AT = "charge_backup_at"
    private const val KEY_FUEL_HASH = "fuel_backup_hash"
    private const val KEY_FUEL_LAST_AT = "fuel_backup_at"
    const val FUEL_REMOTE_PATH = JianguoyunConfig.DEFAULT_FUEL_PATH
    private const val DEBOUNCE_MS = 900L

    private fun fuelPathOf(cfg: JianguoyunConfig.Config): String =
        cfg.fuelPath.trim().ifEmpty { FUEL_REMOTE_PATH }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    /** 串行化「启动下载合并」「自动上传」「手动覆盖上传」，避免并发互相覆盖。 */
    private val syncLock = Any()
    @Volatile private var appCtx: Context? = null
    private var pendingJob: Job? = null

    fun init(ctx: Context) {
        appCtx = ctx.applicationContext
        CredentialManager.init(appCtx!!)
        JianguoyunConfig.init(appCtx!!)
        ChargeStore.onChanged = { scheduleUpload() }
        FuelStore.onChanged = { scheduleUpload() }
    }

    /** 打开 App 或回前台时：先下载合并云端两份备份，再把本地多出的改动补传上去。 */
    fun syncOnLaunch() {
        val cfg = JianguoyunConfig.get()
        if (!cfg.isReady) return
        val listener = netListener
        val netId = listener?.begin("云端对齐消费记录") ?: 0
        scope.launch {
            var msg = ""
            var ok = true
            try {
                synchronized(syncLock) {
                    val parts = ArrayList<String>()
                    val cloudText = runCatching { JianguoyunSync.download(cfg) }.getOrNull()
                    if (cloudText != null) {
                        val (add, skip) = runCatching {
                            ChargeStore.mergeFromJson(JSONObject(cloudText))
                        }.getOrDefault(0 to 0)
                        parts.add(if (add > 0) "充电新增 $add 条（重复 $skip）" else "充电无新增（重复 $skip）")
                        if (add > 0) ChargeStore.addEvent("backup", "启动对齐：充电新增 $add 条")
                    } else {
                        parts.add("充电云端暂无备份或暂不可达")
                        ChargeStore.addEvent("backup", "启动对齐：充电云端暂无备份或暂不可达，保持本地记录")
                    }
                    val fuelText = runCatching { JianguoyunSync.download(cfg, fuelPathOf(cfg)) }.getOrNull()
                    if (fuelText != null) {
                        val (add, skip) = runCatching {
                            FuelStore.mergeFromJson(JSONObject(fuelText))
                        }.getOrDefault(0 to 0)
                        parts.add(if (add > 0) "加油新增 $add 条（重复 $skip）" else "加油无新增（重复 $skip）")
                        if (add > 0) ChargeStore.addEvent("backup", "启动对齐：加油新增 $add 条")
                    } else {
                        parts.add("加油云端暂无备份")
                    }
                    msg = parts.joinToString("；")
                }
                uploadIfChanged(showToast = false)
                uploadFuelIfChanged(showToast = false)
                ok = true
            } catch (t: Throwable) {
                ok = false
                msg = "启动对齐异常：${t.message ?: t.javaClass.simpleName}"
                ChargeStore.addEvent("backup", msg)
                AppLog.add("[坚果云] $msg")
            } finally {
                runCatching { listener?.result(if (ok) "云端对齐完成" else "云端对齐失败", msg, ok, false) }
                runCatching { listener?.end(netId) }
            }
        }
    }

    /** 手动上传：本地两份全量直接覆盖云端，不下载、不合并。 */
    fun uploadManual(cfg: JianguoyunConfig.Config): String = synchronized(syncLock) {
        synchronized(this) { pendingJob?.cancel() }
        val chargeJson = ChargeStore.exportJson().toString()
        val fuelJson = FuelStore.exportJson().toString()
        val cRet = JianguoyunSync.upload(cfg, chargeJson)
        markUploaded(chargeJson)
        val fRet = JianguoyunSync.upload(cfg, fuelJson, fuelPathOf(cfg))
        markFuelUploaded(fuelJson)
        "充电 ${ChargeStore.list(10000).size} 条 + 加油 ${FuelStore.list().size} 条已覆盖云端 · $cRet · $fRet"
    }

    /** 手动下载合并两份云端备份。 */
    fun downloadMergeAll(cfg: JianguoyunConfig.Config): String = synchronized(syncLock) {
        val sb = StringBuilder()
        val cText = runCatching { JianguoyunSync.download(cfg) }.getOrNull()
        if (cText != null) {
            val (add, skip) = runCatching { ChargeStore.mergeFromJson(JSONObject(cText)) }.getOrDefault(0 to 0)
            sb.append("充电新增 $add 条，跳过重复 $skip 条")
        } else sb.append("充电云端暂无备份")
        val fText = runCatching { JianguoyunSync.download(cfg, fuelPathOf(cfg)) }.getOrNull()
        if (fText != null) {
            val (add, skip) = runCatching { FuelStore.mergeFromJson(JSONObject(fText)) }.getOrDefault(0 to 0)
            sb.append("；加油新增 $add 条，跳过重复 $skip 条")
        } else sb.append("；加油云端暂无备份")
        sb.toString()
    }

    /** 本地记录变更后防抖调度一次上传，连续开单/结单只上传一次。 */
    fun scheduleUpload() {
        val cfg = JianguoyunConfig.get()
        if (!cfg.isReady) return
        synchronized(this) {
            pendingJob?.cancel()
            pendingJob = scope.launch {
                delay(DEBOUNCE_MS)
                uploadIfChanged()
                uploadFuelIfChanged()
            }
        }
    }

    /** 比对记录指纹，只有真正变化才 PUT 上传。 */
    fun uploadIfChanged(force: Boolean = false, showToast: Boolean = true) {
        uploadChanged(
            remotePath = null,
            json = ChargeStore.exportJson().toString(),
            hashKey = KEY_HASH, atKey = KEY_LAST_AT,
            label = "自动备份充电记录", step = "上传充电记录备份",
            eventText = "自动上传备份成功（记录有改动）",
            force = force, showToast = showToast
        )
    }

    /** 加油记录独立指纹与独立备份文件，不影响 charges.json。 */
    fun uploadFuelIfChanged(force: Boolean = false, showToast: Boolean = true) {
        uploadChanged(
            remotePath = fuelPathOf(JianguoyunConfig.get()),
            json = FuelStore.exportJson().toString(),
            hashKey = KEY_FUEL_HASH, atKey = KEY_FUEL_LAST_AT,
            label = "自动备份加油记录", step = "上传加油记录备份",
            eventText = "自动上传加油备份成功（记录有改动）",
            force = force, showToast = showToast
        )
    }

    private fun uploadChanged(
        remotePath: String?, json: String, hashKey: String, atKey: String,
        label: String, step: String, eventText: String,
        force: Boolean, showToast: Boolean
    ) {
        val cfg = JianguoyunConfig.get()
        if (!cfg.isReady) return
        val listener = netListener
        var netId = 0
        try {
            val msg = synchronized(syncLock) {
                val hash = fingerprint(json)
                if (!force && hash == CredentialManager.get(hashKey, "")) {
                    null
                } else {
                    if (showToast) {
                        netId = listener?.begin(label) ?: 0
                        listener?.step(netId, step)
                    }
                    try {
                        val ret = JianguoyunSync.upload(cfg, json, remotePath)
                        CredentialManager.put(hashKey, hash)
                        CredentialManager.put(atKey, System.currentTimeMillis().toString())
                        JianguoyunConfig.setLastSync("自动备份 · ${ChargeStore.fmt("MM-dd HH:mm").format(java.util.Date())}")
                        ret
                    } finally {
                        listener?.end(netId)
                        netId = 0
                    }
                }
            } ?: return
            ChargeStore.addEvent("backup", eventText)
            AppLog.add("[坚果云] $msg")
            if (showToast) listener?.result("上传成功", "", true, true)
        } catch (t: Throwable) {
            if (netId != 0) listener?.end(netId)
            val err = "${t.message ?: t.javaClass.simpleName}"
            ChargeStore.addEvent("backup", "自动上传备份失败：$err")
            AppLog.add("[坚果云] 自动上传失败：$err")
            if (showToast) listener?.result("自动备份失败", err, false, true)
        }
    }

    /** 手动点「上传备份」成功后登记指纹，避免随后重复自动上传。 */
    fun markUploaded(json: String) {
        CredentialManager.put(KEY_HASH, fingerprint(json))
        CredentialManager.put(KEY_LAST_AT, System.currentTimeMillis().toString())
    }

    fun markFuelUploaded(json: String) {
        CredentialManager.put(KEY_FUEL_HASH, fingerprint(json))
        CredentialManager.put(KEY_FUEL_LAST_AT, System.currentTimeMillis().toString())
    }

    /** 用 records 内容（不含导出时间）做指纹，内容不变则不重复上传。 */
    private fun fingerprint(json: String): String {
        val records = runCatching { JSONObject(json).optJSONArray("records")?.toString() }
            .getOrNull() ?: json
        val bytes = MessageDigest.getInstance("SHA-256").digest(records.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }
}
