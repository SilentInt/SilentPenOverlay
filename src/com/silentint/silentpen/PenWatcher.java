package com.silentint.silentpen;

import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.TimeUnit;

/**
 * 只做一件事：盯着笔的抬落。
 *
 * 笔迹是墨水屏控制器自己画的，Android 层收不到回调；但抬笔后需要
 * 定时把笔迹清掉，所以得知道什么时候抬笔。
 *
 * 通道：/dev/input/event2（Wacom 数字笔）。本机节点权限 666，
 * 但 SELinux enforcing，普通应用仍会被拦，因此优先直接读，
 * 不行再走 root（需 Magisk 授权一次）。
 */
public final class PenWatcher implements Runnable {

    private static final String TAG = "PenOverlay/Watcher";
    private static final String DEV = "/dev/input/event2";

    private static final int EV_KEY = 1;
    private static final int BTN_TOUCH = 0x14a;
    private static final int BTN_TOOL_PEN = 0x140;

    public interface Listener {
        void onPenDown();

        void onPenUp();

        void onWatcherError(String msg);

        void onWatcherReady(String how);
    }

    private final Listener listener;

    private volatile boolean running = true;
    private Process proc;
    private Thread thread;
    private String mode = "";

    public PenWatcher(Listener l) {
        this.listener = l;
    }

    public void start() {
        thread = new Thread(this, "pen-watcher");
        thread.setDaemon(true);
        thread.start();
    }

    public void stop() {
        running = false;
        if (proc != null) {
            try {
                proc.destroy();
            } catch (Throwable ignored) {
            }
            proc = null;
        }
        if (thread != null) thread.interrupt();
    }

    @Override
    public void run() {
        InputStream in = null;
        try {
            File f = new File(DEV);
            if (f.canRead()) {
                in = new FileInputStream(f);
                mode = "direct";
            }
        } catch (Throwable t) {
            Log.i(TAG, "直接打开失败: " + t);
        }

        if (in == null) {
            if (!suAvailable()) {
                listener.onWatcherError("没有 root 权限");
                return;
            }
            try {
                // stderr 不能并进 stdout，否则 su/dd 的任何提示都会打乱 24 字节 input_event 的对齐。
                proc = new ProcessBuilder("su", "-c", "dd if=" + DEV + " bs=24 2>/dev/null")
                        .redirectErrorStream(false).start();
                in = proc.getInputStream();
                mode = "su";
            } catch (Throwable t) {
                listener.onWatcherError("无法打开笔设备");
                return;
            }
        }

        listener.onWatcherReady(mode);

        byte[] buf = new byte[24];
        int filled = 0;
        boolean down = false;
        try {
            while (running) {
                int n = in.read(buf, filled, 24 - filled);
                if (n < 0) break;
                filled += n;
                if (filled < 24) continue;
                filled = 0;

                if (u16(buf, 16) != EV_KEY) continue;
                int code = u16(buf, 18);
                if (code != BTN_TOUCH && code != BTN_TOOL_PEN) continue;

                boolean now = s32(buf, 20) != 0;
                if (now == down) continue;
                down = now;
                if (down) listener.onPenDown();
                else listener.onPenUp();
            }
            if (running) listener.onWatcherError("笔事件流中断");
        } catch (Throwable t) {
            if (running) listener.onWatcherError("笔事件读取中断");
        } finally {
            try {
                in.close();
            } catch (IOException ignored) {
            }
        }
    }

    /** 先探一次 root（会弹 Magisk 授权框，最多等 8 秒） */
    private static boolean suAvailable() {
        Process p = null;
        try {
            p = new ProcessBuilder("su", "-c", "id").redirectErrorStream(true).start();
            if (!p.waitFor(8, TimeUnit.SECONDS)) {
                Log.w(TAG, "root 授权超时");
                return false;
            }
            byte[] buf = new byte[256];
            int n = p.getInputStream().read(buf);
            String s = n > 0 ? new String(buf, 0, n) : "";
            Log.i(TAG, "root 探测: " + s.trim());
            // 兼容不同 su 实现：有的输出 uid=0(root)，有的只输出 uid=0
            return s.contains("uid=0");
        } catch (Throwable t) {
            return false;
        } finally {
            if (p != null) {
                try {
                    p.destroy();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static int u16(byte[] b, int off) {
        return (b[off] & 0xff) | ((b[off + 1] & 0xff) << 8);
    }

    private static int s32(byte[] b, int off) {
        return (b[off] & 0xff)
                | ((b[off + 1] & 0xff) << 8)
                | ((b[off + 2] & 0xff) << 16)
                | ((b[off + 3] & 0xff) << 24);
    }
}
