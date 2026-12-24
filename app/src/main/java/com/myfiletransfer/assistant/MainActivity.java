package com.myfiletransfer.assistant;

import android.Manifest;
import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** 单 Activity 四页结构：发送、接收、设置、关于。 */
public class MainActivity extends Activity implements Discovery.Listener, ReceiveService.Listener {
    private static final int REQ_FILES = 1001;
    private static final int REQ_TREE = 1002;
    private static final int REQ_NOTIFICATION = 2001;

    private Prefs prefs;
    private Discovery discovery;
    private TransferClient client;

    private final List<SendItem> pending = new ArrayList<>();
    private final List<Device> manualDevices = new ArrayList<>();
    private final List<Device> discovered = new ArrayList<>();
    private Device selected;

    private LinearLayout content;
    private TextView[] tabs;
    private int page = 0;

    private LinearLayout deviceList;
    private LinearLayout fileList;
    private EditText manualIp;
    private EditText manualPort;
    private TextView sendSummary;
    private TextView sendStatus;
    private ProgressBar sendProgress;
    private Button sendButton;

    private EditText recvPort;
    private Button recvToggle;
    private TextView recvStatus;
    private TextView recvPath;
    private LinearLayout recvList;
    private ProgressBar recvProgress;
    private TextView recvProgressText;

    private EditText nickBox;
    private EditText tcpBox;
    private EditText udpBox;
    private TextView settingsStatus;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = new Prefs(this);
        client = new TransferClient(this);
        discovery = new Discovery(this, this);
        discovery.start(prefs.nickname(), prefs.tcpPort(), prefs.udpPort());

        LinearLayout root = Ui.column(this);
        root.setBackgroundColor(Ui.BG);
        root.addView(buildTopBar());
        root.addView(buildTabs());

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        content = Ui.column(this);
        int p = Ui.dp(this, 16);
        content.setPadding(p, p, p, p);
        scroll.addView(content, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
        showPage(0);
    }

    /* ---------------- 顶部与导航 ---------------- */

    private View buildTopBar() {
        LinearLayout bar = Ui.column(this);
        bar.setBackgroundColor(Ui.ACCENT);
        int p = Ui.dp(this, 18);
        bar.setPadding(p, Ui.dp(this, 14), p, Ui.dp(this, 16));
        TextView title = Ui.text(this, "My File Transfer Assistant", 19, 0xFFFFFFFF);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout head = Ui.row(this);
        head.addView(title, Ui.lpWeight(this, 1));
        TextView ver = Ui.text(this, "V1.0.0", 12, 0xFFD9D2FF);
        head.addView(ver);
        bar.addView(head);
        TextView sub = Ui.text(this, "局域网直连传输，不经过任何服务器", 12.5f, 0xFFDDD6FF);
        sub.setPadding(0, Ui.dp(this, 4), 0, 0);
        bar.addView(sub);
        return bar;
    }

    private View buildTabs() {
        LinearLayout row = Ui.row(this);
        row.setBackgroundColor(Ui.CARD);
        int p = Ui.dp(this, 8);
        row.setPadding(p, p, p, p);
        tabs = new TextView[4];
        String[] names = {"发送", "接收", "设置", "关于"};
        for (int i = 0; i < 4; i++) {
            final int index = i;
            TextView t = Ui.text(this, names[i], 14, Ui.MUTED);
            t.setGravity(Gravity.CENTER);
            t.setPadding(0, Ui.dp(this, 9), 0, Ui.dp(this, 9));
            t.setOnClickListener(v -> showPage(index));
            tabs[i] = t;
            row.addView(t, Ui.lpWeight(this, 1));
        }
        return row;
    }

