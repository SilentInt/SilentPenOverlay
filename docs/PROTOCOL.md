# 博越墨水屏笔迹层协议速查

本文件记录逆向 `Boyue-Launcher.apk` 与系统服务后得到的调用约定，供后续维护参考。
内容仅涉及本机（Likebook K103 / Android 8.1 / rk3368）验证过的行为。

## 1. 设备与相关系统服务

| 项 | 值 |
|---|---|
| 机型 | Likebook-K103（博越 Alita），rk3368，Android 8.1 / SDK 27 |
| 屏幕 | 1404×1872 @ 240dpi，`/dev/ebc` 权限 666 |
| 笔 | Wacom I2C Digitizer，`/dev/input/event2`，X 0–15725、Y 0–20967、压感 0–4095 |
| 桌面 | `com.boyue.app.byreader`（Boyue-Launcher.apk，同时是 Launcher） |

`service list` 中与笔迹相关的条目：

```
by_hw_mgr: [com.bytech.hwmanager.IFastDrawInterface]   # 新接口，本项目使用
by.hw: []                                              # 旧接口，裸 transact 码
```

## 2. IFastDrawInterface

描述符：`com.bytech.hwmanager.IFastDrawInterface`

获取方式（普通应用可调，Android 8.1 无隐藏 API 限制）：

```java
IBinder b = (IBinder) Class.forName("android.os.ServiceManager")
        .getMethod("getService", String.class).invoke(null, "by_hw_mgr");
```

事务码（本项目用到的部分）：

| code | 方法 | 参数 |
|---|---|---|
| 1 / 2 | registerHwStateListener / unRegister | `writeStrongBinder` |
| 3 / 4 | lockHwProcess / unLockHwProcess | — |
| 5 / 40 | restoreSettings / resetSettings | — |
| 6 / 7 | drawEnable / drawDisable | — |
| 8 / 9 | drawLock / drawUnlock | — |
| 10 | setDrawArea(l, t, r, b) | 4×int |
| 11 | setDrawAreaRect(Rect) | 非空标记 + Rect |
| 12 / 13 | addDrawAreaIndexRect(index, Rect) / removeDrawArea(index) | |
| 14 / 15 | addNotDrawArea(index, Rect) / removeNotDrawArea(index) | |
| 16 / 17 | setPointMode / setPointPageIndex | int |
| 18 | isDrawEnable | 返回 boolean |
| 19 | setHwcDrawColor | 0=黑，30=白，255=透明 |
| 21 / 22 | setEraseSize / setPenPointCircle | float |
| 23 / 24 / 27 | setPenPointLine / setPenPointDashed / setPenPointKind | |
| 25 / 26 | openNibEraseFun / openTailEraseFun | boolean |
| 29–35 | hwSetPenStylePencil/Pen(Real) · hwSetPenStyle · hwSetPenSize(Real) | |
| 31 | hwSetPenStyle | 0=圆珠笔 2=钢笔 5=铅笔 9=马克笔 |
| 35 | hwSetPenSizeReal | int（硬件单位，1–30 可用） |
| 38 | clearAll | 清空硬件笔迹缓冲 |
| 41 / 42 | forbidDrawBeginFromOuter / allowDrawBeginFromOuter | |
| 46 | hwcFullRefresh | |
| 47 | removeAllDrawArea | |

封送格式与标准 AIDL 一致：`writeInterfaceToken(DESC)` → 参数 → `transact` → `readException()`。

## 3. 坐标

硬件层使用「原生坐标」，不是应用坐标。厂商 `getNativeDrawRect()` 的换算（W=屏宽，H=屏高）：

| 旋转 | 原生矩形 |
|---|---|
| 0 | `(top, W-right, bottom, W-left)` |
| 90 | `(left, top, right, bottom)` |
| 180 | `(H-bottom, left, H-top, right)` |
| 270 | `(W-right, H-bottom, W-left, H-top)` |

本机旋转 0、整屏 1404×1872 → 原生 `Rect(0, 0, 1872, 1404)`。

## 4. 调用顺序

与厂商 `BynoteControler2` / `HwDetector` 一致：

```
lockHwProcess
setHwcDrawColor / hwSetPenSizeReal / hwSetPenStyle
drawEnable
drawUnlock
forbidDrawBeginFromOuter
removeDrawArea(index) / addDrawAreaIndexRect(index, 原生区域)
clearAll
```

停止时：`clearAll` → `drawLock` → `removeAllDrawArea` → `drawDisable` → `unLockHwProcess`。

## 5. 关键约束

- **必须有可见窗口**。进程没有窗口时（例如切到其他应用且本应用只有服务），硬件笔迹层不再落笔。本项目用一块全屏透明 `TYPE_APPLICATION_OVERLAY` 遮罩做宿主。
- 遮罩设 `FLAG_NOT_TOUCHABLE` 即触摸穿透；批注模式去掉该标志并去掉 `FLAG_NOT_FOCUSABLE` 以取得焦点。
- 全透明窗口可能被合成器优化，给一层 `alpha=1` 底色可保证 surface 存在。
- 抬笔事件不会回调给应用，只能自己读 `/dev/input/event2`；SELinux enforcing 下需要 root。

## 6. 旧接口 by.hw（备用）

裸 transact 码，`HwDetector` 使用：`4000/4001` 绘制开关、`4005/4006` 锁定、`4002` 锁定状态、
`7002/7003` 绘制区域增删、`7004/7005` 禁绘区域、`2003` 笔宽、`2004` 橡皮大小、`2006` 笔形、
`2007` 颜色、`2008` 笔尖形状、`2009` 尾部擦除、`2011` 笔尖/尾部颜色、`2005` 擦除（2=整图）、
`5006` 复位、`7008/7009` 探测可用区域、`4010` 自动硬件、`4020` socket 事件、`21000` 防误触。

## 7. 墨水屏刷新

ROM 给 `android.view.View` 打了静态方法补丁：

```java
View.setByEinkUpdateMode(int mode)
```

`1` 全刷 · `3` 局刷 · `15` Regal · `100` A2/Dither（最快） · `2` A2 · `11` 强制全刷。
本项目不使用它，笔迹由硬件层直接落屏。
