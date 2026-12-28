package com.bydcompanion.car;

import android.content.Context;
import android.content.SharedPreferences;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** 开机自启与比对结果记录（本地 SharedPreferences，供自检查看）。 */
public final class AutostartState {
    private static final String PREF = "car_boot_state";

    private AutostartState() {}

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    public static void recordBoot(Context c, String action, boolean real) {
        sp(c).edit()
                .putInt("hits", sp(c).getInt("hits", 0) + 1)
                .putInt("hits_real", sp(c).getInt("hits_real", 0) + (real ? 1 : 0))
                .putString("last_action", action)
                .putLong("last_at", System.currentTimeMillis())
                .apply();
    }

    public static void recordSync(Context c, String result, int count) {
        sp(c).edit()
                .putString("sync_result", result)
                .putInt("sync_count", count)
                .putLong("sync_at", System.currentTimeMillis())
                .apply();
    }

    public static void recordLastRun(Context c, long ts) {
        sp(c).edit().putLong("last_run_at", ts).apply();
    }

    public static long getLastRun(Context c) {
        return sp(c).getLong("last_run_at", 0L);
    }

    public static int getHits(Context c) { return sp(c).getInt("hits", 0); }
    public static int getHitsReal(Context c) { return sp(c).getInt("hits_real", 0); }
    public static String getLastAction(Context c) { return sp(c).getString("last_action", ""); }
    public static long getLastAt(Context c) { return sp(c).getLong("last_at", 0L); }
    public static String getSyncResult(Context c) { return sp(c).getString("sync_result", ""); }
    public static int getSyncCount(Context c) { return sp(c).getInt("sync_count", -1); }
    public static long getSyncAt(Context c) { return sp(c).getLong("sync_at", 0L); }

    public static String fmt(long ts) {
        if (ts <= 0) return "从未";
        return new SimpleDateFormat("MM-dd HH:mm:ss", Locale.CHINA).format(new Date(ts));
    }
}
