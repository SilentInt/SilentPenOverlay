package com.silentint.silentpen;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.graphics.Rect;
import android.os.Binder;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;

/**
 * 全局笔迹服务。
 *
 * 一块全屏透明遮罩常驻最上层，笔迹的绘制区域直接绑在遮罩上，
 * 由墨水屏控制器自己画（厂商 by_hw_mgr），本应用不介入事件处理。
 *
 * 两种模式：
 *   穿透 —— 遮罩 FLAG_NOT_TOUCHABLE，手指照常操作下层；笔迹按时间自动消失
 *   批注 —— 遮罩接收触摸，下层暂不响应；笔迹一直保留，手动清
 */
public class PenOverlayService extends Service implements PenWatcher.Listener {

    private static final String TAG = "PenOverlay/Service";

    /** 与厂商记事本一致的绘制区域序号（HandWriteManager 的 mWritableAreaId = 10） */
    private static final int DRAW_AREA_INDEX = 10;

    public static final String ACTION_START = "com.silentint.silentpen.START";
    public static final String ACTION_STOP = "com.silentint.silentpen.STOP";
    public static final String ACTION_CLEAR = "com.silentint.silentpen.CLEAR";
    public static final String ACTION_TOGGLE_MODE = "com.silentint.silentpen.TOGGLE_MODE";

    public static volatile boolean running = false;
    public static volatile String status = "未启动";
    public static volatile String hwState = "";

    private PenConfig cfg;
    private FastDraw fd;
    private View mask;
    private WindowManager.LayoutParams maskLp;
    private WindowManager wm;
    private FloatingBar bar;
    private PenWatcher watcher;
    private Handler handler;
    private int screenW, screenH;

    private final Runnable clearTask = new Runnable() {
        @Override
        public void run() {
            clearInk();
        }
    };

