# SilentPen-Alita

**SilentInt 出品 · 博越 alita 全局笔迹**

把整块墨水屏变成随时可以落笔的画板：在任何界面（阅读器、浏览器、PDF、系统桌面）都能直接用笔书写批注，手指操作照常穿透，抬笔后笔迹自动消失。

![screenshot](docs/screenshot.png)

## 特性

- **硬件笔迹层**：调用厂商 `by_hw_mgr` 服务，笔迹由墨水屏控制器直接绘制，不经过 Android 合成，延迟接近零，笔迹质感与系统记事本一致。
- **全屏透明遮罩**：常驻最上层、触摸穿透，为笔迹层提供宿主窗口，同时不干扰下层应用。
- **两种模式**
  - `穿透`：手指照常操作下层应用，抬笔后按设定时间自动清屏。
  - `批注`：遮罩接管触摸，笔迹一直保留，手动点「清」擦除。
- **悬浮工具条**：可拖动、可收起（点 `✎`），浅灰圆角墨水屏风格，按钮加大便于触控。
- **可调参数**：笔宽 1–30、抬笔清屏 0.3–10 秒。
- **兜底清屏**：读不到笔事件时（未授权 root），按抬笔时间间隔循环清屏，保证屏幕不会一直被笔迹覆盖。

## 运行环境

- 博越 Alita / Likebook K103（rk3368，Android 8.1），或使用同一套 `by_hw_mgr` 框架的同厂商设备
- 悬浮窗权限（应用内可跳转授权）
- **root（Magisk）**：抬笔清屏需要读 `/dev/input/event2`，SELinux 为 enforcing，普通应用读不到

## 构建

不依赖 Gradle，纯命令行工具链：

```bash
bash build.sh
```

产物为 `SilentPen-Alita.apk`。

依赖：JDK 8+、Android SDK（build-tools + platform）、Python 3。
SDK 路径可用环境变量覆盖：`ANDROID_SDK_ROOT` / `BUILD_TOOLS` / `ANDROID_JAR`。

## 安装与使用

```bash
adb install -r SilentPen-Alita.apk
adb shell appops set com.silentint.silentpen SYSTEM_ALERT_WINDOW allow
```

1. 打开应用，点「申请 root 权限」，在 Magisk 弹框里选「允许」并记住。
2. 点「启动」，屏幕右上角出现悬浮工具条。
3. 工具条：`⠿` 拖动 · `✎` 收起/展开 · `穿透/批注` 切模式 · `−/+` 调笔宽 · `清` 清屏 · `停` 停止。

## 实现要点

- 笔迹层是厂商私有服务：`ServiceManager.getService("by_hw_mgr")`，AIDL 描述符 `com.bytech.hwmanager.IFastDrawInterface`，通过 binder 事务码调用（启用绘制、设置绘制区域、笔宽、笔形、清屏等）。详见 [docs/PROTOCOL.md](docs/PROTOCOL.md)。
- 硬件层使用「原生坐标」，需要按屏幕旋转换算；本机 1404×1872 对应原生 `Rect(0, 0, 1872, 1404)`。
- 遮罩必须始终存在。进程没有可见窗口时，硬件笔迹层会失效——这是「应用内能写、切出去就不能写」的根本原因。
- 抬笔检测读取 `/dev/input/event2`（Wacom 数字笔，`BTN_TOUCH`），通过 `su -c dd` 取原始事件流。

## 已知限制

- 硬件笔迹层依赖厂商私有服务，其他品牌或机型不保证可用。
- 批注模式下遮罩会拦截全部触摸，下层应用暂停响应，这是该模式的固有代价。
- 应用退到后台后笔迹层能否持续生效与系统策略有关；启动时会先 `lockHwProcess` 复位残留状态，退出时按厂商顺序 `drawLock`/`drawDisable`/`unLockHwProcess`，不再用看门狗反复重开硬件层。

## 免责声明

本项目通过调用厂商私有接口实现，仅供个人学习与研究使用。涉及 root、系统私有服务，使用风险自负。

## 许可

[MIT](LICENSE)

## 署名

SilentInt 出品 · 博越 alita 全局笔迹
