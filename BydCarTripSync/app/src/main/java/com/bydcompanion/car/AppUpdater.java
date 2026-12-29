package com.bydcompanion.car;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 「关于」页在线更新：查询 GitHub 最新 Release，下载 APK 并调起系统安装。
 * 逻辑对齐 LX-N-MUSIC-PLUS 的 appUpdater：gh-proxy 优先、直连兜底，
 * 语义版本比较，「忽略此版本」记忆，下载进度与取消。
 */
public final class AppUpdater {
    private static final String TAG = "AppUpdater";
    public static final String REPO_URL = "https://github.com/kudian520/byd-companion";
    private static final String REPO_API = "https://api.github.com/repos/kudian520/byd-companion/releases/latest";
    private static final String PROXY_PREFIX = "https://gh-proxy.com/";
    private static final String PREF_NAME = "app_update";
    private static final String KEY_IGNORED_TAG = "ignored_tag";
    private static final String APK_NAME = "byd_car_trip_sync_update.apk";
    private static final Pattern VERSION_PATTERN = Pattern.compile("(\\d+(?:\\.\\d+)+)");

    public static final class Release {
        public final String tag;
        public final String version;
        public final String body;
        public final String downloadUrl;
        public final String assetName;
        public final long size;

        Release(String tag, String version, String body, String downloadUrl, String assetName, long size) {
            this.tag = tag;
            this.version = version;
            this.body = body;
            this.downloadUrl = downloadUrl;
            this.assetName = assetName;
            this.size = size;
        }
    }

    public interface ProgressListener {
        void onProgress(long current, long total);
    }

