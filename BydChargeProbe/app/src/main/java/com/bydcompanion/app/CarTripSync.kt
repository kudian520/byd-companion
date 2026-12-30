package com.bydcompanion.app

import android.content.Context

/**
 * 车机行程同步：只从坚果云下载 BydCompanion/car_trips.json，整份替换 CarTripStore 缓存。
 *
 * 车机是历史行程的唯一生产者，手机仅下载查看，不回传、不与充电记录互相影响。
 */
object CarTripSync {

    const val CAR_TRIPS_PATH = JianguoyunConfig.DEFAULT_TRIPS_PATH

    data class Outcome(val message: String, val count: Int, val ok: Boolean)

    fun run(ctx: Context): Outcome {
        val cfg = JianguoyunConfig.get()
        if (!cfg.isReady) {
            return Outcome("尚未配置坚果云，配置后可下载车机行程", 0, false)
        }
        val tripsPath = cfg.tripsPath.trim().ifEmpty { CAR_TRIPS_PATH }
        val cloudText = runCatching { JianguoyunSync.download(cfg, tripsPath) }.getOrNull()
        if (cloudText == null) {
            return Outcome("云端暂无车机行程备份（$tripsPath），或本次下载失败", 0, false)
        }
        val n = CarTripStore.replace(cloudText)
        if (n > 0) runCatching { FuelStore.recalcUsedLiters() }
        return Outcome("已从坚果云载入 $n 条车机行程", n, true)
    }

    private var lastRunAt = 0L
    fun shouldAutoRun(): Boolean = System.currentTimeMillis() - lastRunAt > 30_000L
    fun markRun() { lastRunAt = System.currentTimeMillis() }
}
