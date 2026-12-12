package com.sxrec.xunibtn;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Insets;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

public final class MainActivity extends Activity implements UpdateChecker.Listener {
    private static final String BILIBILI_URL = "https://space.bilibili.com/255947051";
    private SettingsStore settings;
    private UpdateChecker updateChecker;
    private String versionName;
    private final Handler main = new Handler(Looper.getMainLooper());
    private boolean resumed;
    private boolean syncing;
    private boolean listening;
    private ScrollView page;
    private TextView statusTitle;
    private TextView statusDescription;
    private Button primaryButton;
    private Button collapseButton;
    private Button updateButton;
    private SeekBar sizeSlider;
    private SeekBar opacitySlider;
    private SeekBar intervalSlider;
    private TextView sizeLabel;
    private TextView opacityLabel;
    private TextView intervalLabel;
    private Switch repeatSwitch;
    private Switch hapticSwitch;
    private AlertDialog currentDialog;
    private UpdateChecker.Result pendingUpdate;
    private boolean pendingManual;

    private final SharedPreferences.OnSharedPreferenceChangeListener preferencesListener =
            (preferences, key) -> {
                if (!activityGone()) syncSettings();
            };

    private final Runnable statusPoll = new Runnable() {
        @Override public void run() {
            if (!resumed || isFinishing() || activityGone()) return;
            refreshStatus();
            main.postDelayed(this, 1000);
        }
    };

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        settings = new SettingsStore(this);
        versionName = installedVersion();
        updateChecker = new UpdateChecker(versionName, this);
        if (Build.VERSION.SDK_INT >= 30) {
            // 旧系统沿用主题默认边到边行为，状态栏/导航栏颜色由 styles-v21 主题提供。
            getWindow().setDecorFitsSystemWindows(false);
        }
        buildPage();
        applyBarAppearance();
    }

    private void applyBarAppearance() {
        if (Build.VERSION.SDK_INT < 30) return;
        // The insets controller is only reachable once the window has a decor view.
        WindowInsetsController controller = getWindow().getDecorView().getWindowInsetsController();
        if (controller == null) return;
        controller.setSystemBarsAppearance(0,
                WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
    }

    private String installedVersion() {
        try {
            String version = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
            return version == null ? "未知版本" : version;
        } catch (PackageManager.NameNotFoundException ignored) {
            return "未知版本";
        }
    }

    private void buildPage() {
        Configuration configuration = getResources().getConfiguration();
        boolean twoColumns = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
                && configuration.screenWidthDp >= 840;
        int outer = dp(twoColumns ? 24 : 16);
        page = new ScrollView(this);
        page.setBackgroundColor(Ui.BG);
        page.setFillViewport(true);
        page.setClipToPadding(false);
        page.setPadding(0, 0, 0, 0);
        if (Build.VERSION.SDK_INT >= 30) {
            page.setOnApplyWindowInsetsListener((view, windowInsets) -> {
                Insets insets = windowInsets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout());
                view.setPadding(insets.left, insets.top, insets.right, insets.bottom);
                return windowInsets;
            });
        } else {
            // WindowInsets 现代取值仅 11+ 存在，旧系统交给 fitsSystemWindows 自动避让系统栏。
            page.setFitsSystemWindows(true);
        }
        LinearLayout content = Ui.column(this);
        content.setPadding(outer, dp(24), outer, dp(24));
        page.addView(content, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout brand = Ui.column(this);
        brand.addView(Ui.text(this, "虚拟按钮", 32, Ui.TEXT, true), matchWrap());
        add(brand, Ui.text(this, "xuniBTN / " + versionName, 16, Ui.MUTED, false), 6);
        header.addView(brand, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        Button help = button("帮助", false, this::showHelp);
        help.setMinWidth(dp(64));
        help.setMinimumWidth(dp(64));
        LinearLayout.LayoutParams helpParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        helpParams.leftMargin = dp(12);
        header.addView(help, helpParams);
        content.addView(header, matchWrap());

        LinearLayout columns = new LinearLayout(this);
        columns.setOrientation(twoColumns ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        columns.setBaselineAligned(false);
        add(content, columns, 24);
        LinearLayout left = Ui.column(this);
        LinearLayout right = Ui.column(this);
        if (twoColumns) {
            columns.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            LinearLayout.LayoutParams rightParams = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
            rightParams.leftMargin = dp(24);
            columns.addView(right, rightParams);
        } else {
            columns.addView(left, matchWrap());
            LinearLayout.LayoutParams rightParams = matchWrap();
            rightParams.topMargin = dp(16);
            columns.addView(right, rightParams);
        }
        int columnDp = twoColumns
                ? (configuration.screenWidthDp - 48 - 24) / 2
                : configuration.screenWidthDp - 32;
        // 双按钮并排约需 110dp/钮（16sp 六字按钮 + 边距）；更窄的屏（如 240dp 老平板/盒子）自动整行单按钮。
        boolean buttonsInline = columnDp - 40 >= 2 * 110 + 8;
        buildStatusCard(left);
        buildSettingsCard(right, buttonsInline);
        // 横屏宽屏双栏时，「关于」放在左栏原圆盘预览的位置；竖屏单栏时保持在设置之后、页面最底部。
        buildAboutCard(twoColumns ? left : right);
        setContentView(page);
        if (Build.VERSION.SDK_INT >= 20) page.requestApplyInsets();
        syncSettings();
        refreshUpdateButton();
    }

    private void buildStatusCard(LinearLayout parent) {
        LinearLayout card = card();
        card.addView(Ui.text(this, "悬浮遥控器", 16, Ui.MUTED, true), matchWrap());
        statusTitle = Ui.text(this, "读取服务状态", 24, Ui.ACCENT, true);
        if (Build.VERSION.SDK_INT >= 19) statusTitle.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        add(card, statusTitle, 12);
        statusDescription = paragraph("");
        add(card, statusDescription, 10);
        primaryButton = button("启用悬浮按钮", true, this::toggleOverlay);
        add(card, primaryButton, 20);
        parent.addView(card, matchWrap());
    }

    private void buildSettingsCard(LinearLayout parent, boolean inline) {
        LinearLayout card = card();
        card.addView(Ui.text(this, "软件设置", 22, Ui.TEXT, true), matchWrap());
        add(card, paragraph("更改立即保存，并应用到悬浮圆盘。"), 8);
        sizeLabel = label(card, "圆盘大小", 22);
        sizeSlider = slider(card, "size", 160, 320);
        opacityLabel = label(card, "透明度", 18);
        opacitySlider = slider(card, "opacity", 25, 100);
        repeatSwitch = settingSwitch("方向按住连发", "repeat");
        add(card, repeatSwitch, 16);
        add(card, paragraph("持续发送连续短按，不等于硬件遥控器的长按。"), 2);
        intervalLabel = label(card, "连发间隔", 18);
        intervalSlider = slider(card, "interval", 100, 350);
        hapticSwitch = settingSwitch("触感反馈", "haptic");
        add(card, hapticSwitch, 16);
        collapseButton = button("收起为小泡泡", false, () -> {
            settings.putBoolean("collapsed", !settings.collapsed());
            syncSettings();
        });
        Button resetButton = button("重置默认设置", false, () -> {
            settings.resetDefaults();
            syncSettings();
            toast("已恢复默认设置");
        });
        Button serviceButton = button("无障碍服务", false, () -> {
            if (accessibilityEnabled()) openServiceSettings();
            else showPermissionExplanation(false);
        });
        addPair(card, inline, 20, resetButton, collapseButton);
        if (Build.VERSION.SDK_INT < 33) {
            // 方向键在旧系统走 root 通道；提供手动入口提前完成授权检测，结果即时回报。
            Button rootButton = button("Root权限", false, () -> {
                RemoteAccessibilityService service = RemoteAccessibilityService.getInstance();
                if (service == null) {
                    toast("无障碍服务未连接，请先开启服务。");
                    return;
                }
                Toast.makeText(this, "正在检测 Root 通道…", Toast.LENGTH_SHORT).show();
                service.requestRootProbe(ready -> toast(ready
                        ? "Root 通道已就绪，方向键可用。"
                        : "未获得 Root 授权，方向键不可用；返回键不受影响。"));
            });
            addPair(card, inline, 10, serviceButton, rootButton);
        } else {
            addPair(card, inline, 10, serviceButton);
        }
        parent.addView(card, matchWrap());
    }

    private void buildAboutCard(LinearLayout parent) {
        LinearLayout card = card();
        card.addView(Ui.text(this, "关于 xuniBTN", 20, Ui.TEXT, true), matchWrap());
        TextView slogan = Ui.text(this, "把遥控器，放回屏幕上。", 24, Ui.ACCENT, true);
        slogan.setGravity(Gravity.CENTER);
        add(card, slogan, 12);
        TextView author = Ui.text(this, "作者：莫莫先生", 16, Ui.MUTED, false);
        author.setGravity(Gravity.CENTER);
        add(card, author, 4);
        Button repoButton = button("GitHub仓库", false,
                () -> openTrustedLink(UpdateChecker.REPOSITORY_URL));
        Button homeButton = button("B 站主页", false, () -> openTrustedLink(BILIBILI_URL));
        updateButton = button("检查更新", false, () -> {
            if (!updateChecker.check(true)) toast(UpdateChecker.FAILURE_MESSAGE);
            refreshUpdateButton();
        });
        add(card, buttonRow(repoButton, homeButton, updateButton), 16);
        add(parent, card, 16);
    }

    private LinearLayout card() {
        LinearLayout card = Ui.column(this);
        card.setPadding(dp(20), dp(20), dp(20), dp(20));
        card.setBackground(Ui.shape(this, Ui.SURFACE, 24, true));
        return card;
    }

    private TextView label(LinearLayout parent, String text, int margin) {
        TextView label = Ui.text(this, text, 18, Ui.TEXT, true);
        add(parent, label, margin);
        return label;
    }

    private SeekBar slider(LinearLayout parent, String key, int min, int max) {
        SeekBar seek = new SeekBar(this);
        seek.setId(Ui.uniqueId());
        // ProgressBar.setMin 自 API 26 才可用；统一改用偏移映射，各系统行为一致。
        seek.setMax(max - min);
        if (Build.VERSION.SDK_INT >= 21) {
            // 着色与分轨 API 自 5.0 起可用；旧系统保留 Holo 默认外观。
            seek.setSplitTrack(false);
            seek.setThumbTintList(controlTint(Ui.ACCENT, Ui.MUTED));
            seek.setProgressTintList(controlTint(Ui.ACCENT, Ui.MUTED));
            seek.setProgressBackgroundTintList(ColorStateList.valueOf(Ui.BORDER));
        }
        seek.setMinimumHeight(dp(48));
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (fromUser && !syncing) settings.putInt(key, progress + min);
            }
            @Override public void onStartTrackingTouch(SeekBar bar) {}
            @Override public void onStopTrackingTouch(SeekBar bar) {}
        });
        add(parent, seek, 2);
        return seek;
    }

    private Switch settingSwitch(String label, String key) {
        Switch control = new Switch(this);
        control.setText(label);
        control.setTextSize(18);
        control.setTextColor(Ui.TEXT);
        control.setMinHeight(dp(56));
        control.setPadding(0, dp(8), 0, dp(8));
        control.setSwitchPadding(dp(16));
        if (Build.VERSION.SDK_INT >= 23) {
            // 开关着色自 6.0 起；旧系统保留 Holo 默认外观。
            control.setThumbTintList(new ColorStateList(
                    new int[][] {new int[] {android.R.attr.state_checked}, new int[] {}},
                    new int[] {Ui.ACCENT, Ui.MUTED}));
            control.setTrackTintList(new ColorStateList(
                    new int[][] {new int[] {android.R.attr.state_checked}, new int[] {}},
                    new int[] {0xFF64744D, Ui.BORDER}));
        }
        control.setOnCheckedChangeListener((button, checked) -> {
            if (!syncing) settings.putBoolean(key, checked);
        });
        return control;
    }

    private ColorStateList controlTint(int enabled, int disabled) {
        return new ColorStateList(new int[][] {new int[] {-android.R.attr.state_enabled}, new int[] {}},
                new int[] {disabled, enabled});
    }

    private void syncSettings() {
        if (sizeSlider == null) return;
        syncing = true;
        try {
            // 滑条采用偏移映射（见 slider()），写入时统一减去各自下限。
            sizeSlider.setProgress(settings.size() - SettingsStore.MIN_SIZE);
            opacitySlider.setProgress(settings.opacity() - SettingsStore.MIN_OPACITY);
            intervalSlider.setProgress(settings.interval() - SettingsStore.MIN_INTERVAL);
            setText(sizeLabel, "圆盘大小 · " + settings.size() + " dp");
            setText(opacityLabel, "透明度 · " + settings.opacity() + "%");
            setText(intervalLabel, "连发间隔 · " + settings.interval() + " ms"
                    + (settings.repeat() ? "" : "（连发已关闭）"));
            // setLabelFor 自 API 17 起可用，旧系统跳过仅损失无障碍标注。
            if (Build.VERSION.SDK_INT >= 17) {
                sizeLabel.setLabelFor(sizeSlider.getId());
                opacityLabel.setLabelFor(opacitySlider.getId());
                intervalLabel.setLabelFor(intervalSlider.getId());
            }
            repeatSwitch.setChecked(settings.repeat());
            hapticSwitch.setChecked(settings.haptic());
            intervalSlider.setEnabled(settings.repeat());
            intervalLabel.setTextColor(settings.repeat() ? Ui.TEXT : Ui.MUTED);
        } finally {
            syncing = false;
        }
        refreshStatus();
    }

    private boolean accessibilityEnabled() {
        ComponentName target = new ComponentName(this, RemoteAccessibilityService.class);
        String enabled = Settings.Secure.getString(getContentResolver(),
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (enabled == null) return false;
        for (String entry : enabled.split(":")) {
            if (target.equals(ComponentName.unflattenFromString(entry))) return true;
        }
        return false;
    }

    private void refreshStatus() {
        if (statusTitle == null) return;
        RemoteAccessibilityService service = RemoteAccessibilityService.getInstance();
        boolean authorized = accessibilityEnabled();
        boolean showing = service != null && service.isOverlayShowing();
        String error = service == null ? "" : service.getLastError();
        boolean fault = error != null && !error.trim().isEmpty();
        String title;
        String description;
        String action;
        if (!authorized && service == null) {
            title = "无障碍未开启";
            description = "启用系统无障碍服务后，才能显示悬浮圆盘。授权由你在系统页面完成。";
            action = "启用悬浮按钮";
        } else if (service == null) {
            title = "正在连接";
            description = "系统中已开启服务，但当前尚未连接，不代表圆盘正在显示。"
                    + "若长时间未恢复，请检查系统服务开关和后台、省电限制。";
            action = settings.enabled() ? "取消显示请求" : "显示悬浮按钮";
        } else if (fault) {
            title = "服务故障";
            description = "当前悬浮层" + (showing ? "仍在显示。" : "未显示。") + "\n" + error
                    + "\n可先隐藏再显示重试，或检查系统服务设置。";
            action = showing || settings.enabled() ? "隐藏悬浮按钮" : "重新显示悬浮按钮";
        } else if (showing) {
            title = settings.collapsed() ? "收起状态" : "正在显示";
            description = settings.collapsed()
                    ? "小泡泡仍在屏幕上。可拖动它，轻点即可恢复圆盘。"
                    : "悬浮圆盘已显示。回到桌面并打开目标 TV 应用后使用。";
            action = "隐藏悬浮按钮";
        } else if (settings.enabled()) {
            title = "正在连接";
            description = "服务已连接，已请求显示，但尚未检测到悬浮圆盘。"
                    + "若持续不显示，可取消后重试，或查看系统服务设置。";
            action = "取消显示请求";
        } else {
            title = "已隐藏";
            description = "服务已连接，圆盘与小泡泡均未显示。点下方按钮可重新显示。";
            action = "显示悬浮按钮";
        }
        String badge = service == null ? "" : service.rootBadge();
        setText(statusTitle, badge.isEmpty() ? title : title + " · " + badge);
        setText(statusDescription, description);
        setText(primaryButton, action);
        setText(collapseButton, settings.collapsed() ? "重新展开圆盘" : "收起为小泡泡");
        collapseButton.setEnabled(showing);
        collapseButton.setAlpha(showing ? 1f : 0.5f);
    }

    private void toggleOverlay() {
        RemoteAccessibilityService service = RemoteAccessibilityService.getInstance();
        if (service == null && !accessibilityEnabled()) {
            showPermissionExplanation(true);
            return;
        }
        boolean showing = service != null && service.isOverlayShowing();
        // enabled is an intention, never proof that a live overlay exists.
        settings.putBoolean("enabled", !(showing || settings.enabled()));
        refreshStatus();
    }

    private void showPermissionExplanation(boolean enableAfterConsent) {
        showTextDialog("使用须知", "• 虚拟按钮通过 Android 无障碍服务显示悬浮遥控器，"
                        + "只在你操作时发送方向、确认和返回等系统按键。\n\n"
                        + "• 只有被控端应用支持遥控器响应时才会有用，否则本工具也控制不了的。\n\n"
                        + "• Android 12 及以下的系统里，方向键与确认键需要设备已获取 root 权限并授权后才能生效；"
                        + "返回键与悬浮遥控器本身不受影响。",
                "去系统设置", () -> {
                    if (enableAfterConsent) settings.putBoolean("enabled", true);
                    openServiceSettings();
                }, "暂不开启");
    }

    private void openServiceSettings() {
        // The details action is not exposed as a constant in the public API 34 SDK.
        Intent details = new Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS");
        details.putExtra(Intent.EXTRA_COMPONENT_NAME,
                new ComponentName(this, RemoteAccessibilityService.class));
        if (launch(details)) return;
        if (!launch(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))) {
            toast("无法打开系统设置，请在系统设置中手动查找无障碍服务。");
        }
    }

    private boolean launch(Intent intent) {
        try {
            startActivity(intent);
            return true;
        } catch (ActivityNotFoundException | SecurityException ignored) {
            return false;
        }
    }

    private void openTrustedLink(String url) {
        if (!UpdateChecker.REPOSITORY_URL.equals(url) && !UpdateChecker.RELEASE_URL.equals(url)
                && !BILIBILI_URL.equals(url)) return;
        if (!launch(new Intent(Intent.ACTION_VIEW, Uri.parse(url)))) {
            toast("未找到可打开链接的应用，请访问 " + url);
        }
    }

    private void showHelp() {
        showTextDialog("使用帮助", "• 启用悬浮按钮后，先回到桌面并打开需要操作的 TV 应用，"
                        + "再用悬浮圆盘操作。\n\n"
                        + "• 拖动圆盘顶部手柄可移动位置；圆盘下方依次提供返回、收起和设置。\n\n"
                        + "• 收起后的小泡泡也可拖动，轻点即可恢复圆盘。大小或位置不合适时，可点软件设置里的「重置默认设置」一键恢复。\n\n"
                        + "• 方向按住连发是连续短按，不是硬件遥控器的长按；可在设置中关闭或调整间隔。\n\n"
                        + "• 受 Android 和目标应用限制，不能保证任何界面都可操作；系统登记动作数量也不等于实际能力。\n\n"
                        + "• Android 12 及以下的系统里，方向键与确认键走 root 通道：首次点击时超级用户管理器会弹出授权请求，"
                        + "请选择允许；未 root 的设备无法发送方向键，返回键不受影响。\n\n"
                        + "• Android 13 及以上若无障碍开关灰色，可到系统应用详情的更多菜单，手动允许受限设置"
                        + "（仅部分机型存在此选项），再返回开启服务。\n\n"
                        + "• 厂商后台管理或省电策略可能中止服务，请按需手动调整后台、电池限制。"
                        + "本页会重新读取实际状态，已授权不代表服务仍在运行。\n\n"
                        + "• 隐藏只移除圆盘；如需彻底停用，请在系统无障碍设置关闭虚拟按钮服务。",
                "知道了", null, null);
    }

    @Override public void onUpdateResult(UpdateChecker.Result result, boolean manual) {
        if (isFinishing() || activityGone()) return;
        refreshUpdateButton();
        if (!manual && (!result.successful || !result.newer)) return;
        pendingUpdate = result;
        pendingManual = manual;
        showPendingUpdate();
    }

    private void refreshUpdateButton() {
        if (updateButton == null) return;
        // Remains clickable so a manual check can join a silent request and receive its result.
        setText(updateButton, updateChecker.isChecking() ? "正在检查更新…" : "检查更新");
    }

    private void showPendingUpdate() {
        if (!resumed || isFinishing() || activityGone() || currentDialog != null || pendingUpdate == null) return;
        UpdateChecker.Result result = pendingUpdate;
        boolean manual = pendingManual;
        pendingUpdate = null;
        if (!result.successful) {
            if (manual) showTextDialog("检查更新", UpdateChecker.FAILURE_MESSAGE,
                    "发布页", () -> openTrustedLink(UpdateChecker.RELEASE_URL), "关闭");
        } else if (result.newer) {
            showTextDialog("发现新版本 v" + result.version,
                    "当前版本：" + versionName + "\n\n" + result.notes
                            + "\n\n更新可稍后进行，下载将打开官方 GitHub 发布页。",
                    "前往下载", () -> openTrustedLink(UpdateChecker.RELEASE_URL), "以后再说");
        } else if (manual) {
            showTextDialog("检查更新", "当前已是最新版本（" + versionName + "）。",
                    "知道了", null, null);
        }
    }

    private void showTextDialog(String title, String message, String positive,
                                Runnable positiveAction, String negative) {
        if (!resumed || isFinishing() || activityGone() || currentDialog != null) return;
        TextView heading = Ui.text(this, title, 22, Ui.TEXT, true);
        heading.setPadding(dp(24), dp(24), dp(24), dp(12));
        ScrollView scroll = new ScrollView(this);
        TextView body = Ui.text(this, message, 17, Ui.TEXT, false);
        body.setLineSpacing(dp(5), 1f);
        body.setPadding(dp(24), dp(12), dp(24), dp(16));
        scroll.addView(body, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        AlertDialog.Builder builder = new AlertDialog.Builder(this)
                .setCustomTitle(heading).setView(scroll)
                .setPositiveButton(positive, (dialog, which) -> {
                    if (positiveAction != null) positiveAction.run();
                });
        if (negative != null) builder.setNegativeButton(negative, null);
        AlertDialog dialog = builder.create();
        currentDialog = dialog;
        dialog.setOnDismissListener(ignored -> {
            if (currentDialog == dialog) currentDialog = null;
            if (resumed) main.post(this::showPendingUpdate);
        });
        dialog.show();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(Ui.shape(this, Ui.SURFACE, 24, true));
        }
        for (int which : new int[] {AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE}) {
            Button button = dialog.getButton(which);
            if (button == null) continue;
            button.setTextColor(Ui.ACCENT);
            button.setTextSize(16);
            button.setAllCaps(false);
            button.setMinHeight(dp(48));
        }
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        if (!listening) {
            settings.prefs.registerOnSharedPreferenceChangeListener(preferencesListener);
            listening = true;
        }
        syncSettings();
        main.removeCallbacks(statusPoll);
        main.post(statusPoll);
        updateChecker.check(false);
        refreshUpdateButton();
        showPendingUpdate();
    }

    @Override protected void onPause() {
        resumed = false;
        main.removeCallbacks(statusPoll);
        if (listening) {
            settings.prefs.unregisterOnSharedPreferenceChangeListener(preferencesListener);
            listening = false;
        }
        super.onPause();
    }

    @Override public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        int previousScroll = page == null ? 0 : page.getScrollY();
        buildPage();
        page.post(() -> page.scrollTo(0, previousScroll));
    }

    @Override protected void onDestroy() {
        resumed = false;
        main.removeCallbacksAndMessages(null);
        if (listening) settings.prefs.unregisterOnSharedPreferenceChangeListener(preferencesListener);
        if (updateChecker != null) updateChecker.close();
        if (currentDialog != null) {
            currentDialog.setOnDismissListener(null);
            currentDialog.dismiss();
            currentDialog = null;
        }
        pendingUpdate = null;
        super.onDestroy();
    }

    private TextView paragraph(String text) {
        TextView view = Ui.text(this, text, 16, Ui.MUTED, false);
        view.setLineSpacing(dp(4), 1f);
        return view;
    }

    private Button button(String label, boolean primary, Runnable action) {
        Button button = Ui.button(this, label, primary);
        button.setOnClickListener(view -> action.run());
        return button;
    }

    /** 两个按钮并排等分或整行显示；极窄屏自动退化为整行单按钮，避免按钮文字换行。 */
    private void addPair(LinearLayout parent, boolean inline, int topMargin, Button... buttons) {
        if (inline) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int i = 0; i < buttons.length; i++) {
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
                if (i > 0) params.leftMargin = dp(8);
                row.addView(buttons[i], params);
            }
            add(parent, row, topMargin);
            return;
        }
        for (int i = 0; i < buttons.length; i++) add(parent, buttons[i], i == 0 ? topMargin : 10);
    }

    /** 把若干按钮排到同一行等分宽度；窄屏放不下时按钮文字自动折行。 */
    private LinearLayout buttonRow(Button... buttons) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < buttons.length; i++) {
            Button current = buttons[i];
            current.setTextSize(14);
            current.setPadding(dp(4), dp(10), dp(4), dp(10));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
            if (i > 0) params.leftMargin = dp(8);
            row.addView(current, params);
        }
        return row;
    }

    private int dp(float value) {
        return Ui.dp(this, value);
    }

    // Activity#isDestroyed 自 API 17 起可用，Android 4.1–4.2 以 isFinishing 近似判定。
    private boolean activityGone() {
        return Build.VERSION.SDK_INT >= 17 ? (isFinishing() || isDestroyed()) : isFinishing();
    }

    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private void add(LinearLayout parent, View child, int topMargin) {
        LinearLayout.LayoutParams params = matchWrap();
        params.topMargin = dp(topMargin);
        parent.addView(child, params);
    }

    private void setText(TextView view, String text) {
        if (view != null && !text.contentEquals(view.getText())) view.setText(text);
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }
}
