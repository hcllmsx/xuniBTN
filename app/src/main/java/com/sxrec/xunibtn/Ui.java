package com.sxrec.xunibtn;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.concurrent.atomic.AtomicInteger;

public final class Ui {
    public static final int BG = Color.rgb(16, 20, 18);
    public static final int SURFACE = Color.rgb(27, 34, 29);
    public static final int BORDER = Color.rgb(51, 62, 53);
    public static final int TEXT = Color.rgb(242, 246, 238);
    public static final int MUTED = Color.rgb(160, 177, 163);
    public static final int ACCENT = Color.rgb(213, 245, 129);
    public static final int INK = Color.rgb(29, 43, 22);

    // 与 View.generateViewId()（API 17）相同的值域，供 Android 4.1–4.2 无该 API 时分配动态控件 id。
    private static final AtomicInteger NEXT_ID = new AtomicInteger(0x00FF0000);

    private Ui() {}
    public static int dp(Context c, float n) {
        return Math.round(n * c.getResources().getDisplayMetrics().density);
    }
    public static GradientDrawable shape(Context c, int color, int radius, boolean border) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(c, radius));
        if (border) d.setStroke(dp(c, 1), BORDER);
        return d;
    }
    /** 点击反馈：5.0+ 用涟漪，旧系统退化为按下变深色的状态列表。 */
    public static Drawable pressable(Context c, int mask, int surface, int radius, boolean border) {
        GradientDrawable base = shape(c, surface, radius, border);
        if (Build.VERSION.SDK_INT >= 21) {
            return new RippleDrawable(ColorStateList.valueOf(mask), base, null);
        }
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[] {android.R.attr.state_pressed}, shape(c, darker(surface), radius, border));
        states.addState(new int[] {}, base);
        return states;
    }

    /**
     * 透明主体的点击反馈：用于深色工具条上的按钮。第三个参数是涟漪遮罩而非可见内容
     * （RippleDrawable(content=null, mask=shape)，仅约束涟漪范围），平时按钮完全透出
     * 底下的深色条；旧系统退化为按下时叠一层半透明色。
     */
    public static Drawable ghostPressable(Context c, int ripple, int radius) {
        if (Build.VERSION.SDK_INT >= 21) {
            return new RippleDrawable(ColorStateList.valueOf(ripple), null,
                    shape(c, 0xFFFFFFFF, radius, false));
        }
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[] {android.R.attr.state_pressed}, shape(c, ripple, radius, false));
        states.addState(new int[] {}, new ColorDrawable(0));
        return states;
    }
    private static int darker(int color) {
        int r = (int) (((color >> 16) & 0xFF) * 0.82f);
        int g = (int) (((color >> 8) & 0xFF) * 0.82f);
        int b = (int) ((color & 0xFF) * 0.82f);
        return (color & 0xFF000000) | (r << 16) | (g << 8) | b;
    }
    public static TextView text(Context c, String value, int sp, int color, boolean bold) {
        TextView v = new TextView(c);
        v.setText(value);
        v.setTextSize(sp);
        v.setTextColor(color);
        v.setGravity(Gravity.CENTER_VERTICAL);
        if (Build.VERSION.SDK_INT >= 21) v.setFontFeatureSettings("kern");
        if (bold) v.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return v;
    }
    public static Button button(Context c, String label, boolean primary) {
        Button v = new Button(c);
        v.setText(label);
        v.setTextSize(16);
        v.setAllCaps(false);
        v.setTextColor(primary ? INK : TEXT);
        v.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        v.setMinHeight(dp(c, 52));
        v.setMinimumHeight(dp(c, 52));
        v.setPadding(dp(c, 16), dp(c, 10), dp(c, 16), dp(c, 10));
        v.setBackground(pressable(c, 0x335F7942, primary ? ACCENT : SURFACE, 16, !primary));
        return v;
    }
    public static LinearLayout column(Context c) {
        LinearLayout v = new LinearLayout(c);
        v.setOrientation(LinearLayout.VERTICAL);
        return v;
    }
    public static int uniqueId() {
        for (;;) {
            int current = NEXT_ID.get();
            int next = current >= 0x00FFFFFF ? 0x00FF0000 : current + 1;
            if (NEXT_ID.compareAndSet(current, next)) return current;
        }
    }
}
