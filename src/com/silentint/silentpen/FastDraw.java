package com.silentint.silentpen;

import android.graphics.Rect;
import android.os.IBinder;
import android.os.Parcel;
import android.util.Log;

import java.lang.reflect.Method;

/**
 * 厂商硬件笔迹层的客户端。
 *
 * 设备上常驻一个名为 by_hw_mgr 的系统服务，接口描述符是
 * com.bytech.hwmanager.IFastDrawInterface。调用它以后，墨水屏控制器
 * 会自己在屏幕上画笔迹（不经过 Android 合成），所以延迟极低。
 * 桌面记事本用的就是这套东西。
 */
public final class FastDraw {

    private static final String TAG = "PenOverlay/FastDraw";
    public static final String DESC = "com.bytech.hwmanager.IFastDrawInterface";

    private final IBinder binder;
    public final String serviceName;

    private FastDraw(IBinder b, String name) {
        this.binder = b;
        this.serviceName = name;
    }

    public static FastDraw connect() {
        IBinder b = getService("by_hw_mgr");
        if (b == null) {
            Log.w(TAG, "by_hw_mgr 不存在");
            return null;
        }
        FastDraw fd = new FastDraw(b, "by_hw_mgr");
        if (!fd.alive()) {
            Log.w(TAG, "by_hw_mgr 已失效");
            return null;
        }
        return fd;
    }

    private static IBinder getService(String name) {
        try {
            Class<?> c = Class.forName("android.os.ServiceManager");
            Method m = c.getMethod("getService", String.class);
            return (IBinder) m.invoke(null, name);
        } catch (Throwable t) {
            Log.w(TAG, "取服务失败 " + name + " : " + t);
            return null;
        }
    }

    public boolean alive() {
        try {
            return binder != null && binder.pingBinder();
        } catch (Throwable t) {
            return false;
        }
    }

    // ---------- 底层封送 ----------

    private Parcel begin() {
        Parcel d = Parcel.obtain();
        d.writeInterfaceToken(DESC);
        return d;
    }

    private Parcel tx(int code, Parcel data) {
        Parcel reply = Parcel.obtain();
        try {
            binder.transact(code, data, reply, 0);
            reply.readException();
            return reply;
        } catch (Throwable t) {
            Log.w(TAG, "transact " + code + " 失败: " + t);
            reply.recycle();
            return null;
        } finally {
            data.recycle();
        }
    }

    private boolean boolCall(int code) {
        Parcel r = tx(code, begin());
        if (r == null) return false;
        try {
            return r.readInt() != 0;
        } catch (Throwable t) {
            return false;
        } finally {
            r.recycle();
        }
    }

    private void voidCall(int code) {
        Parcel r = tx(code, begin());
        if (r != null) r.recycle();
    }

    private void intCall(int code, int v) {
        Parcel d = begin();
        d.writeInt(v);
        Parcel r = tx(code, d);
        if (r != null) r.recycle();
    }

    private void rectCall(int code, int index, Rect rect) {
        Parcel d = begin();
        if (index >= 0) d.writeInt(index);
        if (rect == null) {
            d.writeInt(0);
        } else {
            d.writeInt(1);
            rect.writeToParcel(d, 0);
        }
        Parcel r = tx(code, d);
        if (r != null) r.recycle();
    }

    private void binderCall(int code, IBinder who) {
        Parcel d = begin();
        d.writeStrongBinder(who);
        Parcel r = tx(code, d);
        if (r != null) r.recycle();
    }

    // ---------- 对外 API ----------

    /** 6: 允许硬件绘制 */
    public boolean drawEnable() { return boolCall(6); }

    /** 7: 关闭硬件绘制 */
    public boolean drawDisable() { return boolCall(7); }

    /** 8: 锁定绘制（失焦时用） */
    public boolean drawLock() { return boolCall(8); }

    /** 9: 解锁绘制 */
    public boolean drawUnlock() { return boolCall(9); }

    /** 18: 当前是否可绘制 */
    public boolean isDrawEnable() { return boolCall(18); }

    /** 3 / 4: 独占硬件进程 */
    public boolean lockHwProcess() { return boolCall(3); }
    public boolean unLockHwProcess() { return boolCall(4); }

    /** 11: 设置（整体）绘制区域 */
    public void setDrawAreaRect(Rect r) { rectCall(11, -1, r); }

    /** 12: 按序号添加绘制区域 */
    public void addDrawAreaIndexRect(int index, Rect r) { rectCall(12, index, r); }

    /** 13: 移除绘制区域 */
    public void removeDrawArea(int index) { intCall(13, index); }

    /** 47: 移除全部区域 */
    public void removeAllDrawArea() { voidCall(47); }

    /** 35: 笔宽（硬件单位） */
    public void hwSetPenSizeReal(int size) { intCall(35, size); }

    /** 31: 笔形 0=圆珠笔 2=钢笔 5=铅笔 9=马克笔 */
    public void hwSetPenStyle(int style) { intCall(31, style); }

    /** 19: 笔迹颜色 0=黑 30=白 255=透明 */
    public void setHwcDrawColor(int color) { intCall(19, color); }

    /** 16: 点模式 */
    public void setPointMode(int mode) { intCall(16, mode); }

    /** 41 / 42: 是否允许从区域外起笔 */
    public void forbidDrawBeginFromOuter() { voidCall(41); }
    public void allowDrawBeginFromOuter() { voidCall(42); }

    /** 38: 清空硬件笔迹缓冲 */
    public void clearAll() { voidCall(38); }

    /** 46: 整屏刷新（清残留） */
    public void hwcFullRefresh() { voidCall(46); }

    /** 43 / 44: EPD 延迟开关 */
    public void epdOpenDelay() { voidCall(43); }
    public void epdCloseDelay() { voidCall(44); }

    /** 40 / 5: 复位 / 恢复笔迹设置 */
    public void resetSettings() { voidCall(40); }
    public void restoreSettings() { voidCall(5); }

    /** 1 / 2: 硬件状态回调（抬笔/落笔等） */
    public void registerHwStateListener(IBinder b) { binderCall(1, b); }
    public void unRegisterHwStateListener(IBinder b) { binderCall(2, b); }
}
