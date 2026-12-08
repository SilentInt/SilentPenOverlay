package com.silentint.silentpen;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

public class MainActivity extends Activity {

    private static final int REQ_OVERLAY = 1001;

    private PenConfig cfg;
    private TextView status;
    private TextView btnToggle;
    private TextView sizeValue;
    private TextView modeValue;
    private TextView penUpValue;
    private TextView probe;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            refreshStatus();
            handler.postDelayed(this, 500);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        cfg = PenConfig.load(this);

        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int d = (int) getResources().getDisplayMetrics().density;
        root.setPadding(12 * d, 12 * d, 12 * d, 12 * d);
        root.setBackgroundColor(Color.WHITE);
        scroll.addView(root);
        setContentView(scroll);

        root.addView(title("SilentPen-Alita"));
        root.addView(credit("SilentInt 出品 · 博越 alita 全局笔迹"));
        root.addView(note("全屏透明遮罩常驻最上层，笔迹由墨水屏控制器直接画在遮罩上，"
                + "任何界面都能用笔书写；手指操作穿透遮罩，下层应用照常可用。"));

        status = note("");
        root.addView(status);

        btnToggle = bigButton("启动", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggle();
            }
        });
        root.addView(btnToggle);

        root.addView(section("笔迹参数"));
        sizeValue = value(String.valueOf(cfg.penSize));
        root.addView(stepper("笔宽", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                changeSize(-1);
            }
        }, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                changeSize(1);
            }
        }, sizeValue));

        modeValue = value(cfg.modeName());
        root.addView(cycleRow("模式", modeValue, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                cfg.mode = cfg.mode == PenConfig.MODE_PASS
                        ? PenConfig.MODE_ANNOTATE : PenConfig.MODE_PASS;
                PenConfig.saveInt(MainActivity.this, "mode", cfg.mode);
                modeValue.setText(cfg.modeName());
                applyLive();
            }
        }));
        root.addView(note("穿透：手指照常操作下层，笔迹到时间自动消失。\n"
                + "批注：下层暂不响应，笔迹一直保留，用工具条上的「清」手动擦掉。"));

        root.addView(section("清屏"));
        penUpValue = value(fmtMs(cfg.penUpMs));
        root.addView(stepper("抬笔清屏", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                changePenUp(-500);
            }
        }, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                changePenUp(500);
            }
        }, penUpValue));
        root.addView(note("抬笔后等这么久，笔迹自动消失。"));

        root.addView(note("批注模式下不自动清屏，笔迹一直保留，用工具条上的「清」擦掉。"));

        root.addView(section("操作"));
        root.addView(bigButton("清屏", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                send(PenOverlayService.ACTION_CLEAR);
            }
        }));

        root.addView(bigButton("悬浮窗权限", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                requestOverlay();
            }
        }));

        root.addView(bigButton("申请 root 权限", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                requestRoot();
            }
        }));
        root.addView(note("抬笔清屏需要读笔的底层事件，必须给 root。点上面按钮会弹 Magisk 授权框，"
                + "选「允许」并记住。没授权时按抬笔时间定时兜底清屏。"));

        root.addView(bigButton("自检", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                probe();
            }
        }));

        probe = note("");
        root.addView(probe);

        refreshStatus();
    }

    @Override
    protected void onResume() {
        super.onResume();
        cfg = PenConfig.load(this);
        updateValues();
        handler.post(tick);
        if (!PenOverlayService.running && Settings.canDrawOverlays(this)) {
            send(PenOverlayService.ACTION_START);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(tick);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_OVERLAY) {
            probe.setText(Settings.canDrawOverlays(this) ? "悬浮窗权限：已授予" : "悬浮窗权限：未授予");
        }
    }

    // ---------- 行为 ----------

    private void toggle() {
        if (PenOverlayService.running) {
            send(PenOverlayService.ACTION_STOP);
        } else {
            if (!Settings.canDrawOverlays(this)) requestOverlay();
            send(PenOverlayService.ACTION_START);
        }
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                refreshStatus();
            }
        }, 400);
    }

    private void send(String action) {
        Intent i = new Intent(this, PenOverlayService.class);
        i.setAction(action);
        startService(i);
    }

    private void applyLive() {
        if (PenOverlayService.running) send(PenOverlayService.ACTION_START);
    }

    private void changeSize(int delta) {
        cfg.penSize = Math.max(1, Math.min(30, cfg.penSize + delta));
        PenConfig.saveInt(this, "pen_size", cfg.penSize);
        sizeValue.setText(String.valueOf(cfg.penSize));
        applyLive();
    }

    private void changePenUp(int delta) {
        cfg.penUpMs = Math.max(300, Math.min(10000, cfg.penUpMs + delta));
        PenConfig.saveInt(this, "pen_up_ms", cfg.penUpMs);
        penUpValue.setText(fmtMs(cfg.penUpMs));
        applyLive();
    }

    private void requestOverlay() {
        try {
            startActivityForResult(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName())), REQ_OVERLAY);
        } catch (Throwable t) {
            probe.setText("无法打开悬浮窗权限页面：" + t);
        }
    }

    private void requestRoot() {
        probe.setText("正在请求 root…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                String result;
                try {
                    Process p = new ProcessBuilder("su", "-c", "id").redirectErrorStream(true).start();
                    java.io.InputStream in = p.getInputStream();
                    byte[] buf = new byte[256];
                    int n = in.read(buf);
                    String out = n > 0 ? new String(buf, 0, n) : "";
                    p.waitFor();
                    result = out.contains("uid=0") ? "root 已授权，重启服务后抬笔即可清屏"
                            : "root 未授权：" + out.trim();
                } catch (Throwable t) {
                    result = "root 请求失败：" + t;
                }
                final String msg = result;
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        probe.setText(msg);
                    }
                });
            }
        }).start();
    }

    private void probe() {
        FastDraw fd = FastDraw.connect();
        StringBuilder sb = new StringBuilder();
        if (fd == null) {
            sb.append("by_hw_mgr：未找到，硬件笔迹层不可用");
        } else {
            sb.append("by_hw_mgr：已连接\n");
            sb.append("isDrawEnable=").append(fd.isDrawEnable()).append('\n');
            sb.append("悬浮窗权限=").append(Settings.canDrawOverlays(this)).append('\n');
            sb.append("硬件状态回调：")
                    .append(PenOverlayService.hwState.length() == 0 ? "（无）" : PenOverlayService.hwState);
        }
        probe.setText(sb.toString());
    }

    private void refreshStatus() {
        status.setText(PenOverlayService.status);
        btnToggle.setText(PenOverlayService.running ? "停止" : "启动");
    }

    private void updateValues() {
        sizeValue.setText(String.valueOf(cfg.penSize));
        modeValue.setText(cfg.modeName());
        penUpValue.setText(fmtMs(cfg.penUpMs));
    }

    private static String fmtMs(int ms) {
        return ms < 1000 ? ms + "ms" : String.format("%.1fs", ms / 1000f);
    }

    // ---------- 界面小工具 ----------

    private TextView title(String s) {
        TextView tv = new TextView(this);
        tv.setText(s);
        tv.setTextSize(26);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setTextColor(Color.BLACK);
        tv.setPadding(0, 0, 0, 8);
        return tv;
    }

    private TextView credit(String s) {
        TextView tv = new TextView(this);
        tv.setText(s);
        tv.setTextSize(14);
        tv.setTextColor(Color.DKGRAY);
        tv.setPadding(0, 0, 0, 12);
        return tv;
    }

    private TextView section(String s) {
        TextView tv = new TextView(this);
        tv.setText(s);
        tv.setTextSize(15);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setTextColor(Color.DKGRAY);
        tv.setPadding(0, 20, 0, 6);
        return tv;
    }

    private TextView note(String s) {
        TextView tv = new TextView(this);
        tv.setText(s);
        tv.setTextSize(16);
        tv.setTextColor(Color.BLACK);
        tv.setPadding(0, 4, 0, 8);
        tv.setLineSpacing(6, 1f);
        return tv;
    }

    private TextView value(String s) {
        TextView tv = new TextView(this);
        tv.setText(s);
        tv.setTextSize(20);
        tv.setTextColor(Color.BLACK);
        tv.setGravity(Gravity.CENTER);
        tv.setMinWidth(120);
        tv.setPadding(8, 8, 8, 8);
        return tv;
    }

    private TextView bigButton(String s, View.OnClickListener l) {
        TextView tv = new TextView(this);
        tv.setText(s);
        tv.setTextSize(20);
        tv.setGravity(Gravity.CENTER);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setTextColor(Color.WHITE);
        tv.setBackgroundColor(Color.BLACK);
        int d = (int) getResources().getDisplayMetrics().density;
        tv.setPadding(0, 16 * d, 0, 16 * d);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = 8 * d;
        tv.setLayoutParams(lp);
        tv.setOnClickListener(l);
        return tv;
    }

    private View stepper(String label, View.OnClickListener minus, View.OnClickListener plus, TextView valueView) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, 10, 0, 10);

        TextView l = new TextView(this);
        l.setText(label);
        l.setTextSize(20);
        l.setTextColor(Color.BLACK);
        l.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(l);

        row.addView(smallButton("−", minus));
        row.addView(valueView);
        row.addView(smallButton("+", plus));
        return row;
    }

    private View cycleRow(String label, TextView valueView, View.OnClickListener onTap) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, 10, 0, 10);

        TextView l = new TextView(this);
        l.setText(label);
        l.setTextSize(20);
        l.setTextColor(Color.BLACK);
        l.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(l);

        valueView.setOnClickListener(onTap);
        row.addView(valueView);
        return row;
    }

    private TextView smallButton(String s, View.OnClickListener l) {
        TextView tv = new TextView(this);
        tv.setText(s);
        tv.setTextSize(22);
        tv.setGravity(Gravity.CENTER);
        tv.setTextColor(Color.WHITE);
        tv.setBackgroundColor(Color.DKGRAY);
        int d = (int) getResources().getDisplayMetrics().density;
        tv.setPadding(20 * d, 8 * d, 20 * d, 8 * d);
        tv.setOnClickListener(l);
        return tv;
    }
}
