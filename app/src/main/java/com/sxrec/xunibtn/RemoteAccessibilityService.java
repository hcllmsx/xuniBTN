package com.sxrec.xunibtn;

import android.accessibilityservice.AccessibilityService;
import android.app.KeyguardManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;
import android.widget.Toast;

public final class RemoteAccessibilityService extends AccessibilityService
        implements SharedPreferences.OnSharedPreferenceChangeListener {
    private static RemoteAccessibilityService instance;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private SettingsStore settings;
    private OverlayController overlay;
    private RootInjector rootInjector;
    private String lastError = "";
    private boolean registeredReceiver;
    private long lastToast;
    private final Runnable refresh = () -> { if (overlay != null) overlay.update(false); };
    private final BroadcastReceiver screenReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) overlay.hide();
            else overlay.update(true);
        }
    };

    public static RemoteAccessibilityService getInstance() { return instance; }
    public boolean isOverlayShowing() { return overlay != null && overlay.isShowing(); }
    public String getLastError() { return lastError; }

    public int registeredDirectionCount() {
        // 方向全局动作自 Android 13 起才存在；旧系统返回 -1，界面与测试据此跳过相关判定。
        if (Build.VERSION.SDK_INT < 33) return -1;
        return (int) getSystemActions().stream().filter(action -> action.getId() >= GLOBAL_ACTION_DPAD_UP
                && action.getId() <= GLOBAL_ACTION_DPAD_CENTER).count();
    }

    /**
     * 状态卡标题的 Root 通道状态标记；Android 13+ 走系统方向键、无需 root，返回空串。
     * 采用基础符号 ✓/?/✗ 而非彩色表情，避免 Android 4.x 老系统字体缺失渲染成方块。
     */
    public String rootBadge() {
        if (Build.VERSION.SDK_INT >= 33 || rootInjector == null) return "";
        switch (rootInjector.state()) {
            case RootInjector.STATE_READY:
                return "Root ✓";
            case RootInjector.STATE_BLOCKED:
                return "Root ✗";
            default:
                return "Root ?";
        }
    }

    /** 供设置页主动发起 root 探测；结果经回调回报，并反映在 rootBadge() 与每秒状态刷新里。 */
    public void requestRootProbe(RootInjector.CheckListener listener) {
        if (rootInjector == null) {
            if (listener != null) listener.onChecked(false);
            return;
        }
        rootInjector.check(listener);
    }

    @Override protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
        if (settings == null) {
            settings = new SettingsStore(this);
            settings.prefs.registerOnSharedPreferenceChangeListener(this);
            overlay = new OverlayController(this, settings);
            rootInjector = new RootInjector(denied -> reportError(denied
                    ? "root 授权未放行，方向键无法发送；请在超级用户授权中允许后重试。"
                    : "此系统未开放方向键注入：需已 root 并授权的设备才能使用方向键（返回键不受影响）。", null));
            IntentFilter filter = new IntentFilter(Intent.ACTION_SCREEN_OFF);
            filter.addAction(Intent.ACTION_SCREEN_ON);
            filter.addAction(Intent.ACTION_USER_PRESENT);
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(screenReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
            } else {
                registerReceiver(screenReceiver, filter);
            }
            registeredReceiver = true;
        }
        overlay.update(true);
    }

    boolean canDisplay() {
        PowerManager power = (PowerManager) getSystemService(POWER_SERVICE);
        KeyguardManager keyguard = (KeyguardManager) getSystemService(KEYGUARD_SERVICE);
        // isInteractive 自 4.4W 起可用，更早系统退回 isScreenOn。
        boolean interactive = Build.VERSION.SDK_INT >= 20 ? power.isInteractive() : power.isScreenOn();
        return interactive && !keyguard.isKeyguardLocked();
    }

    void sendRemoteAction(int action) {
        if (!canDisplay()) return;
        // 方向全局动作（GLOBAL_ACTION_DPAD_*）自 Android 13 才加入无障碍服务；
        // 旧系统没有方向注入的系统接口，方向键交给 root 通道，返回键仍走系统接口（4.1 起可用）。
        if (action != GLOBAL_ACTION_BACK && Build.VERSION.SDK_INT < 33) {
            if (rootInjector == null) return;
            if (BuildConfig.DEBUG) Log.d("xuniBTN.Key", "root inject " + actionName(action));
            rootInjector.sendKey(keyCodeOf(action));
            return;
        }
        try {
            boolean accepted = performGlobalAction(action);
            // debug 构建记录注入结果，配合 `adb logcat -s xuniBTN.Key` 排查各系统派发差异。
            if (BuildConfig.DEBUG)
                Log.d("xuniBTN.Key", "performGlobalAction(" + actionName(action) + ") accepted=" + accepted);
            if (accepted) lastError = "";
            else reportError("系统未接受按键，请检查无障碍服务或重新开启服务。", null);
        } catch (SecurityException | IllegalStateException error) {
            reportError("按键发送失败，请重新开启无障碍服务。", error);
        }
    }

    private static int keyCodeOf(int action) {
        switch (action) {
            case GLOBAL_ACTION_DPAD_UP: return KeyEvent.KEYCODE_DPAD_UP;
            case GLOBAL_ACTION_DPAD_RIGHT: return KeyEvent.KEYCODE_DPAD_RIGHT;
            case GLOBAL_ACTION_DPAD_DOWN: return KeyEvent.KEYCODE_DPAD_DOWN;
            case GLOBAL_ACTION_DPAD_LEFT: return KeyEvent.KEYCODE_DPAD_LEFT;
            case GLOBAL_ACTION_DPAD_CENTER: return KeyEvent.KEYCODE_DPAD_CENTER;
            default: throw new IllegalArgumentException("Not a direction action");
        }
    }

    private static String actionName(int action) {
        switch (action) {
            case GLOBAL_ACTION_DPAD_UP: return "DPAD_UP";
            case GLOBAL_ACTION_DPAD_RIGHT: return "DPAD_RIGHT";
            case GLOBAL_ACTION_DPAD_DOWN: return "DPAD_DOWN";
            case GLOBAL_ACTION_DPAD_LEFT: return "DPAD_LEFT";
            case GLOBAL_ACTION_DPAD_CENTER: return "DPAD_CENTER";
            case GLOBAL_ACTION_BACK: return "BACK";
            default: return Integer.toString(action);
        }
    }

    void clearOverlayError() { lastError = ""; }

    void reportError(String message, Exception error) {
        lastError = message;
        if (overlay != null) overlay.cancelPresses();
        if (error != null) Log.e("xuniBTN", message, error);
        if (SystemClock.elapsedRealtime() - lastToast > 3500) {
            Toast.makeText(this, message, Toast.LENGTH_LONG).show();
            lastToast = SystemClock.elapsedRealtime();
        }
    }

    @Override public void onSharedPreferenceChanged(SharedPreferences shared, String key) {
        if (key != null && (key.endsWith("_x") || key.endsWith("_y"))) return;
        handler.removeCallbacks(refresh);
        handler.post(refresh);
    }

    @Override public void onConfigurationChanged(Configuration configuration) {
        super.onConfigurationChanged(configuration);
        if (overlay != null) overlay.update(true);
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {}
    @Override public void onInterrupt() { if (overlay != null) overlay.cancelPresses(); }

    private void release() {
        handler.removeCallbacksAndMessages(null);
        if (overlay != null) overlay.hide();
        if (rootInjector != null) rootInjector.close();
        if (settings != null) settings.prefs.unregisterOnSharedPreferenceChangeListener(this);
        if (registeredReceiver) unregisterReceiver(screenReceiver);
        registeredReceiver = false;
        settings = null;
        overlay = null;
        rootInjector = null;
        if (instance == this) instance = null;
    }

    @Override public boolean onUnbind(Intent intent) {
        release();
        return super.onUnbind(intent);
    }

    @Override public void onDestroy() {
        release();
        super.onDestroy();
    }
}
