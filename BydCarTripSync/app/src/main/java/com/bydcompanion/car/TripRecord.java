package com.bydcompanion.car;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * 车机 BMS 历史行程记录 + 规范化 JSON / 指纹。
 *
 * 规范化 JSON 是「本地与云端比对」的唯一口径：字段固定、精度固定、按 start_ts 升序，
 * 因此相同数据一定得到相同字节，SHA-256 一致就不上传。
 */
public final class TripRecord {
    public long startMs;
    public long endMs;
    public double km = Double.NaN;
    public double kwh = Double.NaN;
    public double fuelL = Double.NaN;
    public String source = "";

    public TripRecord() {}

    /** 把任意云端备份文本重建为同一套规范化 JSON；解析失败返回 null。 */
    public static String canonicalize(String cloudText) {
        try {
            JSONObject root = new JSONObject(cloudText);
            JSONArray arr = root.optJSONArray("trips");
            if (arr == null) return null;
            List<TripRecord> list = new ArrayList<>();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                TripRecord t = new TripRecord();
                t.startMs = o.optLong("start_ts", 0L);
                t.endMs = o.optLong("end_ts", 0L);
                t.km = num(o, "km");
                t.kwh = num(o, "kwh");
                t.fuelL = num(o, "fuel_l");
                if (t.startMs > 0) list.add(t);
            }
            return toCanonicalJson(list);
        } catch (Exception e) {
            return null;
        }
    }

    private static double num(JSONObject o, String key) {
        Object v = o.opt(key);
        if (v == null || v == JSONObject.NULL) return Double.NaN;
        try {
            return Double.parseDouble(v.toString());
        } catch (Exception e) {
            return Double.NaN;
        }
    }

    /** 生成规范化 JSON（字段顺序、精度、排序均固定）。 */
    public static String toCanonicalJson(List<TripRecord> trips) {
        List<TripRecord> sorted = new ArrayList<>(trips);
        Collections.sort(sorted, new Comparator<TripRecord>() {
            @Override public int compare(TripRecord a, TripRecord b) {
                int c = Long.compare(a.startMs, b.startMs);
                return c != 0 ? c : Long.compare(a.endMs, b.endMs);
            }
        });
        StringBuilder sb = new StringBuilder(4096);
        sb.append("{\n  \"format\": \"byd-car-trips-v1\",\n  \"count\": ")
          .append(sorted.size())
          .append(",\n  \"trips\": [\n");
        for (int i = 0; i < sorted.size(); i++) {
            TripRecord t = sorted.get(i);
            long dur = (t.endMs > t.startMs) ? (t.endMs - t.startMs) / 1000L : 0L;
            sb.append("    {\"start_ts\": ").append(t.startMs)
              .append(", \"end_ts\": ").append(t.endMs)
              .append(", \"duration_s\": ").append(dur)
              .append(", \"km\": ").append(num3(t.km))
              .append(", \"kwh\": ").append(num3(t.kwh))
              .append(", \"fuel_l\": ").append(num3(t.fuelL))
              .append('}');
            if (i + 1 < sorted.size()) sb.append(',');
            sb.append('\n');
        }
        sb.append("  ]\n}\n");
        return sb.toString();
    }

    private static String num3(double v) {
        if (Double.isNaN(v) || Double.isInfinite(v)) return "null";
        return String.format(Locale.US, "%.3f", v);
    }

    /** SHA-256 十六进制指纹。 */
    public static String sha256(String text) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(d.length * 2);
            for (byte b : d) sb.append(String.format(Locale.US, "%02x", b & 0xff));
            return sb.toString();
        } catch (Exception e) {
            return "ERR:" + e.getMessage();
        }
    }
}
