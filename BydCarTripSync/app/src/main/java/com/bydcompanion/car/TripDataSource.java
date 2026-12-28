package com.bydcompanion.car;

import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 只读车机 BMS 落盘的 energydata 数据库。
 *
 * 路径与扫描口径严格对齐 MAXTRIQ-1.0.0 的 EnergyTripSource：
 *  1) 主目录 /storage/emulated/0/energydata（优先最新 .db/.sqlite）
 *  2) DBSCAN /storage/emulated/0（2500ms / 400 条目，跳过隐藏与 11 个媒体/系统目录）
 *  3) /storage/emulated/0/Android/data 下 4 个比亚迪包名（深度 2 / 200 条目）
 *  4) 主表 EnergyConsumption：start_timestamp/end_timestamp/duration/trip/electricity/fuel/is_deleted
 *
 * 先把 db 连同 -wal/-shm 复制到私有目录再只读打开副本，
 * 既不占用/改动车机原库，也能读到 WAL 里的最新行程。
 *
 * 诊断严格区分「目录不存在」「权限未授予」「存在但不可列出」，
 * 并保留 SAF 手动选库作为兜底。
 */
public final class TripDataSource {

    public static class Result {
        public final List<TripRecord> trips = new ArrayList<>();
        public final StringBuilder diag = new StringBuilder();
        public String dbPath = "";
        public boolean permissionGranted = false;
    }

    private static final String PRIMARY_DIR = "/storage/emulated/0/energydata";
    private static final String ANDROID_DATA = "/storage/emulated/0/Android/data";

    /** MAXTRIQ <clinit> 候选文件名。 */
    private static final String[] DB_NAMES = {
            "EC_database.db", "energydata.db", "energy.db",
            "EnergyConsumption.db", "energydata_snapshot.db"
    };

    /** MAXTRIQ <clinit> 跳过的 11 个目录。 */
    private static final Set<String> SKIP_DIRS = new HashSet<>(Arrays.asList(
            "android", "dcim", "movies", "music", "pictures",
            "podcasts", "ringtones", "alarms", "notifications",
            "lost.dir", ".thumbnails"
    ));

    /** MAXTRIQ <clinit> 监听的 4 个比亚迪车机包名。 */
    private static final String[] WATCHED_PACKAGES = {
            "com.byd.smarttravel", "com.byd.mediacenter",
            "com.byd.automap", "com.byd.naviauto"
    };

    private static final long SCAN_BUDGET_MS = 2500L;
    private static final int MAX_ENTRIES = 400;
    private static final int MAX_DEPTH = 6;
    private static final int DIG_MAX_DEPTH = 2;
    private static final int DIG_MAX_ENTRIES = 200;
    private static final long MAX_DB_BYTES = 40L * 1024 * 1024;

    private TripDataSource() {}

    public static boolean hasStoragePermission(Context ctx) {
        try {
            if (Build.VERSION.SDK_INT >= 30) return Environment.isExternalStorageManager();
            return PackageManager.PERMISSION_GRANTED == ctx.checkCallingOrSelfPermission(
                    android.Manifest.permission.READ_EXTERNAL_STORAGE);
        } catch (Exception e) {
            return false;
        }
    }

    public static Result scan(Context ctx) {
        Result r = new Result();
        r.permissionGranted = hasStoragePermission(ctx);
        r.diag.append("文件访问权限: ").append(r.permissionGranted ? "已授予" : "未授予").append('\n');
        File priv = new File(ctx.getFilesDir(), "tripdb");
        if (!priv.exists()) priv.mkdirs();

        List<File> candidates = findCandidates(r);
        if (candidates.isEmpty()) {
            r.diag.append("未找到候选数据库。\n")
                  .append(r.permissionGranted
                          ? "该车型可能未导出 energydata 目录，或数据库位于受限应用私有目录；可用「手动选库」指定 .db 文件。\n"
                          : "请先点「文件访问权限」开启「所有文件访问」，再重试。\n");
            return r;
        }
        r.diag.append("候选数据库 ").append(candidates.size()).append(" 个\n");
        for (File f : candidates) {
            r.diag.append("候选: ").append(f.getAbsolutePath())
                  .append(" (").append(f.length() / 1024).append("KB)\n");
        }
        int idx = 0;
        for (File f : candidates) {
            if (f.length() > MAX_DB_BYTES) {
                r.diag.append("  超过 40MB，跳过\n");
                continue;
            }
            File copy = copyToPrivate(f, priv, "cand" + idx + ".db");
            idx++;
            if (copy == null) {
                r.diag.append("  复制失败（可能权限未生效），跳过\n");
                continue;
            }
            List<TripRecord> trips = readTrips(copy, r.diag);
            if (!trips.isEmpty()) {
                r.trips.addAll(trips);
                r.dbPath = f.getAbsolutePath();
                return r;
            }
            r.diag.append("  未读出行程，继续下一个\n");
        }
        return r;
    }