    /**
     * 抬笔清屏的兜底：读不到笔事件时，按「抬笔清屏」的时间间隔持续清理。
     * 收不到抬笔就只能这样近似——笔离开后最多等这么久，笔迹一定被清掉。
     * 有 root 时 PenWatcher 会正常工作并移除该兜底，避免落笔期间被定时清掉。
     */
    private final Runnable fallbackClear = new Runnable() {
        @Override
        public void run() {
            if (cfg != null && !cfg.isAnnotate()) {
                clearInk();
                handler.postDelayed(this, cfg.penUpMs);
            }
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        handler = new Handler(Looper.getMainLooper());
        wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        startForeground(1, buildNotification());
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? ACTION_START : intent.getAction();
        if (ACTION_START.equals(action)) {
            startOverlay();
        } else if (ACTION_STOP.equals(action)) {
            stopOverlay();
            stopSelf();
        } else if (ACTION_CLEAR.equals(action)) {
            clearInk();
        } else if (ACTION_TOGGLE_MODE.equals(action)) {
            toggleMode();
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        stopOverlay();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    // ---------- 启停 ----------

    private void startOverlay() {
        if (running) {
            applyConfig();
            return;
        }
        cfg = PenConfig.load(this);

        Point p = new Point();
        wm.getDefaultDisplay().getRealSize(p);
        screenW = p.x;
        screenH = p.y;

        fd = FastDraw.connect();
        if (fd == null) {
            status = "找不到 by_hw_mgr，硬件笔迹层不可用";
            Log.e(TAG, status);
            return;
        }

        buildMask();
        applyHardware();
        registerStateListener();

        watcher = new PenWatcher(this);
        watcher.start();

        running = true;
        refreshStatusText();

        if (bar == null) {
            bar = new FloatingBar(this);
            bar.setOnAction(new FloatingBar.OnAction() {
                @Override
                public void onClear() {
                    clearInk();
                }

                @Override
                public void onStop() {
                    stopService(new Intent(PenOverlayService.this, PenOverlayService.class));
                }

                @Override
                public void onSize(int delta) {
                    PenConfig c = PenConfig.load(PenOverlayService.this);
                    int v = Math.max(1, Math.min(30, c.penSize + delta));
                    PenConfig.saveInt(PenOverlayService.this, "pen_size", v);
                    applyConfig();
                }

                @Override
                public void onToggleMode() {
                    toggleMode();
                }
            });
        }
        bar.show();
        Log.i(TAG, status);
    }

    private void toggleMode() {
        PenConfig c = PenConfig.load(this);
        PenConfig.saveInt(this, "mode",
                c.mode == PenConfig.MODE_PASS ? PenConfig.MODE_ANNOTATE : PenConfig.MODE_PASS);
        applyConfig();
    }

    /** 参数或模式变化：重建遮罩的可触摸性，重设笔迹层，重排清屏定时 */
    private void applyConfig() {
        handler.removeCallbacks(clearTask);
        handler.removeCallbacks(fallbackClear);
        cfg = PenConfig.load(this);
        if (fd == null) fd = FastDraw.connect();

        updateMaskTouchable();
        applyHardware();
        refreshStatusText();
        if (bar != null) bar.refresh();
        Log.i(TAG, status);
    }

    private void refreshStatusText() {
        status = "运行中 · " + cfg.modeName() + " · 笔宽" + cfg.penSize
                + (cfg.isAnnotate() ? " · 笔迹保留" : " · 抬笔" + cfg.penUpMs + "ms");
    }

    private void stopOverlay() {
        handler.removeCallbacks(clearTask);
        handler.removeCallbacks(fallbackClear);
        if (watcher != null) {
            watcher.stop();
            watcher = null;
        }
        if (fd != null) {
            if (stateListener != null) fd.unRegisterHwStateListener(stateListener);
            // 厂商 BynoteControler2 的关闭顺序：清空 → 锁定 → 移除区域 → 关闭 → 解锁进程
            fd.clearAll();
            fd.drawLock();
            fd.removeAllDrawArea();
            fd.drawDisable();
            fd.unLockHwProcess();
            fd = null;
        }
        if (mask != null) {
            try {
                wm.removeView(mask);
            } catch (Throwable ignored) {
            }
            mask = null;
        }
        if (bar != null) {
            bar.hide();
            bar = null;
        }
        running = false;
        status = "已停止";
    }

    // ---------- 遮罩 ----------

    private void buildMask() {
        if (mask != null) return;
        mask = new View(this);
        // 几乎全透明但仍占一个真实 surface，避免合成器把整块窗口优化掉
        mask.setBackgroundColor(0x01FFFFFF);

        maskLp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                Build.VERSION.SDK_INT >= 26
                        ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                        : WindowManager.LayoutParams.TYPE_PHONE,
                baseMaskFlags(),
                PixelFormat.TRANSLUCENT);
        maskLp.gravity = Gravity.TOP | Gravity.START;
        maskLp.x = 0;
        maskLp.y = 0;

        try {
            wm.addView(mask, maskLp);
        } catch (Throwable t) {
            status = "遮罩创建失败：" + t;
            Log.e(TAG, status);
        }
    }

    private int baseMaskFlags() {
        int f = WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS;
        if (cfg == null || !cfg.isAnnotate()) {
            // 穿透：不吃触摸，也不抢焦点，下层应用完全正常
            f |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                    | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
        }
        // 批注：吃触摸并成为焦点窗口，笔迹层通常只认焦点窗口
        return f;
    }

    private void updateMaskTouchable() {
        if (mask == null || maskLp == null) return;
        maskLp.flags = baseMaskFlags();
        try {
            wm.updateViewLayout(mask, maskLp);
        } catch (Throwable t) {
            Log.w(TAG, "更新遮罩失败: " + t);
        }
    }

    // ---------- 硬件笔迹层 ----------

    private void applyHardware() {
        applyHardware(true);
    }

    /**
     * 按厂商记事本（BynoteControler2 / HwDetector）的约定接管硬件笔迹层：
     *   lockHwProcess -> 设置画笔 -> drawEnable -> drawUnlock
     *   -> forbidDrawBeginFromOuter -> 按索引添加绘制区域
     * 不再常驻开启、也不再用看门狗反复 drawEnable，避免和其它应用/系统状态互相干扰。
     */
    private void applyHardware(boolean clear) {
        if (fd == null) return;
        Rect area = drawArea();
        // 先锁定硬件进程；HwManagerService 会在锁定时 restoreSettings，
        // 把上一个使用者的残留状态复位，再按本应用参数重新配置。
        boolean lock = fd.lockHwProcess();
        fd.setHwcDrawColor(PenConfig.COLOR_BLACK);
        fd.hwSetPenSizeReal(cfg.penSize);
        fd.hwSetPenStyle(PenConfig.STYLE_PEN);
        boolean en = fd.drawEnable();
        boolean un = fd.drawUnlock();
        // 厂商 HwDetector 用 forbidDrawBeginFromOuter + 索引区域，而不是
        // allowDrawBeginFromOuter + setDrawAreaRect(全屏)。
        fd.forbidDrawBeginFromOuter();
        fd.removeDrawArea(DRAW_AREA_INDEX);
        fd.addDrawAreaIndexRect(DRAW_AREA_INDEX, area);
        if (clear) fd.clearAll();
        Log.i(TAG, "笔迹层 area=" + area + " lock=" + lock
                + " enable=" + en + " unlock=" + un + " clear=" + clear);
    }

    /** 整屏换算成硬件层原生坐标（与厂商 getNativeDrawRect 一致） */
    private Rect drawArea() {
        Rect app = new Rect(0, 0, screenW, screenH);
        int w = screenW, h = screenH;
        int r = wm.getDefaultDisplay().getRotation();
        if (r == 1) return new Rect(app.left, app.top, app.right, app.bottom);
        if (r == 2) return new Rect(h - app.bottom, app.left, h - app.top, app.right);
        if (r == 3) return new Rect(w - app.right, h - app.bottom, w - app.left, h - app.top);
        return new Rect(app.top, w - app.right, app.bottom, w - app.left);
    }

    // ---------- 硬件状态回调（探测抬落笔） ----------

    private Binder stateListener;

    private void registerStateListener() {
        stateListener = new Binder() {
            @Override
            protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
                try {
                    if (code == 1) {
                        data.enforceInterface("com.bytech.hwmanager.IHwStateListener");
                        String a = data.readString();
                        String b = data.readString();
                        hwState = a + " / " + b;
                        Log.i(TAG, "hwState: " + hwState);
                        return true;
                    }
                } catch (Throwable ignored) {
                }
                try {
                    return super.onTransact(code, data, reply, flags);
                } catch (Throwable t) {
                    return false;
                }
            }
        };
        try {
            fd.registerHwStateListener(stateListener);
        } catch (Throwable t) {
            Log.w(TAG, "注册状态回调失败: " + t);
        }
    }

    // ---------- 清屏 ----------

    private void clearInk() {
        handler.removeCallbacks(clearTask);
        if (fd != null) fd.clearAll();
    }

    private void scheduleClear() {
        if (cfg == null || cfg.isAnnotate()) return;   // 批注模式笔迹保留
        handler.removeCallbacks(clearTask);
        handler.postDelayed(clearTask, cfg.penUpMs);
    }

    // ---------- 笔事件 ----------

    @Override
    public void onPenDown() {
        handler.post(new Runnable() {
            @Override
            public void run() {
                handler.removeCallbacks(clearTask);
            }
        });
    }

    @Override
    public void onPenUp() {
        handler.post(new Runnable() {
            @Override
            public void run() {
                scheduleClear();
            }
        });
    }

    @Override
    public void onWatcherError(final String msg) {
        Log.w(TAG, msg);
        handler.post(new Runnable() {
            @Override
            public void run() {
                if (cfg != null && !cfg.isAnnotate()) {
                    status = "运行中 · 穿透 · 未拿到 root，改用定时兜底清屏（" + cfg.penUpMs + "ms）";
                    handler.removeCallbacks(fallbackClear);
                    handler.postDelayed(fallbackClear, cfg.penUpMs);
                }
            }
        });
    }

    @Override
    public void onWatcherReady(String how) {
        Log.i(TAG, "抬笔检测通道：" + how);
        handler.post(new Runnable() {
            @Override
            public void run() {
                handler.removeCallbacks(fallbackClear);
                if (cfg != null && !cfg.isAnnotate()) refreshStatusText();
            }
        });
    }

    // ---------- 通知 ----------

    private Notification buildNotification() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        nm.createNotificationChannel(new NotificationChannel("pen", "SilentPen-Alita", NotificationManager.IMPORTANCE_LOW));

        Intent stop = new Intent(this, PenOverlayService.class).setAction(ACTION_STOP);
        PendingIntent piStop = PendingIntent.getService(this, 1, stop, PendingIntent.FLAG_UPDATE_CURRENT);

        Intent clear = new Intent(this, CmdReceiver.class).setAction(ACTION_CLEAR);
        PendingIntent piClear = PendingIntent.getBroadcast(this, 2, clear, PendingIntent.FLAG_UPDATE_CURRENT);

        return new Notification.Builder(this, "pen")
                .setContentTitle("SilentPen-Alita")
                .setContentText("SilentInt 出品 · 全局笔迹运行中")
                .setSmallIcon(android.R.drawable.ic_menu_edit)
                .setOngoing(true)
                .addAction(android.R.drawable.ic_menu_close_clear_cancel, "清屏", piClear)
                .addAction(android.R.drawable.ic_menu_close_clear_cancel, "停止", piStop)
                .build();
    }
}