    private void showPage(int index) {
        page = index;
        for (int i = 0; i < tabs.length; i++) {
            boolean on = i == index;
            tabs[i].setTextColor(on ? Ui.ACCENT : Ui.MUTED);
            tabs[i].setTypeface(on ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            tabs[i].setBackground(on ? Ui.round(Ui.ACCENT_SOFT, 10, this) : null);
        }
        content.removeAllViews();
        switch (index) {
            case 0: buildSendPage(); break;
            case 1: buildReceivePage(); break;
            case 2: buildSettingsPage(); break;
            default: buildAboutPage(); break;
        }
    }

    /* ---------------- 发送页 ---------------- */

    private void buildSendPage() {
        LinearLayout deviceCard = Ui.card(this);
        LinearLayout head = Ui.row(this);
        head.addView(Ui.sectionTitle(this, "附近设备"), Ui.lpWeight(this, 1));
        Button refresh = Ui.secondary(this, "刷新");
        refresh.setOnClickListener(v -> {
            discovery.refresh();
            Toast.makeText(this, "正在搜索附近设备", Toast.LENGTH_SHORT).show();
        });
        head.addView(refresh);
        deviceCard.addView(head);
        deviceCard.addView(Ui.hint(this, "自动发现同一局域网内的设备，也可以手动添加对方 IP。接收端需要先开启接收服务。"));

        deviceList = Ui.column(this);
        deviceList.setPadding(0, Ui.dp(this, 8), 0, 0);
        deviceCard.addView(deviceList);

        Ui.divider(this, deviceCard);

        LinearLayout manualRow = Ui.row(this);
        manualIp = Ui.input(this, prefs.lastIp(), "对方 IP");
        manualIp.setInputType(android.text.InputType.TYPE_CLASS_TEXT);
        manualPort = Ui.input(this, String.valueOf(prefs.tcpPort()), "端口");
        manualPort.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        Button add = Ui.secondary(this, "添加");
        add.setOnClickListener(v -> addManualDevice());
        manualRow.addView(manualIp, Ui.lpWeight(this, 2));
        LinearLayout.LayoutParams ipLp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 2f);
        ipLp.rightMargin = Ui.dp(this, 8);
        manualIp.setLayoutParams(ipLp);
        LinearLayout.LayoutParams portLp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        portLp.rightMargin = Ui.dp(this, 8);
        manualPort.setLayoutParams(portLp);
        manualRow.addView(manualPort);
        manualRow.addView(add);
        deviceCard.addView(manualRow);
        content.addView(deviceCard, Ui.lpMatchWidth(this));

        LinearLayout fileCard = Ui.card(this);
        LinearLayout fileHead = Ui.row(this);
        fileHead.addView(Ui.sectionTitle(this, "待发送文件"), Ui.lpWeight(this, 1));
        Button pickFiles = Ui.primary(this, "选择文件");
        pickFiles.setOnClickListener(v -> pickFiles());
        Button pickFolder = Ui.secondary(this, "选择文件夹");
        pickFolder.setOnClickListener(v -> pickFolder());
        Button clear = Ui.secondary(this, "清空");
        clear.setOnClickListener(v -> {
            pending.clear();
            renderFiles();
        });
        LinearLayout.LayoutParams gap = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        gap.leftMargin = Ui.dp(this, 8);
        fileHead.addView(pickFiles, gap);
        fileHead.addView(pickFolder, gap);
        fileHead.addView(clear, gap);
        fileCard.addView(fileHead);

        fileList = Ui.column(this);
        fileList.setPadding(0, Ui.dp(this, 8), 0, 0);
        fileCard.addView(fileList);

        sendSummary = Ui.hint(this, "");
        sendSummary.setPadding(0, Ui.dp(this, 8), 0, 0);
        fileCard.addView(sendSummary);

        Ui.divider(this, fileCard);

        sendProgress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        sendProgress.setMax(100);
        sendProgress.setProgress(0);
        fileCard.addView(sendProgress, Ui.lpMatchWidth(this));

        sendStatus = Ui.hint(this, "选择文件并选中一台设备后，点击发送。");
        sendStatus.setPadding(0, Ui.dp(this, 6), 0, 0);
        fileCard.addView(sendStatus);

        sendButton = Ui.primary(this, "开始发送");
        sendButton.setOnClickListener(v -> startSend());
        LinearLayout.LayoutParams btnLp = Ui.lpMatchWidth(this);
        btnLp.topMargin = Ui.dp(this, 12);
        fileCard.addView(sendButton, btnLp);

        LinearLayout.LayoutParams cardLp = Ui.lpMatchWidth(this);
        cardLp.topMargin = Ui.dp(this, 14);
        content.addView(fileCard, cardLp);

        renderDevices();
        renderFiles();
    }