    /** 用户通过系统文件选择器指定的 .db（绕开公共存储权限问题）。 */
    public static Result fromUri(Context ctx, Uri uri) {
        Result r = new Result();
        r.permissionGranted = hasStoragePermission(ctx);
        File priv = new File(ctx.getFilesDir(), "tripdb");
        if (!priv.exists()) priv.mkdirs();
        File dst = new File(priv, "picked.db");
        if (!copyUri(ctx, uri, dst)) {
            r.diag.append("无法读取所选文件，请确认文件可访问。\n");
            return r;
        }
        r.diag.append("手动选库: ").append(uri.toString()).append('\n');
        r.dbPath = uri.toString();
        r.trips.addAll(readTrips(dst, r.diag));
        return r;
    }

    private static boolean isDbFile(String name) {
        if (name == null || name.startsWith(".")) return false;
        String s = name.toLowerCase(Locale.ROOT);
        return s.endsWith(".db") || s.endsWith(".sqlite") || s.endsWith(".sqlite3");
    }

    private static boolean isKnownDbName(String name) {
        if (name == null) return false;
        for (String n : DB_NAMES) if (n.equalsIgnoreCase(name)) return true;
        return false;
    }

    private static List<File> findCandidates(Result r) {
        List<File> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        long deadline = System.currentTimeMillis() + SCAN_BUDGET_MS;

        // 1) MAXTRIQ 主目录：/storage/emulated/0/energydata
        File energy = new File(PRIMARY_DIR);
        if (!energy.exists()) {
            r.diag.append("目录不存在: ").append(PRIMARY_DIR).append('\n');
        } else {
            File[] ef = energy.isDirectory() ? energy.listFiles() : null;
            if (ef == null) {
                r.diag.append("目录不可读: ").append(PRIMARY_DIR).append('\n');
            } else {
                r.diag.append("目录可访问: ").append(PRIMARY_DIR).append('\n');
                for (File f : ef) {
                    if (f.isFile() && isDbFile(f.getName())) addUnique(f, out, seen);
                }
            }
        }

        if (!r.permissionGranted) {
            r.diag.append("未授予「所有文件访问」，公共存储可能仅返回空列表。\n");
        }

        // 2) DBSCAN：递归 /storage/emulated/0
        File root = new File("/storage/emulated/0");
        int[] entries = new int[]{0};
        if (!root.exists()) {
            r.diag.append("公共存储根目录不存在: ").append(root.getAbsolutePath()).append('\n');
        } else {
            walk(root, 0, deadline, out, seen, entries);
            r.diag.append("DBSCAN 条目 ").append(entries[0]).append('\n');
        }

        // 3) Android/data 下 4 个比亚迪包名
        File androidData = new File(ANDROID_DATA);
        if (!androidData.exists()) {
            r.diag.append("Android/data 不存在\n");
        } else if (androidData.listFiles() == null) {
            r.diag.append("Android/data 不可读（分区存储屏蔽或 ROM 限制）\n");
        } else {
            int watchedFound = 0;
            for (String pkg : WATCHED_PACKAGES) {
                File pkgDir = new File(androidData, pkg);
                if (!pkgDir.exists()) {
                    r.diag.append("Android/data/").append(pkg).append(" 不存在\n");
                    continue;
                }
                int[] digEntries = new int[]{0};
                dig(pkgDir, 0, DIG_MAX_DEPTH, DIG_MAX_ENTRIES, out, seen, digEntries);
                watchedFound += digEntries[0];
                r.diag.append("Android/data/").append(pkg).append(" 扫描 ").append(digEntries[0]).append(" 条目\n");
            }
            r.diag.append("Android/data 共扫描 ").append(watchedFound).append(" 条目\n");
        }

        // 已知文件名优先，其余按修改时间由新到旧
        out.sort((a, b) -> {
            boolean ka = isKnownDbName(a.getName()), kb = isKnownDbName(b.getName());
            if (ka != kb) return ka ? -1 : 1;
            return Long.compare(b.lastModified(), a.lastModified());
        });
        return out;
    }

