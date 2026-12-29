package com.bydcompanion.car;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.ProgressBar;
import android.widget.Toast;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 车机行程同步 · 正式界面。
 *
 * 顶部「行程 / 设置」两页切换：
 *  - 行程页：全宽合计条 + 历史行程卡片列表（给用户看），不掺同步控件
 *  - 设置页：左栏「云端备份」+ 手机版同款「权限与开机自启」列表，右栏「关于」+「同步状态」+「同步提示」
 *
 * 视觉对齐手机版：浅灰背景 + 白色圆角分组卡片 + 蓝色主色；
 * 车机横屏每页自动两栏，竖屏单栏。
 *
 * 开机自启（auto_boot=1）时静默退后台并执行一次比对，不弹界面、不出声。
 */
public class MainActivity extends Activity {
    public static final String EXTRA_AUTO_BOOT = "auto_boot";
    private static final int REQ_PICK_DB = 1001;
    private static final int PAGE_TRIPS = 0;
    private static final int PAGE_SETUP = 1;
    private static final int PAGE_SIZE = 25;
    private static boolean coldStartUpdateChecked = false;

    private static final int BG = Color.rgb(242, 242, 247);
    private static final int CARD = Color.WHITE;
    private static final int SOFT = Color.rgb(246, 246, 249);
    private static final int TEXT = Color.rgb(28, 28, 30);
    private static final int SUB = Color.rgb(134, 134, 139);
    private static final int ACCENT = Color.rgb(0, 122, 255);
    private static final int GREEN = Color.rgb(34, 158, 82);
    private static final int RED = Color.rgb(255, 69, 58);
    private static final int ORANGE = Color.rgb(255, 149, 0);
    private static final int LINE = Color.rgb(236, 236, 241);
    private static final int TINT = Color.rgb(238, 244, 252);

