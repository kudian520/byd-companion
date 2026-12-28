package com.bydcompanion.car;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.text.TextUtils;
import android.util.Log;

/**
 * 开机自启入口。
 *
 * 双保险（依据 LX-N-MUSIC-PLUS-main 真车机结论 + EnergyTripViewer 实践）：
 *  ① 主链路：BOOT_COMPLETED → startActivity(MainActivity, auto_boot=1)
 *     —— 比亚迪 DiLink 自启管理放行「启动 Activity」，不放行后台启动 Service；
 *  ② 兜底：goAsync() 线程内直读并比对一次，绕开 Android 12+ 后台服务限制。
 * SyncOnce 自带 20 秒幂等窗口，两条链路同时命中也只跑一次比对。
 */
public class BootReceiver extends BroadcastReceiver {
    public static final String TAG = "CarTripBoot";
    public static final String ACTION_SELFTEST = "com.bydcompanion.car.action.SELFTEST_BOOT";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || TextUtils.isEmpty(intent.getAction())) return;
        final String action = intent.getAction();
        final Context app = context.getApplicationContext();
        final boolean real = !ACTION_SELFTEST.equals(action);
        Log.i(TAG, "收到广播: " + action);
        AutostartState.recordBoot(app, action, real);

        if (real) {
            // 主链路：拉起 Activity（真机 DiLink 已验证通）
            try {
                Intent launch = new Intent(app, MainActivity.class);
                launch.putExtra(MainActivity.EXTRA_AUTO_BOOT, true);
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                app.startActivity(launch);
                Log.i(TAG, "已拉起 MainActivity(auto_boot=1)");
            } catch (Throwable t) {
                Log.w(TAG, "拉起 Activity 失败，走 goAsync 兜底: " + t);
            }
        }

        // 兜底链路：goAsync 延长广播窗口，线程内直接做一次比对
        final PendingResult pending = goAsync();
        new Thread(() -> {
            try {
                SyncOnce.Outcome o = SyncOnce.run(app, real);
                Log.i(TAG, "开机比对: " + o.message);
            } catch (Throwable t) {
                Log.w(TAG, "开机比对异常: " + t);
            } finally {
                pending.finish();
            }
        }, "car-boot-compare").start();
    }
}