    private static boolean addUnique(File f, List<File> out, Set<String> seen) {
        try {
            if (seen.add(f.getCanonicalPath())) { out.add(f); return true; }
        } catch (Exception ignored) {
            if (seen.add(f.getAbsolutePath())) { out.add(f); return true; }
        }
        return false;
    }

    private static void walk(File dir, int depth, long deadline,
                             List<File> out, Set<String> seen, int[] entries) {
        if (depth > MAX_DEPTH || entries[0] >= MAX_ENTRIES) return;
        if (System.currentTimeMillis() > deadline) return;
        if (!dir.isDirectory()) return;
        String name = dir.getName();
        if (name.startsWith(".") || SKIP_DIRS.contains(name.toLowerCase(Locale.ROOT))) return;
        File[] files;
        try {
            files = dir.listFiles();
        } catch (Exception e) {
            return;
        }
        if (files == null) return;
        for (File f : files) {
            if (entries[0] >= MAX_ENTRIES || System.currentTimeMillis() > deadline) return;
            entries[0]++;
            String n = f.getName();
            if (n.startsWith(".")) continue;
            if (f.isDirectory()) {
                walk(f, depth + 1, deadline, out, seen, entries);
            } else if (f.isFile() && isDbFile(n)) {
                addUnique(f, out, seen);
            }
        }
    }

    private static void dig(File dir, int depth, int maxDepth, int maxEntries,
                            List<File> out, Set<String> seen, int[] entries) {
        if (depth > maxDepth || entries[0] >= maxEntries) return;
        if (!dir.isDirectory()) return;
        File[] files;
        try {
            files = dir.listFiles();
        } catch (Exception e) {
            return;
        }
        if (files == null) return;
        for (File f : files) {
            if (entries[0] >= maxEntries) return;
            entries[0]++;
            String n = f.getName();
            if (n.startsWith(".")) continue;
            if (f.isDirectory()) {
                dig(f, depth + 1, maxDepth, maxEntries, out, seen, entries);
            } else if (f.isFile() && isDbFile(n)) {
                addUnique(f, out, seen);
            }
        }
    }

    private static File copyToPrivate(File src, File dir, String name) {
        File dst = new File(dir, name);
        if (!copyFile(src, dst)) return null;
        copyIfExists(new File(src.getAbsolutePath() + "-wal"),
                     new File(dst.getAbsolutePath() + "-wal"));
        copyIfExists(new File(src.getAbsolutePath() + "-shm"),
                     new File(dst.getAbsolutePath() + "-shm"));
        return dst;
    }

