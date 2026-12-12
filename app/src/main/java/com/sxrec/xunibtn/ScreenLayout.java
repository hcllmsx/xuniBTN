package com.sxrec.xunibtn;

import android.content.Context;
import android.graphics.Insets;
import android.graphics.Rect;
import android.os.Build;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.WindowManager;
import android.view.WindowInsets;
import android.view.WindowMetrics;

/**
 * 屏幕安全区域与朝向的统一计算：悬浮窗定位与自动化测试都按本类结果进行，防止两套口径漂移。
 * API 30+ 用 WindowMetrics 精确扣除系统栏与刘海；旧系统回退 Display 的可用区域，
 * 由悬浮窗自身留白，这在 4.x 设备上等价于状态栏、导航栏外的工作区。
 */
final class ScreenLayout {
    private ScreenLayout() {}

    static WindowManager windowManager(Context context) {
        return (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
    }

    static Rect safeBounds(Context context) {
        WindowManager manager = windowManager(context);
        if (Build.VERSION.SDK_INT >= 30) {
            WindowMetrics metrics = manager.getCurrentWindowMetrics();
            Rect bounds = metrics.getBounds();
            Insets insets = metrics.getWindowInsets().getInsetsIgnoringVisibility(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            return new Rect(insets.left + Ui.dp(context, 6), insets.top + Ui.dp(context, 6),
                    bounds.width() - insets.right - Ui.dp(context, 6),
                    bounds.height() - insets.bottom - Ui.dp(context, 6));
        }
        Display display = manager.getDefaultDisplay();
        DisplayMetrics metrics = new DisplayMetrics();
        display.getMetrics(metrics);
        int pad = Ui.dp(context, 6);
        return new Rect(pad, pad, metrics.widthPixels - pad, metrics.heightPixels - pad);
    }

    static String orientationOf(Rect bounds) {
        return bounds.width() > bounds.height() ? "landscape" : "portrait";
    }
}
