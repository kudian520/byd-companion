package com.bydcompanion.car;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

/**
 * 坚果云 WebDAV 客户端（零第三方依赖）+ 指纹比对上传。
 *
 * 口径：本地 EC_database.db 解析出的规范化 JSON 为权威。
 * 云端内容规范化后 SHA-256 与本地一致 → 不动；不一致/云端不存在 → PUT 整份上传。
 */
public final class WebDavSync {
    public static final String DEFAULT_SERVER = "https://dav.jianguoyun.com/dav/";
    public static final String DEFAULT_PATH = "BydCompanion/car_trips.json";

    private static final String PREF = "car_webdav";
    private static final int CONNECT_MS = 10000;
    private static final int READ_MS = 20000;

    public static class Config {
        public String server = DEFAULT_SERVER;
        public String account = "";
        public String password = "";
        public String remotePath = DEFAULT_PATH;

        public boolean isReady() {
            return account.trim().length() > 0 && password.length() > 0;
        }
    }

    public static class Outcome {
        public final boolean uploaded;
        public final String message;
        public final String fingerprint;

        public Outcome(boolean uploaded, String message, String fingerprint) {
            this.uploaded = uploaded;
            this.message = message;
            this.fingerprint = fingerprint;
        }
    }

    public static class WebDavException extends Exception {
        public WebDavException(String m) { super(m); }
    }

    private WebDavSync() {}

    public static Config load(Context ctx) {
        SharedPreferences sp = ctx.getApplicationContext()
                .getSharedPreferences(PREF, Context.MODE_PRIVATE);
        Config c = new Config();
        c.server = sp.getString("server", DEFAULT_SERVER);
        c.account = sp.getString("account", "");
        c.password = sp.getString("password", "");
        c.remotePath = sp.getString("remote_path", DEFAULT_PATH);
        return c;
    }

    public static void save(Context ctx, String server, String account, String password, String path) {
        SharedPreferences sp = ctx.getApplicationContext()
                .getSharedPreferences(PREF, Context.MODE_PRIVATE);
        sp.edit()
                .putString("server", server.trim().isEmpty() ? DEFAULT_SERVER : server.trim())
                .putString("account", account.trim())
                .putString("password", password.trim())
                .putString("remote_path", path.trim().isEmpty() ? DEFAULT_PATH : path.trim())
                .apply();
    }

    private static String enc(String s) throws Exception {
        return URLEncoder.encode(s, "UTF-8").replace("+", "%20");
    }

    private static String baseOf(Config c) {
        String s = c.server == null ? "" : c.server.trim();
        if (s.isEmpty()) s = DEFAULT_SERVER;
        return s.endsWith("/") ? s : s + "/";
    }

    private static String[] segmentsOf(Config c) {
        String s = c.remotePath == null ? "" : c.remotePath.trim();
        if (s.isEmpty()) s = DEFAULT_PATH;
        String[] raw = s.split("/");
        java.util.List<String> out = new java.util.ArrayList<>();
        for (String p : raw) if (p.trim().length() > 0) out.add(p.trim());
        return out.toArray(new String[0]);
    }

    private static String remoteUrl(Config c) throws Exception {
        String[] segs = segmentsOf(c);
        StringBuilder sb = new StringBuilder(baseOf(c));
        for (int i = 0; i < segs.length; i++) {
            if (i > 0) sb.append('/');
            sb.append(enc(segs[i]));
        }
        return sb.toString();
    }

    private static String auth(Config c) {
        String token = c.account.trim() + ":" + c.password;
        return "Basic " + Base64.getEncoder().encodeToString(token.getBytes(StandardCharsets.UTF_8));
    }

    private static HttpURLConnection open(Config c, String url, String method) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(CONNECT_MS);
        conn.setReadTimeout(READ_MS);
        conn.setRequestMethod(method);
        conn.setRequestProperty("Authorization", auth(c));
        conn.setInstanceFollowRedirects(true);
        return conn;
    }

    private static String readAll(InputStream in) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
        return new String(bos.toByteArray(), StandardCharsets.UTF_8);
    }

    private static WebDavException authError(int code) {
        if (code == 401) return new WebDavException("认证失败：请核对坚果云账号与「应用密码」");
        return new WebDavException("无权限：HTTP " + code + "（请确认已开启 WebDAV）");
    }

    /** 下载云端文本；404 返回 null；其它错误抛异常。 */
    public static String download(Config c) throws Exception {
        HttpURLConnection conn = open(c, remoteUrl(c), "GET");
        try {
            int code = conn.getResponseCode();
            if (code == 404) return null;
            if (code == 401 || code == 403) throw authError(code);
            if (code != 200) throw new WebDavException("下载失败：HTTP " + code);
            InputStream in = conn.getInputStream();
            try { return readAll(in); } finally { in.close(); }
        } finally {
            conn.disconnect();
        }
    }

    /** 上传规范化 JSON。只用 PUT，不调 MKCOL（Android HttpURLConnection 方法白名单不含 MKCOL）。 */
    public static void upload(Config c, String json) throws Exception {
        HttpURLConnection conn = open(c, remoteUrl(c), "PUT");
        try {
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
            conn.setFixedLengthStreamingMode(bytes.length);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(bytes);
            }
            int code = conn.getResponseCode();
            if (code == 401 || code == 403) throw authError(code);
            if (code == 404 || code == 409) {
                throw new WebDavException("远端目录不存在：请先在坚果云创建 BydCompanion 目录（HTTP " + code + "）");
            }
            if (code != 200 && code != 201 && code != 204) {
                throw new WebDavException("上传失败：HTTP " + code);
            }
        } finally {
            conn.disconnect();
        }
    }

    /** 与云端比对指纹：一致则不动；不一致/不存在则上传。 */
    public static Outcome compareAndUpload(Config c, String localJson) throws Exception {
        String fp = TripRecord.sha256(localJson);
        String remote = download(c);
        if (remote != null) {
            String canonical = TripRecord.canonicalize(remote);
            if (canonical != null && fp.equals(TripRecord.sha256(canonical))) {
                return new Outcome(false, "云端与本地一致，未上传", fp);
            }
            upload(c, localJson);
            return new Outcome(true, "云端与本地不一致，已覆盖上传", fp);
        }
        upload(c, localJson);
        return new Outcome(true, "云端尚无备份，已上传", fp);
    }

    /** 连通性测试：用 GET 访问目标文件，200/404 均表示账号与应用密码有效（不调 PROPFIND）。 */
    public static String test(Config c) throws Exception {
        String body = download(c);
        if (body == null) return "连接成功：账号与应用密码有效（云端尚无备份）";
        return "连接成功：账号与应用密码有效（云端已有 " + body.length() + " 字符备份）";
    }
}
