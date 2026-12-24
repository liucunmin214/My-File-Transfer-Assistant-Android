package com.myfiletransfer.assistant;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.IBinder;
import android.provider.MediaStore;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 接收服务，协议与 transfer.c 的 client_handler 一致。
 * 运行在后台时会显示常驻通知，保证锁屏或切后台后仍能接收。
 */
public class ReceiveService extends Service {
    interface Listener {
        void onReceiveLog(RecvLog log);
        void onReceiveProgress(String name, int percent);
    }

    private static final String CHANNEL_ID = "mfta_receive";
    private static final int NOTIFICATION_ID = 1001;
    private static final int CHUNK_HEADER = 5;

    private static volatile boolean running;
    private static volatile int listenPort;
    private static String saveRoot;
    private static Listener listener;
    private static final List<RecvLog> logs = new ArrayList<>();

    private ServerSocket server;
    private Thread acceptThread;

    static boolean isRunning() {
        return running;
    }

    static int port() {
        return listenPort;
    }

    static void setListener(Listener l) {
        listener = l;
    }

    static List<RecvLog> logs() {
        synchronized (logs) {
            return new ArrayList<>(logs);
        }
    }

    static void clearLogs() {
        synchronized (logs) {
            logs.clear();
        }
    }

    static String saveRootPath() {
        return saveRoot;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        createChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        int port = intent != null ? intent.getIntExtra("port", 51831) : 51831;
        if (running) {
            return START_STICKY;
        }
        startForegroundInternal(port);
        startServer(port);
        return START_STICKY;
    }