    private void renderDevices() {
        if (deviceList == null) return;
        deviceList.removeAllViews();
        List<Device> all = new ArrayList<>(discovered);
        for (Device m : manualDevices) {
            boolean exists = false;
            for (Device d : all) {
                if (d.ip.equals(m.ip) && d.port == m.port) { exists = true; break; }
            }
            if (!exists) all.add(m);
        }
        if (all.isEmpty()) {
            deviceList.addView(Ui.hint(this, "暂未发现设备。可以让对方开启接收服务，或用下方手动添加 IP。"));
            return;
        }
        if (selected == null || !contains(all, selected)) {
            selected = all.get(0);
        }
        for (Device d : all) {
            deviceList.addView(deviceRow(d));
        }
    }

    private boolean contains(List<Device> list, Device target) {
        for (Device d : list) {
            if (d.ip.equals(target.ip) && d.port == target.port) return true;
        }
        return false;
    }

    private View deviceRow(Device d) {
        LinearLayout row = Ui.row(this);
        boolean on = selected != null && d.ip.equals(selected.ip) && d.port == selected.port;
        row.setBackground(on ? Ui.round(Ui.ACCENT_SOFT, 10, this) : Ui.round(0x00000000, 10, this));
        int p = Ui.dp(this, 10);
        row.setPadding(p, p, p, p);

        LinearLayout text = Ui.column(this);
        TextView name = Ui.text(this, d.name, 14.5f, Ui.TEXT);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        text.addView(name);
        text.addView(Ui.text(this, d.ip + ":" + d.port, 12.5f, Ui.MUTED));
        row.addView(text, Ui.lpWeight(this, 1));

        TextView status = Ui.text(this, d.statusText(), 12, d.manual ? Ui.MUTED : Ui.ACCENT);
        row.addView(status);

        row.setOnClickListener(v -> {
            selected = d;
            renderDevices();
        });
        LinearLayout.LayoutParams lp = Ui.lpMatchWidth(this);
        lp.bottomMargin = Ui.dp(this, 6);
        row.setLayoutParams(lp);
        return row;
    }

    private void addManualDevice() {
        String ip = manualIp.getText().toString().trim();
        int port;
        try {
            port = Integer.parseInt(manualPort.getText().toString().trim());
        } catch (Exception e) {
            Toast.makeText(this, "端口必须是数字", Toast.LENGTH_SHORT).show();
            return;
        }
        if (!isIp(ip)) {
            Toast.makeText(this, "请输入有效的 IP 地址", Toast.LENGTH_SHORT).show();
            return;
        }
        if (port <= 0 || port > 65535) {
            Toast.makeText(this, "端口范围 1-65535", Toast.LENGTH_SHORT).show();
            return;
        }
        Device d = new Device("manual-" + ip + ":" + port, "手动设备 " + ip, ip, port, true);
        manualDevices.add(d);
        selected = d;
        prefs.lastIp(ip);
        renderDevices();
    }

    private static boolean isIp(String s) {
        String[] parts = s.split("\\.");
        if (parts.length != 4) return false;
        for (String p : parts) {
            try {
                int v = Integer.parseInt(p);
                if (v < 0 || v > 255) return false;
            } catch (Exception e) {
                return false;
            }
        }
        return true;
    }

