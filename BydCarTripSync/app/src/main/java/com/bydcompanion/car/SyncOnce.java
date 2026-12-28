package com.bydcompanion.car;

import android.content.Context;

import java.util.List;

/**
 * 一次「只读 BMS 库 → 规范化 → 与坚果云指纹比对 → 有差异才上传」。
 *
 * 开机自启调用一次；BroadcastReceiver 兜底与 Activity 拉起可能同时发生，
 * 用 20 秒幂等窗口确保只真正执行一次，无常驻服务、无轮询、无闹钟。
 */
public final class SyncOnce {
    private static final Object LOCK = new Object();
    private static long lastRunMs = 0L;
    private static final long IDEMPOTENT_MS = 20_000L;

    public static class Outcome {
        public final boolean uploaded;
        public final boolean skipped;
        public final String message;
        public final int count;
        public final String diag;

        public Outcome(boolean uploaded, boolean skipped, String message, int count, String diag) {
            this.uploaded = uploaded;
            this.skipped = skipped;
            this.message = message;
            this.count = count;
            this.diag = diag;
        }
    }

    private SyncOnce() {}

    public static Outcome run(Context ctx, boolean fromBoot) {
        synchronized (LOCK) {
            Context app = ctx.getApplicationContext();
            long now = System.currentTimeMillis();
            if (fromBoot && (now - lastRunMs < IDEMPOTENT_MS
                    || now - AutostartState.getLastRun(app) < IDEMPOTENT_MS)) {
                return new Outcome(false, true, "本次开机已比对过，跳过重复执行", -1, "");
            }
            lastRunMs = now;
            AutostartState.recordLastRun(app, now);

            TripDataSource.Result r = TripDataSource.scan(app);
            List<TripRecord> trips = r.trips;
            String diag = r.diag.toString();
            if (trips.isEmpty()) {
                String msg = "未读到行程，未上传（避免覆盖云端）";
                AutostartState.recordSync(app, msg, 0);
                return new Outcome(false, false, msg, 0, diag);
            }

            String localJson = TripRecord.toCanonicalJson(trips);
            WebDavSync.Config cfg = WebDavSync.load(app);
            String msg;
            boolean uploaded = false;
            if (!cfg.isReady()) {
                msg = "读到 " + trips.size() + " 条行程；尚未配置坚果云，未上传";
            } else {
                try {
                    WebDavSync.Outcome o = WebDavSync.compareAndUpload(cfg, localJson);
                    uploaded = o.uploaded;
                    msg = "读到 " + trips.size() + " 条 · " + o.message;
                } catch (Exception e) {
                    msg = "读到 " + trips.size() + " 条 · 坚果云失败：" + e.getMessage();
                }
            }
            AutostartState.recordSync(app, msg, trips.size());
            return new Outcome(uploaded, false, msg, trips.size(), diag);
        }
    }
}