    private AppUpdater() {}

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
    }

    public static boolean isIgnored(Context ctx, String tag) {
        return tag != null && tag.equals(prefs(ctx).getString(KEY_IGNORED_TAG, ""));
    }

    public static void markIgnored(Context ctx, String tag) {
        prefs(ctx).edit().putString(KEY_IGNORED_TAG, tag == null ? "" : tag).apply();
    }

    public static String currentVersion(Context ctx) {
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            return pi.versionName == null ? "" : pi.versionName;
        } catch (Throwable t) {
            return "";
        }
    }

    public static List<Integer> parseVersion(String v) {
        if (v == null) return null;
        Matcher m = VERSION_PATTERN.matcher(v);
        if (!m.find()) return null;
        String[] parts = m.group(1).split("\\.");
        List<Integer> out = new ArrayList<>();
        for (String p : parts) {
            try {
                out.add(Integer.parseInt(p));
            } catch (NumberFormatException ignored) {
                out.add(0);
            }
        }
        return out;
    }

    public static int compareVersion(List<Integer> a, List<Integer> b) {
        if (a == null || b == null) return 0;
        int len = Math.max(a.size(), b.size());
        for (int i = 0; i < len; i++) {
            int x = i < a.size() ? a.get(i) : 0;
            int y = i < b.size() ? b.get(i) : 0;
            if (x != y) return x > y ? 1 : -1;
        }
        return 0;
    }

    private static JSONObject fetchReleaseJson(String url, int timeoutMs) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setRequestMethod("GET");
        conn.setConnectTimeout(timeoutMs);
        conn.setReadTimeout(timeoutMs);
        conn.setRequestProperty("Accept", "application/vnd.github+json");
        conn.setRequestProperty("User-Agent", "BydCompanion-Updater");
        try {
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                throw new Exception("查询失败 (" + code + ")");
            }
            InputStream in = conn.getInputStream();
            try {
                return new JSONObject(readAll(in));
            } finally {
                in.close();
            }
        } finally {
            conn.disconnect();
        }
    }

    private static String readAll(InputStream in) throws Exception {
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
        return new String(bos.toByteArray(), java.nio.charset.StandardCharsets.UTF_8);
    }

    /** 返回是否有新版本；无 Release 或网络异常时抛异常，由界面提示。 */
    public static Release check(Context ctx, boolean respectIgnored) throws Exception {
        JSONObject info;
        try {
            info = fetchReleaseJson(PROXY_PREFIX + REPO_API, 10000);
        } catch (Exception e) {
            Log.w(TAG, "proxy api failed, fallback direct: " + e.getMessage());
            info = fetchReleaseJson(REPO_API, 20000);
        }
        String tag = info.optString("tag_name", "").trim();
        if (tag.isEmpty()) throw new Exception("返回数据异常");

        JSONArray assets = info.optJSONArray("assets");
        JSONObject picked = null;
        if (assets != null) {
            List<JSONObject> apks = new ArrayList<>();
            for (int i = 0; i < assets.length(); i++) {
                JSONObject a = assets.optJSONObject(i);
                if (a == null) continue;
                String name = a.optString("name", "");
                if (name.toLowerCase(java.util.Locale.ROOT).endsWith(".apk")
                        && !a.optString("browser_download_url", "").isEmpty()) {
                    apks.add(a);
                }
            }
            for (JSONObject a : apks) {
                String n = a.optString("name", "").toLowerCase(java.util.Locale.ROOT);
                if (n.contains("cartripsync") || n.contains("car_trip_sync")) {
                    picked = a;
                    break;
                }
            }
            if (picked == null && !apks.isEmpty()) picked = apks.get(0);
        }
        if (picked == null) throw new Exception("最新版本未提供 APK 安装包");

        List<Integer> tagParsed = parseVersion(tag);
        String assetName = picked.optString("name", "update.apk");
        List<Integer> assetParsed = parseVersion(assetName);
        List<Integer> curParsed = parseVersion(currentVersion(ctx));
        // 两端共用同一 Release，优先按所选 APK 文件名中的版本比对，避免版本刻度不同导致误报
        boolean hasUpdate;
        if (assetParsed != null && curParsed != null) {
            hasUpdate = compareVersion(assetParsed, curParsed) > 0;
        } else if (tagParsed != null && curParsed != null) {
            hasUpdate = compareVersion(tagParsed, curParsed) > 0;
        } else {
            hasUpdate = !isIgnored(ctx, tag);
        }
        if (hasUpdate && respectIgnored && isIgnored(ctx, tag)) hasUpdate = false;
        if (!hasUpdate) return null;

        String shownVersion = tag;
        if (assetParsed != null) {
            StringBuilder sb = new StringBuilder("v");
            for (int i = 0; i < assetParsed.size(); i++) {
                if (i > 0) sb.append('.');
                sb.append(assetParsed.get(i));
            }
            shownVersion = sb.toString();
        }
        shownVersion = "车机端 " + shownVersion;
        return new Release(
                tag,
                shownVersion,
                info.optString("body", ""),
                picked.optString("browser_download_url", ""),
                picked.optString("name", "update.apk"),
                picked.optLong("size", 0L)
        );
    }

    public static File apkFile(Context ctx) {
        return new File(ctx.getCacheDir(), APK_NAME);
    }

    private static void downloadTo(String url, File target, ProgressListener listener,
                                   AtomicBoolean canceled, int timeoutMs) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setRequestMethod("GET");
        conn.setConnectTimeout(timeoutMs);
        conn.setReadTimeout(timeoutMs);
        conn.setInstanceFollowRedirects(true);
        conn.setRequestProperty("User-Agent", "BydCompanion-Updater");
        try {
            int code = conn.getResponseCode();
            if (code != 200 && code != 206) {
                throw new Exception("下载失败 (" + code + ")");
            }
            long total = conn.getContentLengthLong();
            if (total <= 0 && conn.getHeaderField("Content-Length") != null) {
                try {
                    total = Long.parseLong(conn.getHeaderField("Content-Length"));
                } catch (NumberFormatException ignored) {
                    total = 0;
                }
            }
            InputStream in = conn.getInputStream();
            FileOutputStream out = new FileOutputStream(target);
            try {
                byte[] buf = new byte[16384];
                long current = 0;
                long lastTick = 0;
                int n;
                while ((n = in.read(buf)) > 0) {
                    if (canceled != null && canceled.get()) throw new InterruptedException("canceled");
                    out.write(buf, 0, n);
                    current += n;
                    long now = System.currentTimeMillis();
                    if (listener != null && now - lastTick >= 250) {
                        lastTick = now;
                        listener.onProgress(current, total);
                    }
                }
                out.flush();
                if (listener != null) listener.onProgress(current, total > 0 ? total : current);
            } finally {
                out.close();
                in.close();
            }
        } finally {
            conn.disconnect();
        }
    }

    /** 下载安装包：gh-proxy 优先、直连兜底；取消时删除临时文件。 */
    public static File download(Context ctx, Release release, ProgressListener listener,
                                AtomicBoolean canceled) throws Exception {
        File finalFile = apkFile(ctx);
        File part = new File(ctx.getCacheDir(), APK_NAME + ".part");
        if (finalFile.exists() && !finalFile.delete()) finalFile.delete();
        if (part.exists()) part.delete();
        try {
            try {
                downloadTo(PROXY_PREFIX + release.downloadUrl, part, listener, canceled, 20000);
            } catch (Exception e) {
                if (canceled != null && canceled.get()) throw e;
                Log.w(TAG, "proxy download failed, fallback direct: " + e.getMessage());
                if (part.exists()) part.delete();
                downloadTo(release.downloadUrl, part, listener, canceled, 30000);
            }
            if (!part.renameTo(finalFile)) {
                if (finalFile.exists()) finalFile.delete();
                if (!part.renameTo(finalFile)) throw new Exception("安装包保存失败");
            }
            return finalFile;
        } catch (Exception e) {
            if (part.exists()) part.delete();
            throw e;
        }
    }

    /** Android 8+ 是否仍需要开启「安装未知应用」授权。 */
    public static boolean needsInstallPermission(Context ctx) {
        return Build.VERSION.SDK_INT >= 26 && !ctx.getPackageManager().canRequestPackageInstalls();
    }

    /** 打开系统「安装未知应用」授权页，仅作系统安装被拦截时的兜底。 */
    public static void openInstallPermissionSettings(Context ctx) {
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                ctx.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + ctx.getPackageName()))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                return;
            }
        } catch (Throwable ignored) {
        }
        try {
            ctx.startActivity(new Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Throwable ignored) {
        }
    }

    /** 直接调用系统安装界面；不预先拦截权限，由系统安装器自行处理授权。 */
    public static boolean install(Context ctx, File apk) {
        if (!apk.isFile()) return false;
        Uri uri = UpdateProvider.uriFor(ctx, apk);
        Intent intent = new Intent(Intent.ACTION_INSTALL_PACKAGE);
        intent.setData(uri);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        intent.putExtra(Intent.EXTRA_INSTALLER_PACKAGE_NAME, ctx.getPackageName());
        try {
            ctx.startActivity(intent);
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "install launch failed: " + t.getMessage());
            return false;
        }
    }
}