    private void renderFiles() {
        if (fileList == null) return;
        fileList.removeAllViews();
        if (pending.isEmpty()) {
            fileList.addView(Ui.hint(this, "还没有待发送的文件。")); 
        } else {
            for (SendItem item : pending) {
                LinearLayout row = Ui.row(this);
                LinearLayout text = Ui.column(this);
                text.addView(Ui.text(this, item.name, 14, Ui.TEXT));
                text.addView(Ui.text(this, Fmt.size(item.size) + "  ·  " + item.relativeName,
                        12, Ui.MUTED));
                row.addView(text, Ui.lpWeight(this, 1));
                TextView remove = Ui.text(this, "移除", 12.5f, Ui.ACCENT);
                remove.setPadding(Ui.dp(this, 8), Ui.dp(this, 4), 0, Ui.dp(this, 4));
                remove.setOnClickListener(v -> {
                    pending.remove(item);
                    renderFiles();
                });
                row.addView(remove);
                LinearLayout.LayoutParams lp = Ui.lpMatchWidth(this);
                lp.topMargin = Ui.dp(this, 8);
                fileList.addView(row, lp);
            }
        }
        if (sendSummary != null) {
            sendSummary.setText("共 " + pending.size() + " 个文件 · " + Fmt.size(Fmt.total(pending)));
        }
    }

