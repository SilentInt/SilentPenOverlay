package com.silentint.silentpen;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * 参数。笔形固定钢笔、颜色固定黑色、坐标固定按旋转换算。
 *
 * 两种模式：
 *   穿透 —— 遮罩不接收触摸，手指照常操作下层应用；抬笔后笔迹自动消失
 *   批注 —— 遮罩接收触摸，下层应用暂不响应；笔迹一直留着，手动清
 */
public final class PenConfig {

    public static final String PREFS = "pen_overlay_prefs";

    public static final int STYLE_PEN = 2;
    public static final int COLOR_BLACK = 0;

    public static final int MODE_PASS = 0;
    public static final int MODE_ANNOTATE = 1;

    public int penSize;
    public int penUpMs;
    public int mode;

    public static PenConfig load(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, 0);
        PenConfig c = new PenConfig();
        c.penSize = clamp(sp.getInt("pen_size", 3), 1, 30);
        c.penUpMs = clamp(sp.getInt("pen_up_ms", 2000), 300, 10000);
        c.mode = clamp(sp.getInt("mode", MODE_PASS), 0, 1);
        return c;
    }

    public static void saveInt(Context ctx, String key, int value) {
        ctx.getSharedPreferences(PREFS, 0).edit().putInt(key, value).apply();
    }

    public boolean isAnnotate() {
        return mode == MODE_ANNOTATE;
    }

    public String modeName() {
        return isAnnotate() ? "批注" : "穿透";
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