    private TextView statusView, cloudSummary;
    private LinearLayout permContainer;
    private TextView outputSetup, tripCountHint;
    private TextView sumKm, sumDur, sumKwh, sumFuel, sinceHint;
    private TextView tabTrips, tabSetup;
    private LinearLayout tripList;
    private Button moreBtn;
    private View scrollTrips, scrollSetup;
    private TextView updateInfoText, updateBodyText;
    private View updateDot;
    private ProgressBar updateProgressBar;
    private LinearLayout updateBtnRow;
    private AppUpdater.Release updateRelease;
    private String updateState = "idle";
    private String updateError = "";
    private long updateCur, updateTotal;
    private final AtomicBoolean updateCanceled = new AtomicBoolean(false);
    private boolean updateQuietChecked = false;
    private boolean pendingInstallAfterGrant = false;
    private List<TripRecord> cachedTrips = new java.util.ArrayList<>();
    private int shownCount = PAGE_SIZE;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        boolean auto = getIntent() != null && getIntent().getBooleanExtra(EXTRA_AUTO_BOOT, false);
        if (auto) {
            moveTaskToBack(true);
            new Thread(() -> SyncOnce.run(this, true)).start();
            return;
        }
        buildUi();
        updateQuietChecked = true;
        scheduleColdStartUpdateCheck();
        refreshStatus();
        WebDavSync.Config cfg = WebDavSync.load(this);
        if (cfg.isReady() && TextUtils.isEmpty(AutostartState.getSyncResult(this))) {
            runCompare(false);
        } else {
            showLocalTrips();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (pendingInstallAfterGrant && !AppUpdater.needsInstallPermission(this)) {
            pendingInstallAfterGrant = false;
            File apk = AppUpdater.apkFile(this);
            if (apk.isFile() && AppUpdater.install(this, apk)) {
                if (updateRelease != null && updateRelease.tag != null && !updateRelease.tag.isEmpty()) {
                    AppUpdater.markIgnored(this, updateRelease.tag);
                }
                updateState = "downloaded";
                renderUpdate();
                Toast.makeText(this, "已拉起安装，请确认完成更新", Toast.LENGTH_LONG).show();
            }
        }
        refreshStatus();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK_DB && resultCode == RESULT_OK && data != null && data.getData() != null) {
            Uri uri = data.getData();
            background(() -> {
                TripDataSource.Result r = TripDataSource.fromUri(this, uri);
                cachedTrips = r.trips;
                shownCount = PAGE_SIZE;
                runOnUiThread(() -> {
                    renderTrips();
                    renderStats();
                });
                String msg = "已读取 " + r.trips.size() + " 条行程"
                        + (r.dbPath.isEmpty() ? "" : "\n来源：" + r.dbPath);
                return msg + (r.diag.length() == 0 ? "" : "\n\n" + r.diag);
            });
        }
    }

    // ────────────────────────── 视觉组件 ──────────────────────────

    private static GradientDrawable round(int color, float radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setColor(color);
        d.setCornerRadius(radiusDp);
        return d;
    }

    private static GradientDrawable stroke(int fill, int border, float radiusDp) {
        GradientDrawable d = round(fill, radiusDp);
        d.setStroke(2, border);
        return d;
    }

    private int dp(float v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }

    private LinearLayout card(String title, String subtitle) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(round(CARD, 16f));
        box.setPadding(dp(20), dp(18), dp(20), dp(18));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(12);
        box.setLayoutParams(lp);
        box.addView(label(title, 16f, TEXT, true));
        if (!TextUtils.isEmpty(subtitle)) {
            TextView sub = label(subtitle, 12f, SUB, false);
            sub.setPadding(0, dp(4), 0, 0);
            box.addView(sub);
        }
        return box;
    }

    private TextView label(String text, float size, int color, boolean bold) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(size);
        tv.setTextColor(color);
        if (bold) tv.setTypeface(null, Typeface.BOLD);
        tv.setLineSpacing(dp(2), 1.18f);
        return tv;
    }

    private LinearLayout row() {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        return r;
    }

    private EditText field(String hint, String value, boolean password) {
        EditText et = new EditText(this);
        et.setHint(hint);
        et.setText(value);
        et.setTextSize(14f);
        et.setTextColor(TEXT);
        et.setHintTextColor(SUB);
        et.setSingleLine(true);
        et.setPadding(dp(12), dp(10), dp(12), dp(10));
        et.setBackground(stroke(CARD, LINE, 10f));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8);
        et.setLayoutParams(lp);
        if (password) et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        return et;
    }

    private Button button(String text, boolean primary, Runnable action) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(13.5f);
        b.setAllCaps(false);
        b.setSingleLine(true);
        b.setPadding(dp(10), dp(8), dp(10), dp(8));
        b.setBackground(round(primary ? ACCENT : TINT, 10f));
        b.setTextColor(primary ? Color.WHITE : ACCENT);
        b.setOnClickListener(v -> action.run());
        return b;
    }

    private LinearLayout buttonRow(Button... buttons) {
        LinearLayout r = row();
        r.setPadding(0, dp(12), 0, 0);
        int n = buttons.length;
        for (int i = 0; i < n; i++) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) lp.leftMargin = dp(8);
            r.addView(buttons[i], lp);
        }
        return r;
    }

    private LinearLayout twoCols(LinearLayout left, LinearLayout right, float leftWeight, float rightWeight) {
        boolean wide = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE
                && getResources().getConfiguration().screenWidthDp >= 640;
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.HORIZONTAL);
        wrap.setGravity(Gravity.TOP);
        if (wide) {
            wrap.setPadding(0, dp(4), 0, 0);
            left.setPadding(0, 0, dp(6), 0);
            right.setPadding(dp(6), 0, 0, 0);
            wrap.addView(left, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, leftWeight));
            wrap.addView(right, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, rightWeight));
        } else {
            wrap.setOrientation(LinearLayout.VERTICAL);
            wrap.addView(left);
            wrap.addView(right);
        }
        return wrap;
    }

    private PackageInfo pkgInfo() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0);
        } catch (Throwable t) {
            return null;
        }
    }

    private String appVersionName() {
        PackageInfo pi = pkgInfo();
        return pi == null || TextUtils.isEmpty(pi.versionName) ? "—" : pi.versionName;
    }

    private int appVersionCode() {
        PackageInfo pi = pkgInfo();
        return pi == null ? 0 : pi.versionCode;
    }

    // ────────────────────────── 关于页 · 在线更新 ──────────────────────────

    private void buildUpdateBox(LinearLayout aboutBox) {
        LinearLayout head = row();
        head.setPadding(0, dp(14), 0, 0);
        head.addView(label("在线更新", 13.5f, TEXT, true));
        updateDot = new View(this);
        updateDot.setBackground(round(RED, 4f));
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(8), dp(8));
        dotLp.leftMargin = dp(6);
        head.addView(updateDot, dotLp);
        aboutBox.addView(head);

        updateInfoText = label("", 12f, SUB, false);
        updateInfoText.setPadding(0, dp(6), 0, 0);
        aboutBox.addView(updateInfoText);

        final ScrollView bodyScroll = new ScrollView(this);
        bodyScroll.setBackgroundColor(SOFT);
        LinearLayout.LayoutParams bodyLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(120));
        bodyLp.topMargin = dp(8);
        bodyScroll.setLayoutParams(bodyLp);
        updateBodyText = label("", 11.5f, SUB, false);
        updateBodyText.setPadding(dp(10), dp(8), dp(10), dp(8));
        bodyScroll.addView(updateBodyText);
        aboutBox.addView(bodyScroll);
        bodyScroll.setVisibility(View.GONE);
        bodyScroll.setTag("bodyScroll");

        updateProgressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        LinearLayout.LayoutParams pbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(6));
        pbLp.topMargin = dp(8);
        updateProgressBar.setLayoutParams(pbLp);
        aboutBox.addView(updateProgressBar);
        updateProgressBar.setVisibility(View.GONE);

        updateBtnRow = new LinearLayout(this);
        updateBtnRow.setOrientation(LinearLayout.HORIZONTAL);
        aboutBox.addView(updateBtnRow);
        renderUpdate();
    }

    private String fmtSize(long bytes) {
        if (bytes <= 0) return "--";
        if (bytes < 1024 * 1024) return (bytes / 1024) + " KB";
        return String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0));
    }

    /** 根据本地更新状态刷新关于页的更新区与按钮。 */
    private void renderUpdate() {
        if (updateInfoText == null) return;
        boolean hasNotice = updateRelease != null && !"latest".equals(updateState);
        updateDot.setVisibility(hasNotice ? View.VISIBLE : View.GONE);

        ScrollView bodyScroll = null;
        View parent = updateBodyText == null ? null : (View) updateBodyText.getParent();
        if (parent instanceof ScrollView) bodyScroll = (ScrollView) parent;

        String text;
        int color = SUB;
        boolean bold = false;
        switch (updateState) {
            case "checking":
                text = "正在检查最新版本…";
                color = ACCENT;
                break;
            case "latest":
                text = "当前已是最新版本";
                break;
            case "available":
                text = "发现新版本：" + updateRelease.version +
                        (updateRelease.size > 0 ? "（" + fmtSize(updateRelease.size) + "）" : "");
                color = ACCENT;
                bold = true;
                break;
            case "downloading": {
                int pct = updateTotal > 0
                        ? (int) Math.min(100, updateCur * 100 / updateTotal) : 0;
                text = "正在下载 " + updateRelease.assetName + "… " + pct + "%（" +
                        fmtSize(updateCur) + " / " + fmtSize(updateTotal) + "）";
                color = ACCENT;
                break;
            }
            case "error":
                text = "更新失败：" + updateError;
                color = RED;
                break;
            case "downloaded":
                text = "安装包已下载，请在系统安装界面确认完成更新";
                color = GREEN;
                break;
            default:
                text = "可检查云端是否有新版本";
                break;
        }
        updateInfoText.setText(text);
        updateInfoText.setTextColor(color);
        updateInfoText.setTypeface(null, bold ? Typeface.BOLD : Typeface.NORMAL);

        if (bodyScroll != null) {
            boolean showBody = "available".equals(updateState) && updateRelease != null;
            bodyScroll.setVisibility(showBody ? View.VISIBLE : View.GONE);
            if (showBody) {
                String body = updateRelease.body;
                updateBodyText.setText(TextUtils.isEmpty(body) ? "（无更新说明）" : body.trim());
            }
        }
        if ("downloading".equals(updateState)) {
            updateProgressBar.setVisibility(View.VISIBLE);
            if (updateTotal > 0) {
                updateProgressBar.setIndeterminate(false);
                updateProgressBar.setMax(100);
                updateProgressBar.setProgress((int) Math.min(100, updateCur * 100 / updateTotal));
            } else {
                updateProgressBar.setIndeterminate(true);
            }
        } else {
            updateProgressBar.setVisibility(View.GONE);
        }

        updateBtnRow.removeAllViews();
        Button primary = null, secondary = null;
        if ("downloading".equals(updateState)) {
            primary = button("取消下载", false, this::cancelUpdateDownload);
        } else if ("available".equals(updateState)) {
            primary = button("下载并安装", true, this::downloadUpdate);
            secondary = button("忽略此版本", false, this::ignoreUpdate);
        } else if ("error".equals(updateState)) {
            primary = button("重试", true, this::downloadUpdate);
            secondary = button("检查更新", false, () -> checkUpdate(false));
        } else if ("downloaded".equals(updateState)) {
            primary = button("再次安装", true, this::installDownloadedUpdate);
            secondary = button("检查更新", false, () -> checkUpdate(false));
        } else {
            primary = button("检查更新", false, () -> checkUpdate(false));
        }
        if (primary != null) {
            updateBtnRow.addView(primary, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        if (secondary != null) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp.leftMargin = dp(8);
            updateBtnRow.addView(secondary, lp);
        }
    }

    private void checkUpdate(boolean quiet) {
        if ("checking".equals(updateState) || "downloading".equals(updateState)) return;
        updateState = "checking";
        updateError = "";
        if (!quiet) renderUpdate();
        new Thread(() -> {
            String fail = null;
            AppUpdater.Release rel = null;
            try {
                rel = AppUpdater.check(this, quiet);
            } catch (Throwable t) {
                fail = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
            }
            final AppUpdater.Release found = rel;
            final String err = fail;
            runOnUiThread(() -> {
                if (err != null) {
                    if (!quiet) {
                        updateState = "error";
                        updateError = err;
                        renderUpdate();
                        Toast.makeText(this, "检查更新失败：" + err, Toast.LENGTH_LONG).show();
                    } else {
                        updateState = "idle";
                        renderUpdate();
                    }
                } else if (found == null) {
                    updateRelease = null;
                    updateState = "latest";
                    renderUpdate();
                    if (!quiet) Toast.makeText(this, "当前已是最新版本", Toast.LENGTH_SHORT).show();
                } else {
                    updateRelease = found;
                    updateState = "available";
                    renderUpdate();
                    if (!quiet) Toast.makeText(this, "发现新版本：" + found.version, Toast.LENGTH_SHORT).show();
                }
            });
        }, "car-update-check").start();
    }

    private void downloadUpdate() {
        if (updateRelease == null || "downloading".equals(updateState)) return;
        updateCanceled.set(false);
        updateCur = 0;
        updateTotal = updateRelease.size;
        updateState = "downloading";
        updateError = "";
        renderUpdate();
        final AppUpdater.Release rel = updateRelease;
        new Thread(() -> {
            String fail = null;
            File apk = null;
            try {
                apk = AppUpdater.download(this, rel, (cur, total) -> runOnUiThread(() -> {
                    if (!"downloading".equals(updateState)) return;
                    updateCur = cur;
                    updateTotal = total;
                    renderUpdate();
                }), updateCanceled);
            } catch (Throwable t) {
                fail = (t instanceof InterruptedException && updateCanceled.get())
                        ? "已取消下载"
                        : (t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage());
            }
            final String err = fail;
            final File file = apk;
            runOnUiThread(() -> {
                if (err != null) {
                    if (updateCanceled.get()) {
                        updateState = "available";
                    } else {
                        updateState = "error";
                        updateError = err;
                        Toast.makeText(this, "下载失败：" + err, Toast.LENGTH_LONG).show();
                    }
                    renderUpdate();
                    return;
                }
                boolean launched = AppUpdater.install(this, file);
                AppUpdater.markIgnored(this, rel.tag);
                updateState = "downloaded";
                if (launched) {
                    if (AppUpdater.needsInstallPermission(this)) {
                        pendingInstallAfterGrant = true;
                        renderUpdate();
                        Toast.makeText(this, "已拉起系统安装，若提示需授权，开启后会自动继续安装", Toast.LENGTH_LONG).show();
                    } else {
                        renderUpdate();
                        Toast.makeText(this, "已拉起安装，请确认完成更新", Toast.LENGTH_LONG).show();
                    }
                } else {
                    pendingInstallAfterGrant = true;
                    AppUpdater.openInstallPermissionSettings(this);
                    renderUpdate();
                    Toast.makeText(this, "已打开安装权限设置，开启允许安装后会自动继续安装", Toast.LENGTH_LONG).show();
                }
            });
        }, "car-update-download").start();
    }

    private void installDownloadedUpdate() {
        File apk = AppUpdater.apkFile(this);
        if (!apk.isFile()) {
            downloadUpdate();
            return;
        }
        if (AppUpdater.install(this, apk)) {
            if (updateRelease != null && updateRelease.tag != null && !updateRelease.tag.isEmpty()) {
                AppUpdater.markIgnored(this, updateRelease.tag);
            }
            updateState = "downloaded";
            if (AppUpdater.needsInstallPermission(this)) pendingInstallAfterGrant = true;
            renderUpdate();
            Toast.makeText(this, "已拉起安装，请确认完成更新", Toast.LENGTH_LONG).show();
        } else {
            pendingInstallAfterGrant = true;
            AppUpdater.openInstallPermissionSettings(this);
            renderUpdate();
            Toast.makeText(this, "已打开安装权限设置，开启允许安装后会自动继续安装", Toast.LENGTH_LONG).show();
        }
    }

    private void cancelUpdateDownload() {
        updateCanceled.set(true);
    }

    private void ignoreUpdate() {
        if (updateRelease == null) return;
        AppUpdater.markIgnored(this, updateRelease.tag);
        updateState = "latest";
        renderUpdate();
        Toast.makeText(this, "已忽略版本 " + updateRelease.version, Toast.LENGTH_SHORT).show();
    }

    private void openRepoUrl() {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(AppUpdater.REPO_URL)));
        } catch (Throwable t) {
            Toast.makeText(this, "无法打开浏览器", Toast.LENGTH_SHORT).show();
        }
    }

    /** 冷启动延迟静默检查：整个进程仅一次，尊重忽略标记，失败静默不打扰。 */
    private void scheduleColdStartUpdateCheck() {
        if (coldStartUpdateChecked) return;
        coldStartUpdateChecked = true;
        new Handler(Looper.getMainLooper()).postDelayed(this::coldStartCheckUpdate, 2500L);
    }

    private void coldStartCheckUpdate() {
        if ("checking".equals(updateState) || "downloading".equals(updateState)) return;
        new Thread(() -> {
            AppUpdater.Release rel = null;
            boolean failed = false;
            try {
                rel = AppUpdater.check(this, true);
            } catch (Throwable ignored) {
                failed = true;
            }
            final AppUpdater.Release found = rel;
            final boolean checkFailed = failed;
            runOnUiThread(() -> {
                if (checkFailed) {
                    updateQuietChecked = false;
                    return;
                }
                if ("checking".equals(updateState) || "downloading".equals(updateState)) return;
                if (found == null) {
                    updateState = "latest";
                    renderUpdate();
                    return;
                }
                updateRelease = found;
                updateState = "available";
                renderUpdate();
                showColdStartUpdateDialog(found);
            });
        }, "car-cold-update-check").start();
    }

    /** 冷启动发现新版本弹窗：取消只关弹窗，不写忽略标记，下次冷启动仍会提示。 */
    private void showColdStartUpdateDialog(AppUpdater.Release rel) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(22), dp(18), dp(22), dp(14));
        box.addView(label("发现新版本", 13f, SUB, false));
        TextView ver = label(rel.version, 18f, ACCENT, true);
        ver.setPadding(0, dp(3), 0, 0);
        ver.setSingleLine(true);
        box.addView(ver);

        String body = rel.body == null || rel.body.trim().isEmpty() ? "（无更新说明）" : rel.body.trim();
        ScrollView scroll = new ScrollView(this);
        scroll.setBackground(round(SOFT, 10f));
        TextView bodyView = label(body, 12.5f, TEXT, false);
        bodyView.setPadding(dp(12), dp(10), dp(12), dp(10));
        scroll.addView(bodyView);
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(170));
        scrollLp.topMargin = dp(12);
        box.addView(scroll, scrollLp);

        AlertDialog dlg = new AlertDialog.Builder(this).setView(box).setCancelable(true).create();
        Button install = button("下载并安装", true, () -> {
            dlg.dismiss();
            updateRelease = rel;
            downloadUpdate();
        });
        LinearLayout.LayoutParams installLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        installLp.topMargin = dp(14);
        box.addView(install, installLp);
        box.addView(buttonRow(
                button("取消", false, dlg::dismiss),
                button("忽略此版本", false, () -> {
                    dlg.dismiss();
                    updateRelease = rel;
                    ignoreUpdate();
                })
        ));
        dlg.show();
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);

        // ── 顶部两页切换 ──
        LinearLayout tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        tabs.setGravity(Gravity.CENTER_VERTICAL);
        tabs.setPadding(dp(24), dp(16), dp(24), dp(8));
        LinearLayout tabBar = new LinearLayout(this);
        tabBar.setOrientation(LinearLayout.HORIZONTAL);
        tabBar.setBackground(round(Color.rgb(228, 228, 235), 12f));
        tabBar.setPadding(dp(4), dp(4), dp(4), dp(4));
        tabBar.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        tabTrips = tab("行程");
        tabSetup = tab("设置");
        tabBar.addView(tabTrips, new LinearLayout.LayoutParams(0, dp(40), 1f));
        tabBar.addView(tabSetup, new LinearLayout.LayoutParams(0, dp(40), 1f));
        tabs.addView(tabBar);
        TextView verBadge = label("v" + appVersionName(), 12f, SUB, false);
        LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        badgeLp.leftMargin = dp(10);
        tabs.addView(verBadge, badgeLp);
        root.addView(tabs);

        // ── 行程页：只留全宽历史行程 ──
        ScrollView sTrips = new ScrollView(this);
        LinearLayout tripCol = new LinearLayout(this);
        tripCol.setOrientation(LinearLayout.VERTICAL);
        tripCol.setPadding(dp(24), dp(8), dp(24), dp(28));
        sTrips.addView(tripCol);
        root.addView(sTrips, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        scrollTrips = sTrips;

        LinearLayout tripListBox = card("历史行程", "每次出行的起止时间、里程与耗电，开机后自动读取");
        LinearLayout sumBox = new LinearLayout(this);
        sumBox.setOrientation(LinearLayout.VERTICAL);
        sumBox.setBackground(round(TINT, 12f));
        sumBox.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams sumLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sumLp.topMargin = dp(10);
        sumBox.setLayoutParams(sumLp);
        LinearLayout sumHead = row();
        sumHead.addView(label("合计", 13f, ACCENT, true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        sinceHint = label("", 11f, SUB, false);
        sumHead.addView(sinceHint);
        sumBox.addView(sumHead);
        LinearLayout sumGrid = new LinearLayout(this);
        sumGrid.setOrientation(LinearLayout.VERTICAL);
        sumBox.addView(sumGrid);
        boolean wide = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE
                && getResources().getConfiguration().screenWidthDp >= 640;
        buildSumCells(sumGrid, wide);
        tripListBox.addView(sumBox);
        tripCountHint = label("", 11.5f, SUB, false);
        tripListBox.addView(tripCountHint);
        tripList = new LinearLayout(this);
        tripList.setOrientation(LinearLayout.VERTICAL);
        tripListBox.addView(tripList);
        moreBtn = button("显示更多行程", false, () -> {
            shownCount += PAGE_SIZE;
            renderTrips();
        });
        moreBtn.setVisibility(View.GONE);
        tripListBox.addView(moreBtn);
        tripCol.addView(tripListBox);

        // ── 设置页 ──
        ScrollView sSetup = new ScrollView(this);
        LinearLayout setupCol = new LinearLayout(this);
        setupCol.setOrientation(LinearLayout.VERTICAL);
        setupCol.setPadding(dp(24), dp(8), dp(24), dp(28));
        sSetup.addView(setupCol);
        root.addView(sSetup, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        scrollSetup = sSetup;

        // 左栏：云端备份 + 权限与开机自启（手机版同款列表样式）
        LinearLayout cfgBox = card("云端备份", "账号与密码只在点击「配置坚果云」时输入");
        cloudSummary = label("", 12.5f, TEXT, false);
        cfgBox.addView(cloudSummary);
        cfgBox.addView(buttonRow(
                button("配置坚果云", true, this::showCloudDialog),
                button("立即同步行程", false, () -> runCompare(false))
        ));

        LinearLayout permBox = card("权限与开机自启", "逐项点击开启，返回后自动更新状态");
        permContainer = new LinearLayout(this);
        permContainer.setOrientation(LinearLayout.VERTICAL);
        permBox.addView(permContainer);
        renderPermList();

        LinearLayout setupLeft = new LinearLayout(this);
        setupLeft.setOrientation(LinearLayout.VERTICAL);
        setupLeft.addView(cfgBox);
        setupLeft.addView(permBox);

        // 右栏：关于 + 同步状态 + 同步提示
        LinearLayout aboutBox = card("关于", null);
        LinearLayout aboutHead = row();
        ImageView appIcon = new ImageView(this);
        appIcon.setImageResource(R.mipmap.ic_launcher);
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(40), dp(40));
        iconLp.rightMargin = dp(10);
        appIcon.setLayoutParams(iconLp);
        LinearLayout aboutCol = new LinearLayout(this);
        aboutCol.setOrientation(LinearLayout.VERTICAL);
        aboutCol.addView(label("比亚迪用车助手 · 车机版", 14.5f, TEXT, true));
        aboutCol.addView(label("版本 v" + appVersionName() + " · 正式版", 12f, SUB, false));
        aboutHead.addView(appIcon);
        aboutHead.addView(aboutCol, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        aboutBox.addView(aboutHead);
        String[][] aboutRows = new String[][] {
                {"版本号", "v" + appVersionName()},
                {"版本代码", String.valueOf(appVersionCode())},
                {"应用包名", getPackageName()},
                {"作者", "酷点"}
        };
        for (String[] kv : aboutRows) {
            LinearLayout lr = row();
            lr.setPadding(0, dp(7), 0, 0);
            TextView k = label(kv[0], 12f, SUB, false);
            k.setLayoutParams(new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            lr.addView(k);
            TextView v = label(kv[1], 12f, TEXT, true);
            v.setGravity(Gravity.END);
            lr.addView(v);
            aboutBox.addView(lr);
        }
        TextView repoLabel = label("仓库地址", 12f, SUB, false);
        repoLabel.setPadding(0, dp(7), 0, 0);
        aboutBox.addView(repoLabel);
        TextView repoLink = label(AppUpdater.REPO_URL, 11.5f, ACCENT, false);
        repoLink.setPadding(0, dp(2), 0, 0);
        repoLink.setOnClickListener(v -> openRepoUrl());
        aboutBox.addView(repoLink);
        TextView aboutDesc = label("开机自启一次读取车机能耗库，按指纹比对后上传坚果云；无常驻服务与轮询。非比亚迪官方应用，仅供个人车辆数据记录使用。",
                11.5f, SUB, false);
        aboutDesc.setPadding(0, dp(10), 0, 0);
        aboutBox.addView(aboutDesc);
        buildUpdateBox(aboutBox);

        LinearLayout stateBox = card("同步状态", null);
        statusView = label("", 12.5f, SUB, false);
        stateBox.addView(statusView);
        LinearLayout setupOutBox = card("同步提示", null);
        outputSetup = outputBox(setupOutBox);

        LinearLayout setupRight = new LinearLayout(this);
        setupRight.setOrientation(LinearLayout.VERTICAL);
        setupRight.addView(aboutBox);
        setupRight.addView(stateBox);
        setupRight.addView(setupOutBox);

        setupCol.addView(twoCols(setupLeft, setupRight, 1.25f, 0.75f));

        setContentView(root);
        tabTrips.setOnClickListener(v -> switchPage(PAGE_TRIPS));
        tabSetup.setOnClickListener(v -> switchPage(PAGE_SETUP));
        switchPage(PAGE_TRIPS);
    }

    /** 坚果云账号密码弹窗：密码默认隐藏，点击小眼睛切换明文。 */
    private void showCloudDialog() {
        WebDavSync.Config cfg = WebDavSync.load(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), dp(4));
        box.addView(label("请填写坚果云「应用密码」，不是登录密码", 12f, SUB, false));

        EditText serverEdit = field("服务器", cfg.server, false);
        EditText accountEdit = field("账号（邮箱）", cfg.account, false);
        box.addView(serverEdit);
        box.addView(accountEdit);

        // 密码行：输入框 + 小眼睛（系统内置眼睛图标）
        LinearLayout pwdWrap = new LinearLayout(this);
        pwdWrap.setOrientation(LinearLayout.HORIZONTAL);
        pwdWrap.setGravity(Gravity.CENTER_VERTICAL);
        pwdWrap.setBackground(stroke(CARD, LINE, 10f));
        LinearLayout.LayoutParams wrapLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        wrapLp.topMargin = dp(8);
        pwdWrap.setLayoutParams(wrapLp);

        EditText pwdEdit = new EditText(this);
        pwdEdit.setHint("应用密码");
        pwdEdit.setText(cfg.password);
        pwdEdit.setTextSize(14f);
        pwdEdit.setTextColor(TEXT);
        pwdEdit.setHintTextColor(SUB);
        pwdEdit.setSingleLine(true);
        pwdEdit.setPadding(dp(12), dp(10), 0, dp(10));
        pwdEdit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        pwdEdit.setBackground(null);
        pwdWrap.addView(pwdEdit, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        ImageView eye = new ImageView(this);
        eye.setImageResource(android.R.drawable.ic_menu_view);
        eye.setColorFilter(SUB);
        eye.setPadding(dp(10), dp(10), dp(10), dp(10));
        eye.setContentDescription("显示密码");
        int eyeSize = dp(42);
        pwdWrap.addView(eye, new LinearLayout.LayoutParams(eyeSize, eyeSize));
        final boolean[] visible = {false};
        eye.setOnClickListener(v -> {
            visible[0] = !visible[0];
            pwdEdit.setInputType(InputType.TYPE_CLASS_TEXT | (visible[0]
                    ? InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                    : InputType.TYPE_TEXT_VARIATION_PASSWORD));
            pwdEdit.setSelection(pwdEdit.length());
            eye.setColorFilter(visible[0] ? ACCENT : SUB);
            eye.setContentDescription(visible[0] ? "隐藏密码" : "显示密码");
        });
        box.addView(pwdWrap);

        EditText pathEdit = field("保存位置", cfg.remotePath, false);
        box.addView(pathEdit);

        new AlertDialog.Builder(this)
                .setTitle("配置坚果云")
                .setView(box)
                .setPositiveButton("保存", (d, w) -> saveCloud(
                        serverEdit.getText().toString(),
                        accountEdit.getText().toString(),
                        pwdEdit.getText().toString(),
                        pathEdit.getText().toString()))
                .setNeutralButton("测试连接", (d, w) -> {
                    saveCloud(serverEdit.getText().toString(),
                            accountEdit.getText().toString(),
                            pwdEdit.getText().toString(),
                            pathEdit.getText().toString());
                    background(() -> {
                        try { return WebDavSync.test(WebDavSync.load(this)); }
                        catch (Exception e) { return "连接失败：" + e.getMessage(); }
                    });
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void saveCloud(String server, String account, String password, String path) {
        WebDavSync.save(this, server, account, password, path);
        setOutput("已保存云端备份设置");
        refreshStatus();
    }

    private TextView tab(String text) {
        TextView tv = label(text, 14f, SUB, true);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(0, dp(8), 0, dp(8));
        return tv;
    }

    private void switchPage(int page) {
        boolean trips = page == PAGE_TRIPS;
        scrollTrips.setVisibility(trips ? View.VISIBLE : View.GONE);
        scrollSetup.setVisibility(trips ? View.GONE : View.VISIBLE);
        tabTrips.setTextColor(trips ? TEXT : SUB);
        tabTrips.setBackground(trips ? round(CARD, 9f) : null);
        tabSetup.setTextColor(trips ? SUB : TEXT);
        tabSetup.setBackground(trips ? null : round(CARD, 9f));
        // 首次进入设置页时静默检查一次更新（参考 LX-N-MUSIC-PLUS 关于页逻辑）
        if (!trips && !updateQuietChecked) {
            updateQuietChecked = true;
            checkUpdate(true);
        }
    }

    private TextView outputBox(LinearLayout parent) {
        TextView tv = label("就绪", 13f, TEXT, false);
        tv.setPadding(dp(12), dp(10), dp(12), dp(10));
        tv.setBackground(round(BG, 10f));
        parent.addView(tv);
        return tv;
    }

    /** 合计四格：横屏一行，竖屏两行两列。 */
    private void buildSumCells(LinearLayout sumGrid, boolean wide) {
        String[] titles = {"总公里数", "总耗时", "总耗电", "总耗油"};
        TextView[] out = new TextView[4];
        for (int k = 0; k < 4; k++) {
            if (wide ? k == 0 : k % 2 == 0) {
                LinearLayout line = row();
                line.setPadding(0, dp(10), 0, 0);
                sumGrid.addView(line);
            }
            LinearLayout line = (LinearLayout) sumGrid.getChildAt(sumGrid.getChildCount() - 1);
            out[k] = sumCell(line, titles[k], "—");
        }
        sumKm = out[0];
        sumDur = out[1];
        sumKwh = out[2];
        sumFuel = out[3];
    }

    private TextView sumCell(LinearLayout parent, String title, String value) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.addView(label(title, 10.5f, SUB, false));
        TextView v = label(value, 15.5f, TEXT, true);
        v.setPadding(0, dp(3), 0, 0);
        box.addView(v);
        parent.addView(box, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return v;
    }

    private String fmtDuration(long ms) {
        if (ms <= 0) return "—";
        long min = ms / 60000;
        if (min < 1) return "不到1分钟";
        return min >= 60 ? (min / 60) + "小时" + (min % 60) + "分" : min + "分钟";
    }

    private void background(Callable<String> job) {
        setOutput("处理中…");
        new Thread(() -> {
            String result;
            try { result = job.call(); }
            catch (Exception e) { result = "异常：" + e.getMessage(); }
            final String r = result;
            runOnUiThread(() -> setOutput(r));
        }, "car-trip-ui").start();
    }

    private void runCompare(boolean fromBoot) {
        background(() -> {
            SyncOnce.Outcome o = SyncOnce.run(this, fromBoot);
            refreshStatusOnUi();
            TripDataSource.Result r = TripDataSource.scan(this);
            cachedTrips = r.trips;
            shownCount = PAGE_SIZE;
            runOnUiThread(() -> {
                renderTrips();
                renderStats();
            });
            return o.message + (o.diag.isEmpty() ? "" : "\n\n诊断：\n" + o.diag);
        });
    }

    private void setOutput(String s) {
        if (outputSetup != null) outputSetup.setText(s);
    }

    private void refreshStatus() {
        if (statusView == null) return;
        WebDavSync.Config cfg = WebDavSync.load(this);
        boolean cfgOk = cfg.isReady();
        cloudSummary.setText(cfgOk
                ? "已配置：" + cfg.account + "\n保存位置：" + cfg.remotePath
                : "尚未配置坚果云，行程只在本机显示");

        int trips = AutostartState.getSyncCount(this);
        statusView.setText("上次同步：" + AutostartState.fmt(AutostartState.getSyncAt(this))
                + "\n同步情况：" + (TextUtils.isEmpty(AutostartState.getSyncResult(this))
                        ? "尚未同步" : AutostartState.getSyncResult(this))
                + "\n本次读取：" + (trips < 0 ? "未读取" : trips + " 条行程"));
        renderPermList();
    }

    /** 权限列表行：与手机版一致的浅灰圆角小条，上排标题+状态、下排说明+按钮。 */
    private void renderPermList() {
        if (permContainer == null) return;
        permContainer.removeAllViews();
        boolean perm = TripDataSource.hasStoragePermission(this);
        int hits = AutostartState.getHitsReal(this);
        int totalHits = AutostartState.getHits(this);
        permContainer.addView(permItem("文件访问权限",
                "读取车机 energydata 里的历史行程",
                perm ? "已授权" : "未授权", perm ? GREEN : RED,
                perm ? "重新设置" : "去开启", !perm,
                () -> setOutput(AutostartHelper.openManageExternalStorage(this))));
        permContainer.addView(permItem("开机自启",
                "车机开机后自动读取并同步一次",
                hits > 0 ? "已生效 " + hits + " 次" : "待验证", hits > 0 ? GREEN : ORANGE,
                "去设置", false,
                () -> setOutput(AutostartHelper.openAutostartSettings(this))));
        permContainer.addView(permItem("开机广播自检",
                "模拟一次开机广播验证链路 · 累计 " + totalHits + " 次",
                hits > 0 ? "已命中" : "未验证", hits > 0 ? GREEN : SUB,
                "发送", false, () -> {
                    setOutput(AutostartHelper.selfTest(this));
                    runOnUiThread(this::renderPermList);
                }));
        permContainer.addView(permItem("手动选择记录文件",
                "自动找不到数据库时，手动指定 .db 文件",
                "备用方式", SUB,
                "选择", false, this::pickDb));
        permContainer.addView(permItem("诊断信息",
                "查看数据库路径、表结构与读取详情",
                "排查用", SUB,
                "查看", false,
                () -> background(() -> TripDataSource.scan(this).diag.toString())));
    }

    private View permItem(String title, String desc, String state, int stateColor,
                          String actionText, boolean primary, Runnable action) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(round(SOFT, 10f));
        box.setPadding(dp(12), dp(9), dp(12), dp(9));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(8);
        box.setLayoutParams(lp);
        LinearLayout top = row();
        top.addView(label(title, 13.5f, TEXT, true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        top.addView(label(state, 12f, stateColor, true));
        box.addView(top);
        LinearLayout bottom = row();
        bottom.setPadding(0, dp(4), 0, 0);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        dlp.rightMargin = dp(8);
        bottom.addView(label(desc, 11.5f, SUB, false), dlp);
        bottom.addView(smallAction(actionText, primary, action));
        box.addView(bottom);
        return box;
    }

    private TextView smallAction(String text, boolean primary, Runnable action) {
        TextView tv = label(text, 12.5f, primary ? Color.WHITE : ACCENT, true);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(14), dp(8), dp(14), dp(8));
        if (primary) tv.setBackground(round(ACCENT, 10f));
        tv.setOnClickListener(v -> action.run());
        return tv;
    }

    private void pickDb() {
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            startActivityForResult(i, REQ_PICK_DB);
        } catch (Exception e) {
            setOutput("无法打开文件选择器：" + e.getMessage());
        }
    }

    private void refreshStatusOnUi() { runOnUiThread(this::refreshStatus); }

    private void showLocalTrips() {
        background(() -> {
            TripDataSource.Result r = TripDataSource.scan(this);
            cachedTrips = r.trips;
            shownCount = PAGE_SIZE;
            runOnUiThread(() -> {
                renderTrips();
                renderStats();
            });
            return r.diag.toString();
        });
    }

    private void renderStats() {
        if (sumKm == null) return;
        double km = 0, kwh = 0, fuel = 0;
        long durMs = 0;
        long firstMs = Long.MAX_VALUE;
        for (TripRecord t : cachedTrips) {
            if (!Double.isNaN(t.km)) km += t.km;
            if (!Double.isNaN(t.kwh)) kwh += t.kwh;
            if (!Double.isNaN(t.fuelL)) fuel += t.fuelL;
            if (t.endMs > t.startMs) durMs += (t.endMs - t.startMs);
            if (t.startMs > 0 && t.startMs < firstMs) firstMs = t.startMs;
        }
        sinceHint.setText(firstMs == Long.MAX_VALUE ? ""
                : "统计自 " + new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(new Date(firstMs)));
        sumKm.setText(String.format(Locale.CHINA, "%.1f km", km));
        sumDur.setText(fmtDuration(durMs));
        sumKwh.setText(String.format(Locale.CHINA, "%.1f 度", kwh));
        sumFuel.setText(String.format(Locale.CHINA, "%.1f L", fuel));
    }

    private void renderTrips() {
        if (tripList == null) return;
        tripList.removeAllViews();
        if (cachedTrips.isEmpty()) {
            tripCountHint.setText("暂无行程记录");
            tripList.addView(label("可在「设置」页检查权限或手动选择记录文件。", 12.5f, SUB, false));
            moreBtn.setVisibility(View.GONE);
            return;
        }
        int n = Math.min(cachedTrips.size(), shownCount);
        tripCountHint.setText("共 " + cachedTrips.size() + " 次行程 · 显示最近 " + n + " 次");
        for (int i = 0; i < n; i++) {
            if (i > 0) {
                View sep = new View(this);
                sep.setBackgroundColor(LINE);
                tripList.addView(sep, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
            }
            tripList.addView(tripItem(cachedTrips.get(i), cachedTrips.size() - i));
        }
        moreBtn.setVisibility(n < cachedTrips.size() ? View.VISIBLE : View.GONE);
        moreBtn.setText("显示更多行程（还有 " + (cachedTrips.size() - n) + " 次）");
    }

    /** 紧凑行程行：序号 + 日期 + 里程一行，起止时间/耗时/耗电合并一行小字。 */
    private View tripItem(TripRecord t, int seq) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(10), dp(7), dp(10), dp(7));

        SimpleDateFormat dayFmt = new SimpleDateFormat("M月d日", Locale.CHINA);
        SimpleDateFormat hmFmt = new SimpleDateFormat("HH:mm", Locale.CHINA);
        LinearLayout top = row();
        top.addView(label("#" + seq, 11.5f, SUB, false));
        LinearLayout.LayoutParams dayLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        dayLp.leftMargin = dp(6);
        top.addView(label(dayFmt.format(new Date(t.startMs)), 13.5f, TEXT, true), dayLp);
        String km = Double.isNaN(t.km) ? "—" : String.format(Locale.CHINA, "%.1f km", t.km);
        top.addView(label(km, 15f, ACCENT, true));
        box.addView(top);

        String start = hmFmt.format(new Date(t.startMs));
        String end = t.endMs > t.startMs ? hmFmt.format(new Date(t.endMs)) : "—";
        String dur = fmtDuration(t.endMs - t.startMs);
        String kwh = Double.isNaN(t.kwh) ? "—" : String.format(Locale.CHINA, "%.2f 度", t.kwh);
        StringBuilder sb = new StringBuilder();
        sb.append(start).append(" - ").append(end)
          .append("   ·   ").append(dur)
          .append("   ·   ").append(kwh);
        if (!Double.isNaN(t.fuelL) && t.fuelL > 0.001) {
            sb.append("   ·   ").append(String.format(Locale.CHINA, "%.2f L", t.fuelL));
        }
        TextView detail = label(sb.toString(), 11.5f, SUB, false);
        detail.setPadding(0, dp(2), 0, 0);
        box.addView(detail);
        return box;
    }
}
