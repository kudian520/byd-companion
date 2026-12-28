package com.bydcompanion.car;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.provider.Settings;
import android.text.TextUtils;

import java.util.List;
import java.util.Locale;

/**
 * 自启自检与引导（参考 EnergyTripViewer / BYD DiLink 真机经验）。
 * RECEIVE_BOOT_COMPLETED 是 normal 权限；真正门槛是车机「自启动管理」白名单。
 */
public final class AutostartHelper {
    private AutostartHelper() {}

    private static final String[][] PAGES = {
            {"com.byd.appstartmanagement", "com.byd.appstartmanagement.frame.AppStartManagementActivity"},
            {"com.byd.appstartmanagement", "com.byd.appstartmanagement.AppStartManagementActivity"},
            {"com.byd.appstartmanagement", "com.byd.appstartmanagement.frame.AppStartManagement"},
            {"com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"},
            {"com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"},
            {"com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"},
            {"com.oplus.safecenter", "com.oplus.safecenter.startupapp.StartupAppListActivity"},
            {"com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"},
    };

    private static final String[] KEYWORDS = {
            "byd", "autostart", "autoboot", "startup", "bgstartup", "selfstart", "whitelist", "appcontrol", "boot"
    };

    public static boolean bootPermissionGranted(Context c) {
        try {
            return PackageManager.PERMISSION_GRANTED == c.getPackageManager()
                    .checkPermission("android.permission.RECEIVE_BOOT_COMPLETED", c.getPackageName());
        } catch (Exception e) {
            return false;
        }
    }

    public static boolean bootReceiverEnabled(Context c) {
        try {
            ComponentName cn = new ComponentName(c, BootReceiver.class);
            return c.getPackageManager().getComponentEnabledSetting(cn)
                    != PackageManager.COMPONENT_ENABLED_STATE_DISABLED;
        } catch (Exception e) {
            return false;
        }
    }

    public static boolean bootReceiverResolvable(Context c) {
        try {
            Intent boot = new Intent(Intent.ACTION_BOOT_COMPLETED);
            boot.setPackage(c.getPackageName());
            return !c.getPackageManager().queryBroadcastReceivers(boot, 0).isEmpty();
        } catch (Exception e) {
            return false;
        }
    }

    public static boolean manageExternalStorageGranted(Context c) {
        try {
            return android.os.Environment.isExternalStorageManager();
        } catch (Exception e) {
            return false;
        }
    }

    public static String selfCheck(Context c) {
        StringBuilder sb = new StringBuilder();
        sb.append("【车机行程同步 · 自检】\n");
        sb.append("① 开机权限 RECEIVE_BOOT_COMPLETED : ").append(yes(bootPermissionGranted(c))).append('\n');
        sb.append("② BootReceiver 组件启用           : ").append(yes(bootReceiverEnabled(c))).append('\n');
        sb.append("③ 开机广播接收器可解析           : ").append(yes(bootReceiverResolvable(c))).append('\n');
        sb.append("④ 所有文件访问(读 BMS 库)        : ").append(yes(manageExternalStorageGranted(c))).append('\n');
        sb.append("⑤ 收到广播次数(含自检)           : ").append(AutostartState.getHits(c)).append('\n');
        sb.append("   真实开机/更新次数             : ").append(AutostartState.getHitsReal(c)).append('\n');
        sb.append("   最后一次广播 / 时间           : ")
          .append(TextUtils.isEmpty(AutostartState.getLastAction(c)) ? "从未" : AutostartState.getLastAction(c))
          .append(" @ ").append(AutostartState.fmt(AutostartState.getLastAt(c))).append('\n');
        sb.append("⑥ 最近一次比对结果               : ")
          .append(TextUtils.isEmpty(AutostartState.getSyncResult(c)) ? "从未" : AutostartState.getSyncResult(c))
          .append(" @ ").append(AutostartState.fmt(AutostartState.getSyncAt(c))).append('\n');
        sb.append("⑦ 最近一次读到行程               : ")
          .append(AutostartState.getSyncCount(c) < 0 ? "未执行" : (AutostartState.getSyncCount(c) + " 条")).append('\n');
        WebDavSync.Config cfg = WebDavSync.load(c);
        sb.append("⑧ 坚果云配置                     : ").append(cfg.isReady() ? "已填写" : "未填写").append('\n');
        sb.append("   云端路径                       : ").append(cfg.remotePath).append("\n\n");
        if (AutostartState.getHitsReal(c) > 0) {
            sb.append("判定：真实开机广播已命中 ").append(AutostartState.getHitsReal(c))
              .append(" 次 → 车机自启白名单已放行。\n");
        } else {
            sb.append("判定：尚未收到真实开机广播 → 点「自启设置」放行，并重启车机实测。\n");
        }
        sb.append("提示：新装/换包名后先手动打开一次 App，再在车机自启管理授权。\n");
        return sb.toString();
    }

    public static String openAutostartSettings(Context c) {
        for (String[] p : PAGES) {
            try {
                Intent i = new Intent(Intent.ACTION_MAIN);
                i.setClassName(p[0], p[1]);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                c.startActivity(i);
                return "已打开 " + (p[0].startsWith("com.byd") ? "BYD 私有自启页" : "厂商自启页")
                        + "：" + p[0] + "\n请把本 App 加入自启动白名单";
            } catch (Exception ignored) {}
        }
        try {
            PackageManager pm = c.getPackageManager();
            List<ApplicationInfo> apps = pm.getInstalledApplications(0);
            for (ApplicationInfo ai : apps) {
                String pkg = ai.packageName == null ? "" : ai.packageName.toLowerCase(Locale.ROOT);
                if (!containsAny(pkg)) continue;
                Intent launch = pm.getLaunchIntentForPackage(ai.packageName);
                if (launch == null) continue;
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                c.startActivity(launch);
                return "已按关键词打开自启页：" + ai.packageName;
            }
        } catch (Exception ignored) {}
        try {
            Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
            i.setData(Uri.parse("package:" + c.getPackageName()));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
            return "未找到自启专用页，已打开应用详情页";
        } catch (Exception e) {
            return "无法打开设置页：" + e.getMessage();
        }
    }

    public static String openManageExternalStorage(Context c) {
        try {
            Intent i = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
            i.setData(Uri.parse("package:" + c.getPackageName()));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
            return "已打开「所有文件访问」授权页";
        } catch (Exception e) {
            return openAutostartSettings(c);
        }
    }

    public static String selfTest(Context c) {
        try {
            Intent i = new Intent(c, BootReceiver.class);
            i.setAction(BootReceiver.ACTION_SELFTEST);
            i.setPackage(c.getPackageName());
            c.sendBroadcast(i);
            return "已发送自检广播：" + BootReceiver.ACTION_SELFTEST
                    + "\n白名单是否放行，仍需重启车机实测。";
        } catch (Exception e) {
            return "自检失败：" + e.getMessage();
        }
    }

    private static boolean containsAny(String s) {
        for (String k : KEYWORDS) if (s.contains(k)) return true;
        return false;
    }

    private static String yes(boolean b) { return b ? "是" : "否"; }
}