    private void pickFiles() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try {
            startActivityForResult(i, REQ_FILES);
        } catch (Exception e) {
            Toast.makeText(this, "没有可用的文件选择器", Toast.LENGTH_SHORT).show();
        }
    }

    private void pickFolder() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        try {
            startActivityForResult(i, REQ_TREE);
        } catch (Exception e) {
            Toast.makeText(this, "没有可用的目录选择器", Toast.LENGTH_SHORT).show();
        }
    }

    private void startSend() {
        if (selected == null) {
            Toast.makeText(this, "请先选择一台目标设备", Toast.LENGTH_SHORT).show();
            return;
        }
        if (pending.isEmpty()) {
            Toast.makeText(this, "请先添加要发送的文件", Toast.LENGTH_SHORT).show();
            return;
        }
        sendButton.setEnabled(false);
        sendProgress.setProgress(0);
        sendStatus.setText("正在连接 " + selected.ip + ":" + selected.port + " …");

        List<SendItem> snapshot = Fmt.copy(pending);
        client.send(selected.ip, selected.port, snapshot, new TransferClient.Listener() {
            @Override
            public void onStart(String name, long total) {
                runOnUiThread(() -> sendStatus.setText("正在发送 " + name));
            }

            @Override
            public void onProgress(String name, int percent, long sent, long total, double speed) {
                runOnUiThread(() -> {
                    sendProgress.setProgress(percent);
                    sendStatus.setText(name + "  " + percent + "%  ·  "
                            + Fmt.size(sent) + " / " + Fmt.size(total)
                            + "  ·  " + Fmt.speed(speed));
                });
            }

            @Override
            public void onFileDone(String name) {
                runOnUiThread(() -> sendStatus.setText(name + " 已发送完成"));
            }

            @Override
            public void onError(String name, String message) {
                runOnUiThread(() -> sendStatus.setText("发送失败：" + message));
            }

            @Override
            public void onFinished(boolean allOk) {
                runOnUiThread(() -> {
                    sendButton.setEnabled(true);
                    if (allOk) {
                        sendProgress.setProgress(100);
                        sendStatus.setText("全部发送完成");
                        Toast.makeText(MainActivity.this, "发送完成", Toast.LENGTH_SHORT).show();
                    }
                });
            }
        });
    }

    /* ---------------- 接收页 ---------------- */

    private void buildReceivePage() {
        LinearLayout card = Ui.card(this);
        card.addView(Ui.sectionTitle(this, "接收服务"));

        LinearLayout portRow = Ui.row(this);
        portRow.addView(Ui.text(this, "监听端口", 13, Ui.MUTED));
        recvPort = Ui.input(this, String.valueOf(prefs.tcpPort()), "端口");
        recvPort.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        recvPort.setEnabled(!ReceiveService.isRunning());
        LinearLayout.LayoutParams portLp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        portLp.leftMargin = Ui.dp(this, 12);
        portRow.addView(recvPort, portLp);
        card.addView(portRow);

        recvStatus = Ui.hint(this, "");
        recvStatus.setPadding(0, Ui.dp(this, 10), 0, 0);
        card.addView(recvStatus);

        recvToggle = Ui.primary(this, "开启接收服务");
        recvToggle.setOnClickListener(v -> toggleReceive());
        LinearLayout.LayoutParams btnLp = Ui.lpMatchWidth(this);
        btnLp.topMargin = Ui.dp(this, 12);
        card.addView(recvToggle, btnLp);

        Ui.divider(this, card);

        recvPath = Ui.hint(this, "");
        card.addView(recvPath);

        recvProgress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        recvProgress.setMax(100);
        recvProgress.setProgress(0);
        LinearLayout.LayoutParams progLp = Ui.lpMatchWidth(this);
        progLp.topMargin = Ui.dp(this, 10);
        card.addView(recvProgress, progLp);

        recvProgressText = Ui.hint(this, "等待接收…");
        recvProgressText.setPadding(0, Ui.dp(this, 6), 0, 0);
        card.addView(recvProgressText);

        content.addView(card, Ui.lpMatchWidth(this));

        LinearLayout logCard = Ui.card(this);
        LinearLayout head = Ui.row(this);
        head.addView(Ui.sectionTitle(this, "接收记录"), Ui.lpWeight(this, 1));
        Button clearLog = Ui.secondary(this, "清空");
        clearLog.setOnClickListener(v -> {
            ReceiveService.clearLogs();
            renderReceiveLogs();
        });
        head.addView(clearLog);
        logCard.addView(head);

        recvList = Ui.column(this);
        recvList.setPadding(0, Ui.dp(this, 8), 0, 0);
        logCard.addView(recvList);

        LinearLayout.LayoutParams logLp = Ui.lpMatchWidth(this);
        logLp.topMargin = Ui.dp(this, 14);
        content.addView(logCard, logLp);

        refreshReceiveUi();
        renderReceiveLogs();
    }

    private void toggleReceive() {
        if (ReceiveService.isRunning()) {
            stopService(new Intent(this, ReceiveService.class));
            Toast.makeText(this, "接收服务已停止", Toast.LENGTH_SHORT).show();
            refreshReceiveUi();
            return;
        }
        int port;
        try {
            port = Integer.parseInt(recvPort.getText().toString().trim());
        } catch (Exception e) {
            Toast.makeText(this, "端口必须是数字", Toast.LENGTH_SHORT).show();
            return;
        }
        if (port <= 0 || port > 65535) {
            Toast.makeText(this, "端口范围 1-65535", Toast.LENGTH_SHORT).show();
            return;
        }
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIFICATION);
        }
        ReceiveService.setListener(this);
        Intent intent = new Intent(this, ReceiveService.class).putExtra("port", port);
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent);
        else startService(intent);
        Toast.makeText(this, "正在开启接收服务", Toast.LENGTH_SHORT).show();
        recvStatus.postDelayed(this::refreshReceiveUi, 600);
    }

    private void refreshReceiveUi() {
        if (recvStatus == null) return;
        boolean running = ReceiveService.isRunning();
        recvStatus.setText(running
                ? "服务运行中 · 端口 " + ReceiveService.port() + " · 可以同时接收多台设备"
                : "服务未开启。开启后其他设备即可向这台手机发送文件。");
        recvToggle.setText(running ? "停止接收服务" : "开启接收服务");
        recvToggle.setBackground(running
                ? Ui.roundStroke(Ui.CARD, Ui.LINE, 10, this)
                : Ui.round(Ui.ACCENT, 10, this));
        recvToggle.setTextColor(running ? Ui.TEXT : 0xFFFFFFFF);
        recvPort.setEnabled(!running);
        recvPath.setText(running
                ? "接收文件保存在：下载/MFTA（Android 5-9 保存在应用目录 MFTA）"
                : "接收文件保存在：下载/MFTA（Android 5-9 保存在应用目录 MFTA）");
    }

    private void renderReceiveLogs() {
        if (recvList == null) return;
        recvList.removeAllViews();
        List<RecvLog> logs = ReceiveService.logs();
        if (logs.isEmpty()) {
            recvList.addView(Ui.hint(this, "开启服务后，其他设备向这台手机发送的文件会显示在这里。"));
            return;
        }
        for (RecvLog log : logs) {
            LinearLayout row = Ui.column(this);
            LinearLayout top = Ui.row(this);
            TextView name = Ui.text(this, log.name, 14, Ui.TEXT);
            name.setTypeface(Typeface.DEFAULT_BOLD);
            top.addView(name, Ui.lpWeight(this, 1));
            top.addView(Ui.text(this, log.status, 12,
                    "已完成".equals(log.status) ? Ui.ACCENT : Ui.MUTED));
            row.addView(top);
            row.addView(Ui.text(this, log.time + "  ·  " + log.sizeText, 12, Ui.MUTED));
            if (log.detail != null && !log.detail.isEmpty()) {
                row.addView(Ui.text(this, log.detail, 11.5f, Ui.MUTED));
            }
            LinearLayout.LayoutParams lp = Ui.lpMatchWidth(this);
            lp.topMargin = Ui.dp(this, 10);
            recvList.addView(row, lp);
        }
    }

    /* ---------------- 设置页 ---------------- */

    private void buildSettingsPage() {
        LinearLayout card = Ui.card(this);
        card.addView(Ui.sectionTitle(this, "基本设置"));
        card.addView(labeled("设备昵称", "其他设备上显示的名称，不能包含空格", nickBox = Ui.input(this, prefs.nickname(), "设备昵称")));
        card.addView(labeled("TCP 端口", "文件传输端口，需与桌面端一致", tcpBox = numberInput(prefs.tcpPort())));
        card.addView(labeled("UDP 端口", "设备发现端口，需与桌面端一致", udpBox = numberInput(prefs.udpPort())));

        settingsStatus = Ui.hint(this, "");
        settingsStatus.setPadding(0, Ui.dp(this, 10), 0, 0);
        card.addView(settingsStatus);

        Button save = Ui.primary(this, "保存设置");
        save.setOnClickListener(v -> saveSettings());
        LinearLayout.LayoutParams lp = Ui.lpMatchWidth(this);
        lp.topMargin = Ui.dp(this, 12);
        card.addView(save, lp);
        content.addView(card, Ui.lpMatchWidth(this));

        LinearLayout tips = Ui.card(this);
        tips.addView(Ui.sectionTitle(this, "与桌面端互通"));
        tips.addView(Ui.hint(this,
                "桌面端默认 TCP 51831、UDP 51830。手机与电脑连同一个 Wi-Fi 即可互相发现。\n"
                        + "若路由器开启了 AP 隔离，自动发现会失效，请在发送页手动填写电脑 IP。"));
        LinearLayout.LayoutParams tipLp = Ui.lpMatchWidth(this);
        tipLp.topMargin = Ui.dp(this, 14);
        content.addView(tips, tipLp);
    }

    private EditText numberInput(int value) {
        EditText e = Ui.input(this, String.valueOf(value), "端口");
        e.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        return e;
    }

    private View labeled(String title, String hintText, EditText input) {
        LinearLayout box = Ui.column(this);
        TextView t = Ui.text(this, title, 13, Ui.MUTED);
        box.addView(t);
        box.addView(Ui.hint(this, hintText));
        LinearLayout.LayoutParams lp = Ui.lpMatchWidth(this);
        lp.topMargin = Ui.dp(this, 6);
        box.addView(input, lp);
        LinearLayout.LayoutParams boxLp = Ui.lpMatchWidth(this);
        boxLp.topMargin = Ui.dp(this, 14);
        box.setLayoutParams(boxLp);
        return box;
    }

    private void saveSettings() {
        String nick = nickBox.getText().toString().trim();
        if (nick.isEmpty()) {
            settingsStatus.setText("昵称不能为空");
            return;
        }
        int tcp;
        int udp;
        try {
            tcp = Integer.parseInt(tcpBox.getText().toString().trim());
            udp = Integer.parseInt(udpBox.getText().toString().trim());
        } catch (Exception e) {
            settingsStatus.setText("端口必须是数字");
            return;
        }
        if (tcp <= 0 || tcp > 65535 || udp <= 0 || udp > 65535) {
            settingsStatus.setText("端口范围 1-65535");
            return;
        }
        prefs.nickname(nick);
        prefs.ports(tcp, udp);
        discovery.start(nick, tcp, udp);
        settingsStatus.setText("设置已保存，设备发现已按新配置重启");
        Toast.makeText(this, "已保存", Toast.LENGTH_SHORT).show();
    }

    /* ---------------- 关于页 ---------------- */

    private void buildAboutPage() {
        LinearLayout card = Ui.card(this);
        TextView title = Ui.text(this, "My File Transfer Assistant", 20, Ui.TEXT);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(title);
        card.addView(Ui.text(this, "Android 版 V1.0.0", 13, Ui.MUTED));
        card.addView(Ui.hint(this,
                "一款局域网文件传输工具。手机与电脑连同一个 Wi-Fi，就能互相发送文件，"
                        + "数据不经过任何服务器，也不限速。\n\n"
                        + "与桌面版使用同一套协议：UDP 51830 自动发现设备，TCP 51831 传输文件，"
                        + "因此手机和 Windows 电脑可以互相收发。"));

        Ui.divider(this, card);
        card.addView(Ui.sectionTitle(this, "使用步骤"));
        card.addView(Ui.hint(this,
                "1. 接收方开启接收服务（手机在「接收」页，电脑在「接收」页）。\n"
                        + "2. 发送方在「发送」页选中对方设备，添加文件或文件夹。\n"
                        + "3. 点击发送，等待进度完成即可。\n\n"
                        + "接收到的文件保存在系统「下载/MFTA」目录。"));

        Ui.divider(this, card);
        TextView repo = Ui.text(this, "github.com/liucunmin214/My-File-Transfer-Assistant-Android", 12.5f, Ui.ACCENT);
        repo.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(
                        "https://github.com/liucunmin214/My-File-Transfer-Assistant-Android")));
            } catch (Exception ignored) {}
        });
        card.addView(repo);
        content.addView(card, Ui.lpMatchWidth(this));

        LinearLayout note = Ui.card(this);
        note.addView(Ui.sectionTitle(this, "已知限制"));
        note.addView(Ui.hint(this,
                "传输为明文 TCP，没有加密与身份认证，请只在可信局域网内使用。\n"
                        + "Android 端暂不支持自定义保存目录与主题配色。"));
        LinearLayout.LayoutParams lp = Ui.lpMatchWidth(this);
        lp.topMargin = Ui.dp(this, 14);
        content.addView(note, lp);
    }

    /* ---------------- 选择结果 ---------------- */

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null) return;
        if (requestCode == REQ_FILES) {
            handlePickedFiles(data);
        } else if (requestCode == REQ_TREE) {
            handlePickedTree(data);
        }
    }

    private void handlePickedFiles(Intent data) {
        ClipData clip = data.getClipData();
        if (clip != null) {
            for (int i = 0; i < clip.getItemCount(); i++) {
                addPickedUri(clip.getItemAt(i).getUri(), null);
            }
        } else if (data.getData() != null) {
            addPickedUri(data.getData(), null);
        }
        renderFiles();
    }

    private void addPickedUri(Uri uri, String relative) {
        try {
            getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (Exception ignored) {}
        String name = queryDisplayName(uri);
        String rel = relative != null ? relative : name;
        long size = resolveSize(uri);
        for (SendItem existing : pending) {
            if (existing.uri.equals(uri) && existing.relativeName.equals(rel)) return;
        }
        pending.add(new SendItem(uri, name, rel, size));
    }

    private void handlePickedTree(Intent data) {
        Uri treeUri = data.getData();
        if (treeUri == null) return;
        try {
            getContentResolver().takePersistableUriPermission(treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (Exception ignored) {}
        String rootName = queryDisplayName(treeUri);
        if (rootName == null || rootName.isEmpty()) rootName = "folder";
        String docId = DocumentsContract.getTreeDocumentId(treeUri);
        walkTree(treeUri, docId, rootName);
        renderFiles();
        Toast.makeText(this, "已加入 " + pending.size() + " 个文件", Toast.LENGTH_SHORT).show();
    }

    private void walkTree(Uri treeUri, String docId, String prefix) {
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId);
        Cursor c = null;
        try {
            c = getContentResolver().query(children, new String[]{
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_MIME_TYPE
            }, null, null, null);
            if (c == null) return;
            while (c.moveToNext()) {
                String childId = c.getString(0);
                String name = c.getString(1);
                String mime = c.getString(2);
                if (name == null) continue;
                String rel = prefix + "/" + name;
                if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) {
                    walkTree(treeUri, childId, rel);
                } else {
                    Uri childUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childId);
                    addPickedUri(childUri, rel);
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
    }

    private String queryDisplayName(Uri uri) {
        Cursor c = null;
        try {
            c = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME},
                    null, null, null);
            if (c != null && c.moveToFirst()) {
                String v = c.getString(0);
                if (v != null && !v.isEmpty()) return v;
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
        String path = uri.getLastPathSegment();
        return path != null ? path : "file";
    }

    private long resolveSize(Uri uri) {
        Cursor c = null;
        try {
            c = getContentResolver().query(uri, new String[]{OpenableColumns.SIZE},
                    null, null, null);
            if (c != null && c.moveToFirst() && !c.isNull(0)) {
                long v = c.getLong(0);
                if (v >= 0) return v;
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
        long count = 0;
        InputStream in = null;
        try {
            in = getContentResolver().openInputStream(uri);
            if (in == null) return 0;
            byte[] buf = new byte[64 * 1024];
            int r;
            while ((r = in.read(buf)) > 0) count += r;
        } catch (Exception ignored) {
        } finally {
            if (in != null) {
                try { in.close(); } catch (Exception ignored) {}
            }
        }
        return count;
    }

    /* ---------------- 生命周期与回调 ---------------- */

    @Override
    public void onDevicesChanged(List<Device> devices) {
        runOnUiThread(() -> {
            discovered.clear();
            discovered.addAll(devices);
            if (page == 0) renderDevices();
        });
    }

    @Override
    public void onReceiveLog(RecvLog log) {
        runOnUiThread(() -> {
            if (page == 1) renderReceiveLogs();
        });
    }

    @Override
    public void onReceiveProgress(String name, int percent) {
        runOnUiThread(() -> {
            if (recvProgress == null) return;
            recvProgress.setProgress(percent);
            recvProgressText.setText(name + "  " + percent + "%");
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        ReceiveService.setListener(this);
        if (page == 1) {
            refreshReceiveUi();
            renderReceiveLogs();
        }
    }

    @Override
    public void onBackPressed() {
        if (page != 0) {
            showPage(0);
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        discovery.stop();
        client.cancel();
        ReceiveService.setListener(null);
        super.onDestroy();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == REQ_NOTIFICATION) {
            refreshReceiveUi();
        }
    }

    private String myAddressLine() {
        return String.format(Locale.US, "%s:%d", prefs.nickname(), prefs.tcpPort());
    }
}