    private static boolean copyUri(Context ctx, Uri uri, File dst) {
        try (InputStream in = ctx.getContentResolver().openInputStream(uri);
             OutputStream os = new FileOutputStream(dst)) {
            if (in == null) return false;
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean copyFile(File src, File dst) {
        try (InputStream in = new FileInputStream(src);
             OutputStream os = new FileOutputStream(dst)) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static void copyIfExists(File src, File dst) {
        if (src.exists()) copyFile(src, dst);
    }

    private static List<TripRecord> readTrips(File dbFile, StringBuilder diag) {
        List<TripRecord> result = new ArrayList<>();
        SQLiteDatabase db = null;
        try {
            db = SQLiteDatabase.openDatabase(dbFile.getAbsolutePath(), null,
                    SQLiteDatabase.OPEN_READONLY);

            List<String> tables = new ArrayList<>();
            try (Cursor c = db.rawQuery("SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%' ORDER BY name", null)) {
                while (c.moveToNext()) {
                    String t = c.getString(0);
                    if (t != null) tables.add(t);
                }
            }
            diag.append("  表(").append(tables.size()).append("): ").append(tables).append('\n');

            // 严格按 MAXTRIQ 优先 EnergyConsumption，找不到再退回兼容匹配
            String best = null;
            for (String t : tables) if ("EnergyConsumption".equalsIgnoreCase(t)) { best = t; break; }
            if (best == null) {
                for (String t : tables) {
                    String tl = t.toLowerCase(Locale.ROOT);
                    if (tl.contains("energyconsumption") || tl.contains("trip") || tl.contains("行程")) {
                        best = t;
                        break;
                    }
                }
            }
            if (best == null && !tables.isEmpty()) best = tables.get(0);
            if (best == null) {
                diag.append("  无表\n");
                return result;
            }
            diag.append("  选中表: ").append(best).append('\n');

            List<String> cols = new ArrayList<>();
            try (Cursor ci = db.rawQuery("PRAGMA table_info(" + best + ")", null)) {
                while (ci.moveToNext()) {
                    String cn = ci.getString(ci.getColumnIndex("name"));
                    if (cn != null) cols.add(cn);
                }
            }
            diag.append("  列(").append(cols.size()).append("): ").append(cols).append('\n');

            String cStart = exactOrFind(cols, "start_timestamp", "start_ts", "start_time", "begin_ts", "starttime");
            String cEnd   = exactOrFind(cols, "end_timestamp", "end_ts", "end_time", "finish_ts", "endtime");
            String cDur   = exactOrFind(cols, "duration", "duration_sec", "elapsed");
            String cDist  = exactOrFind(cols, "trip", "distance_km", "distance", "mileage", "km");
            String cElec  = exactOrFind(cols, "electricity", "energy_kwh", "energy", "kwh", "elec");
            String cFuel  = exactOrFind(cols, "fuel", "fuel_l", "oil");
            String cDel   = exactOrFind(cols, "is_deleted", "deleted");
            diag.append("  映射: start=").append(cStart).append(" end=").append(cEnd)
                 .append(" dist=").append(cDist).append(" kwh=").append(cElec)
                 .append(" fuel=").append(cFuel).append('\n');

            if (cStart == null) {
                diag.append("  表缺少 start_timestamp 列，跳过该表\n");
                return result;
            }

            try (Cursor cd = db.rawQuery("SELECT * FROM " + best + " ORDER BY " + cStart + " DESC LIMIT 5000", null)) {
                int idxStart = safeIdx(cd, cStart), idxEnd = safeIdx(cd, cEnd), idxDur = safeIdx(cd, cDur);
                int idxDist = safeIdx(cd, cDist), idxElec = safeIdx(cd, cElec), idxFuel = safeIdx(cd, cFuel);
                int idxDel = safeIdx(cd, cDel);

                while (cd.moveToNext()) {
                    if (idxDel >= 0 && cd.getInt(idxDel) == 1) continue;
                    TripRecord t = new TripRecord();
                    t.startMs = normTs(cd, idxStart);
                    t.endMs = normTs(cd, idxEnd);
                    if ((t.startMs <= 0 || t.endMs <= 0) && idxDur >= 0) {
                        double dur = getDouble(cd, idxDur);
                        if (t.startMs > 0 && dur > 0) {
                            long durMs = (dur > 1e11) ? (long) dur : (long) (dur * 1000);
                            t.endMs = t.startMs + durMs;
                        }
                    }
                    if (t.startMs <= 0) continue;
                    t.km = getDouble(cd, idxDist);
                    t.kwh = getDouble(cd, idxElec);
                    t.fuelL = getDouble(cd, idxFuel);
                    result.add(t);
                }
            }
            diag.append("  读出 ").append(result.size()).append(" 条行程\n");
        } catch (Exception e) {
            diag.append("  打开/读取失败: ").append(e.getMessage()).append('\n');
        } finally {
            if (db != null) try { db.close(); } catch (Exception ignored) {}
        }
        return result;
    }

    private static String exactOrFind(List<String> cols, String... candidates) {
        for (String cand : candidates) {
            for (String c : cols) if (c.equalsIgnoreCase(cand)) return c;
        }
        for (String cand : candidates) {
            for (String c : cols) if (c.toLowerCase(Locale.ROOT).contains(cand.toLowerCase(Locale.ROOT))) return c;
        }
        return null;
    }

    private static int safeIdx(Cursor c, String col) {
        return col == null ? -1 : c.getColumnIndex(col);
    }

    private static double getDouble(Cursor c, int idx) {
        if (idx < 0 || idx >= c.getColumnCount() || c.isNull(idx)) return Double.NaN;
        try {
            String s = c.getString(idx);
            if (s == null || s.trim().isEmpty()) return Double.NaN;
            return Double.parseDouble(s);
        } catch (Exception e) {
            return Double.NaN;
        }
    }

    private static long normTs(Cursor c, int idx) {
        if (idx < 0 || idx >= c.getColumnCount() || c.isNull(idx)) return 0;
        double v = getDouble(c, idx);
        if (Double.isNaN(v) || v <= 0) return 0;
        return (v < 1e11) ? (long) (v * 1000) : (long) v;
    }
}