    private void startForegroundInternal(int port) {
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open,
                Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        b.setContentTitle("MFTA 正在接收")
                .setContentText("监听端口 " + port + "，可以从其他设备发送文件")
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentIntent(pi)
                .setOngoing(true);
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, b.build(),
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(NOTIFICATION_ID, b.build());
        }
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm == null) return;
        NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "接收服务",
                NotificationManager.IMPORTANCE_LOW);
        ch.setDescription("接收文件时的常驻通知");
        nm.createNotificationChannel(ch);
    }

    private void startServer(int port) {
        try {
            saveRoot = defaultSaveRoot();
            server = new ServerSocket(port);
            listenPort = port;
            running = true;
            acceptThread = new Thread(this::acceptLoop, "mfta-receiver");
            acceptThread.setDaemon(true);
            acceptThread.start();
        } catch (Exception e) {
            running = false;
            RecvLog log = new RecvLog();
            log.time = now();
            log.name = "接收服务";
            log.sizeText = "-";
            log.status = "启动失败";
            log.detail = "端口 " + port + " 无法监听：" + e.getMessage();
            push(log);
            stopSelf();
        }
    }

    private void acceptLoop() {
        while (running) {
            try {
                final Socket client = server.accept();
                Thread t = new Thread(() -> handleClient(client), "mfta-recv-conn");
                t.setDaemon(true);
                t.start();
            } catch (Exception e) {
                if (!running) break;
            }
        }
    }

    private void handleClient(Socket socket) {
        try {
            socket.setTcpNoDelay(true);
            socket.setReceiveBufferSize(1024 * 1024);
            InputStream in = socket.getInputStream();
            OutputStream out = socket.getOutputStream();

            byte[] head = readFully(in, CHUNK_HEADER);
            long len = getU32(head, 0);
            int type = head[4] & 0xff;
            if (type != 1) {
                socket.close();
                return;
            }
            byte[] body = readFully(in, (int) (len - 1));
            int count = (int) getU32(body, 0);
            int pos = 4;

            String[] names = new String[count];
            long[] sizes = new long[count];
            for (int i = 0; i < count; i++) {
                sizes[i] = getU64(body, pos);
                pos += 8;
                int nameLen = (int) getU32(body, pos);
                pos += 4;
                names[i] = new String(body, pos, nameLen, StandardCharsets.UTF_8);
                pos += nameLen;
            }

            for (int i = 0; i < count; i++) {
                receiveOne(socket, in, out, i, names[i], sizes[i]);
            }
            socket.close();
        } catch (Exception e) {
            try { socket.close(); } catch (Exception ignored) {}
        }
    }

    private void receiveOne(Socket socket, InputStream in, OutputStream out,
                            int index, String relative, long size) throws IOException {
        String safeRel = sanitizeRelative(relative);
        OutputStream fileOut = null;
        String displayPath = safeRel;
        Uri mediaUri = null;
        File plainFile = null;
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                mediaUri = createMediaStoreFile(safeRel);
                if (mediaUri == null) throw new IOException("无法在下载目录创建文件");
                fileOut = getContentResolver().openOutputStream(mediaUri);
                displayPath = "下载/MFTA/" + safeRel;
            } else {
                File root = new File(defaultSaveRoot());
                plainFile = uniqueFile(new File(root, safeRel));
                File parent = plainFile.getParentFile();
                if (parent != null) parent.mkdirs();
                fileOut = new FileOutputStream(plainFile);
                displayPath = plainFile.getAbsolutePath();
            }
            if (fileOut == null) throw new IOException("无法写入文件");

            RecvLog start = new RecvLog();
            start.time = now();
            start.name = baseName(safeRel);
            start.sizeText = Fmt.size(size);
            start.status = "接收中";
            start.detail = displayPath;
            push(start);

            long got = 0;
            int lastPercent = -1;
            while (got < size) {
                byte[] h = readFully(in, CHUNK_HEADER);
                long dlen = getU32(h, 0);
                int dtype = h[4] & 0xff;
                byte[] payload = readFully(in, (int) (dlen - 1));
                if (dtype != 2) break;
                int chunkLen = (int) getU32(payload, 12);
                fileOut.write(payload, 16, chunkLen);
                got += chunkLen;
                int percent = size > 0 ? (int) (got * 100 / size) : 100;
                if (percent != lastPercent) {
                    lastPercent = percent;
                    if (listener != null) listener.onReceiveProgress(baseName(safeRel), percent);
                }
            }
            fileOut.flush();
            fileOut.close();
            fileOut = null;

            sendOk(out, index, got);

            if (Build.VERSION.SDK_INT < 29 && plainFile != null) {
                MediaScannerConnection.scanFile(this,
                        new String[]{plainFile.getAbsolutePath()}, null, null);
            }

            RecvLog done = new RecvLog();
            done.time = now();
            done.name = baseName(safeRel);
            done.sizeText = Fmt.size(got);
            done.status = got >= size ? "已完成" : "不完整";
            done.detail = displayPath;
            push(done);
        } catch (Exception e) {
            sendError(out, "写入失败：" + e.getMessage());
            RecvLog fail = new RecvLog();
            fail.time = now();
            fail.name = baseName(safeRel);
            fail.sizeText = Fmt.size(size);
            fail.status = "失败";
            fail.detail = String.valueOf(e.getMessage());
            push(fail);
        } finally {
            if (fileOut != null) {
                try { fileOut.close(); } catch (Exception ignored) {}
            }
        }
    }

    private void sendOk(OutputStream out, int index, long finalSize) throws IOException {
        byte[] pkt = new byte[4 + 1 + 4 + 8];
        putU32(pkt, 0, 1 + 4 + 8);
        pkt[4] = 4;
        putU32(pkt, 5, index);
        putU64(pkt, 9, finalSize);
        out.write(pkt);
        out.flush();
    }

    private void sendError(OutputStream out, String message) {
        try {
            byte[] msg = message.getBytes(StandardCharsets.UTF_8);
            byte[] pkt = new byte[5 + msg.length];
            putU32(pkt, 0, 1 + msg.length);
            pkt[4] = 9;
            System.arraycopy(msg, 0, pkt, 5, msg.length);
            out.write(pkt);
            out.flush();
        } catch (Exception ignored) {}
    }

    private Uri createMediaStoreFile(String relative) {
        String rel = relative.replace('\\', '/');
        int slash = rel.lastIndexOf('/');
        String dir = slash > 0 ? rel.substring(0, slash) : "";
        String name = slash > 0 ? rel.substring(slash + 1) : rel;
        ContentValues v = new ContentValues();
        v.put(MediaStore.Downloads.DISPLAY_NAME, name);
        v.put(MediaStore.Downloads.MIME_TYPE, guessMime(name));
        v.put(MediaStore.Downloads.RELATIVE_PATH,
                dir.isEmpty() ? "Download/MFTA" : "Download/MFTA/" + dir);
        return getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
    }

    private String defaultSaveRoot() {
        File dir = getExternalFilesDir("MFTA");
        if (dir == null) dir = new File(getFilesDir(), "MFTA");
        if (!dir.exists()) dir.mkdirs();
        return dir.getAbsolutePath();
    }

    private static File uniqueFile(File file) {
        if (!file.exists()) return file;
        String name = file.getName();
        String base = name;
        String ext = "";
        int dot = name.lastIndexOf('.');
        if (dot > 0) {
            base = name.substring(0, dot);
            ext = name.substring(dot);
        }
        File parent = file.getParentFile();
        for (int i = 1; i < 1000; i++) {
            File candidate = new File(parent, base + "_(" + i + ")" + ext);
            if (!candidate.exists()) return candidate;
        }
        return file;
    }

    private static String sanitizeRelative(String raw) {
        if (raw == null) return "file";
        String s = raw.replace('\\', '/').trim();
        StringBuilder sb = new StringBuilder();
        String[] parts = s.split("/");
        for (String part : parts) {
            if (part.isEmpty() || part.equals(".") || part.equals("..")) continue;
            if (sb.length() > 0) sb.append('/');
            sb.append(part.replaceAll("[\\\\:*?\"<>|]", "_"));
        }
        String out = sb.toString();
        if (out.isEmpty()) out = "file";
        return out;
    }

    private static String baseName(String rel) {
        int slash = rel.lastIndexOf('/');
        return slash >= 0 ? rel.substring(slash + 1) : rel;
    }

    private static String guessMime(String name) {
        String lower = name.toLowerCase(Locale.US);
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) return "image/jpeg";
        if (lower.endsWith(".png")) return "image/png";
        if (lower.endsWith(".mp4")) return "video/mp4";
        if (lower.endsWith(".mp3")) return "audio/mpeg";
        if (lower.endsWith(".pdf")) return "application/pdf";
        if (lower.endsWith(".zip")) return "application/zip";
        if (lower.endsWith(".txt")) return "text/plain";
        return "application/octet-stream";
    }

    private static void push(RecvLog log) {
        synchronized (logs) {
            logs.add(0, log);
            while (logs.size() > 200) logs.remove(logs.size() - 1);
        }
        if (listener != null) listener.onReceiveLog(log);
    }

    private static String now() {
        return new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
    }

    private static byte[] readFully(InputStream in, int len) throws IOException {
        byte[] buf = new byte[len];
        int got = 0;
        while (got < len) {
            int r = in.read(buf, got, len - got);
            if (r <= 0) throw new IOException("连接已断开");
            got += r;
        }
        return buf;
    }

    private static long getU32(byte[] b, int off) {
        return ((long) (b[off] & 0xff) << 24) | ((long) (b[off + 1] & 0xff) << 16)
                | ((long) (b[off + 2] & 0xff) << 8) | (b[off + 3] & 0xff);
    }

    private static long getU64(byte[] b, int off) {
        long v = 0;
        for (int i = 0; i < 8; i++) {
            v = (v << 8) | (b[off + i] & 0xff);
        }
        return v;
    }

    private static void putU32(byte[] b, int off, long v) {
        b[off] = (byte) (v >>> 24);
        b[off + 1] = (byte) (v >>> 16);
        b[off + 2] = (byte) (v >>> 8);
        b[off + 3] = (byte) v;
    }

    private static void putU64(byte[] b, int off, long v) {
        for (int i = 7; i >= 0; i--) {
            b[off + 7 - i] = (byte) (v >>> (i * 8));
        }
    }

    @Override
    public void onDestroy() {
        running = false;
        try {
            if (server != null) server.close();
        } catch (Exception ignored) {}
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}