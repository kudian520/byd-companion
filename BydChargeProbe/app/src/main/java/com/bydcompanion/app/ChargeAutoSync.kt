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
 * 充电记录与坚果云的自动对齐：
 *  1. 打开 App 时下载云端 charges.json，与本地按「开始时间+结束时间+起始SOC」去重合并；
 *  2. 本地充电记录只要有增删改/合并新增，自动上传备份；内容指纹未变则不上传。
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
    private const val DEBOUNCE_MS = 900L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    /** 串行化「启动下载合并」「自动上传」「手动覆盖上传」，避免并发互相覆盖。 */
    private val syncLock = Any()
    @Volatile private var appCtx: Context? = null
    @Volatile private var uploading = false
    @Volatile private var rerun = false
    private var pendingJob: Job? = null

    fun init(ctx: Context) {
        appCtx = ctx.applicationContext
        CredentialManager.init(appCtx!!)
        JianguoyunConfig.init(appCtx!!)
        ChargeStore.onChanged = { scheduleUpload() }
    }

    /** 打开 App 或回前台时：先下载合并云端备份，再把本地多出的改动补传上去。 */
    fun syncOnLaunch() {
        val cfg = JianguoyunConfig.get()
        if (!cfg.isReady) return
        val listener = netListener
        val netId = listener?.begin("云端对齐充电记录") ?: 0
        scope.launch {
            var msg = ""
            var ok = true
            try {
                synchronized(syncLock) {
                    val cloudText = runCatching { JianguoyunSync.download(cfg) }.getOrNull()
                    if (cloudText != null) {
                        val (add, skip) = runCatching {
                            ChargeStore.mergeFromJson(JSONObject(cloudText))
                        }.getOrDefault(0 to 0)
                        if (add > 0) {
                            msg = "从坚果云合并新增 $add 条（跳过重复 $skip 条）"
                            ChargeStore.addEvent("backup", "启动对齐：$msg")
                        } else {
                            msg = "云端无新增记录（跳过重复 $skip 条）"
                        }
                    } else {
                        msg = "云端暂无备份或暂不可达，保持本地记录"
                        ChargeStore.addEvent("backup", "启动对齐：$msg")
                    }
                }
                uploadIfChanged(showToast = false)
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

    /** 手动上传：本地全量直接覆盖云端，不下载、不合并。 */
    fun uploadManual(cfg: JianguoyunConfig.Config): String = synchronized(syncLock) {
        synchronized(this) { pendingJob?.cancel() }
        val json = ChargeStore.exportJson().toString()
        val ret = JianguoyunSync.upload(cfg, json)
        markUploaded(json)
        ret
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
            }
        }
    }

    /** 比对记录指纹，只有真正变化才 PUT 上传。 */
    fun uploadIfChanged(force: Boolean = false, showToast: Boolean = true) {
        val cfg = JianguoyunConfig.get()
        if (!cfg.isReady) return
        synchronized(this) {
            if (uploading) {
                rerun = true
                return
            }
            uploading = true
        }
        val listener = netListener
        var netId = 0
        try {
            val msg = synchronized(syncLock) {
                val json = ChargeStore.exportJson().toString()
                val hash = fingerprint(json)
                if (!force && hash == CredentialManager.get(KEY_HASH, "")) {
                    null
                } else {
                    if (showToast) {
                        netId = listener?.begin("自动备份充电记录") ?: 0
                        listener?.step(netId, "上传充电记录备份")
                    }
                    try {
                        val ret = JianguoyunSync.upload(cfg, json)
                        CredentialManager.put(KEY_HASH, hash)
                        CredentialManager.put(KEY_LAST_AT, System.currentTimeMillis().toString())
                        JianguoyunConfig.setLastSync("自动备份 · ${ChargeStore.fmt("MM-dd HH:mm").format(java.util.Date())}")
                        ret
                    } finally {
                        listener?.end(netId)
                        netId = 0
                    }
                }
            } ?: return
            ChargeStore.addEvent("backup", "自动上传备份成功（记录有改动）")
            AppLog.add("[坚果云] $msg")
            if (showToast) listener?.result("上传成功", "", true, true)
        } catch (t: Throwable) {
            if (netId != 0) listener?.end(netId)
            val err = "${t.message ?: t.javaClass.simpleName}"
            ChargeStore.addEvent("backup", "自动上传备份失败：$err")
            AppLog.add("[坚果云] 自动上传失败：$err")
            if (showToast) listener?.result("充电记录备份失败", err, false, true)
        } finally {
            var again = false
            synchronized(this) {
                uploading = false
                again = rerun
                rerun = false
            }
            if (again) uploadIfChanged(showToast = showToast)
        }
    }

    /** 手动点「上传备份」成功后登记指纹，避免随后重复自动上传。 */
    fun markUploaded(json: String) {
        CredentialManager.put(KEY_HASH, fingerprint(json))
        CredentialManager.put(KEY_LAST_AT, System.currentTimeMillis().toString())
    }

    /** 用 records 内容（不含导出时间）做指纹，内容不变则不重复上传。 */
    private fun fingerprint(json: String): String {
        val records = runCatching { JSONObject(json).optJSONArray("records")?.toString() }
            .getOrNull() ?: json
        val bytes = MessageDigest.getInstance("SHA-256").digest(records.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }
}
