package com.myfiletransfer.assistant;

import android.content.Context;
import android.net.Uri;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * 发送端，严格对齐 transfer.c 的协议：
 *   帧 = 4 字节大端总长度(含类型字节) + 1 字节类型 + 载荷
 *   HELLO(1) = count(4) + [ size(8) + nameLen(4) + UTF-8 relativeName ]
 *   DATA(2)  = idx(4) + offset(8) + chunkLen(4) + data
 *   接收端逐文件回 OK(4) = idx(4) + finalSize(8)，失败回 ERROR(9) + 文本
 */
final class TransferClient {
    interface Listener {
        void onStart(String name, long total);
        void onProgress(String name, int percent, long sent, long total, double bytesPerSecond);
        void onFileDone(String name);
        void onError(String name, String message);
        void onFinished(boolean allOk);
    }

    private static final int CHUNK = 256 * 1024;

    private final Context context;
    private volatile boolean cancel;
    private Socket socket;

    TransferClient(Context context) {
        this.context = context.getApplicationContext();
    }

    void cancel() {
        cancel = true;
        Socket s = socket;
        if (s != null) {
            try { s.close(); } catch (Exception ignored) {}
        }
    }

    void send(final String ip, final int port, final List<SendItem> items, final Listener listener) {
        cancel = false;
        Thread t = new Thread(() -> run(ip, port, items, listener), "mfta-sender");
        t.setDaemon(true);
        t.start();
    }

    private void run(String ip, int port, List<SendItem> items, Listener listener) {
        boolean allOk = false;
        String current = "";
        try {
            socket = new Socket();
            socket.connect(new InetSocketAddress(ip, port), 8000);
            socket.setTcpNoDelay(true);
            socket.setSendBufferSize(1024 * 1024);
            OutputStream out = socket.getOutputStream();
            InputStream in = socket.getInputStream();

            sendHello(out, items);

            allOk = true;
            for (int i = 0; i < items.size(); i++) {
                if (cancel) { allOk = false; break; }
                SendItem item = items.get(i);
                current = item.name;
                listener.onStart(item.name, item.size);

                long sent = sendFile(out, item, listener);
                if (sent < 0) { allOk = false; break; }

                int[] result = readAck(in, i);
                if (result[0] == 4) {
                    listener.onFileDone(item.name);
                } else {
                    allOk = false;
                    listener.onError(item.name, result[0] == 9 ? readLastError : "接收端返回异常");
                }
            }
        } catch (Exception e) {
            allOk = false;
            if (!cancel) listener.onError(current, describe(e));
        } finally {
            try { if (socket != null) socket.close(); } catch (Exception ignored) {}
            listener.onFinished(allOk && !cancel);
        }
    }

    private static String readLastError = "接收端写入失败";

    private long sendFile(OutputStream out, SendItem item, Listener listener) {
        long total = item.size;
        long sent = 0;
        byte[] buf = new byte[CHUNK];
        long startTime = System.currentTimeMillis();
        int lastPercent = -1;

        InputStream in = null;
        try {
            in = context.getContentResolver().openInputStream(item.uri);
            if (in == null) {
                listener.onError(item.name, "无法读取文件");
                return -1;
            }
            while (sent < total) {
                if (cancel) throw new IOException("已取消");
                int want = (int) Math.min(CHUNK, total - sent);
                int read = in.read(buf, 0, want);
                if (read <= 0) break;

                int payload = 4 + 8 + 4 + read;
                byte[] frame = new byte[4 + 1 + payload];
                putU32(frame, 0, 1 + payload);
                frame[4] = 2;
                putU32(frame, 5, 0);
                putU64(frame, 9, sent);
                putU32(frame, 17, read);
                System.arraycopy(buf, 0, frame, 21, read);
                out.write(frame);
                sent += read;

                int percent = total > 0 ? (int) (sent * 100 / total) : 100;
                if (percent != lastPercent) {
                    lastPercent = percent;
                    long elapsed = Math.max(1, System.currentTimeMillis() - startTime);
                    double speed = sent * 1000.0 / elapsed;
                    listener.onProgress(item.name, percent, sent, total, speed);
                }
            }
            out.flush();
            return sent;
        } catch (Exception e) {
            listener.onError(item.name, describe(e));
            return -1;
        } finally {
            if (in != null) {
                try { in.close(); } catch (Exception ignored) {}
            }
        }
    }

    private void sendHello(OutputStream out, List<SendItem> items) throws IOException {
        int bodyLen = 4;
        byte[][] names = new byte[items.size()][];
        for (int i = 0; i < items.size(); i++) {
            names[i] = items.get(i).relativeName.getBytes(StandardCharsets.UTF_8);
            bodyLen += 8 + 4 + names[i].length;
        }
        byte[] frame = new byte[4 + 1 + bodyLen];
        putU32(frame, 0, 1 + bodyLen);
        frame[4] = 1;
        putU32(frame, 5, items.size());
        int pos = 9;
        for (int i = 0; i < items.size(); i++) {
            putU64(frame, pos, items.get(i).size);
            pos += 8;
            putU32(frame, pos, names[i].length);
            pos += 4;
            System.arraycopy(names[i], 0, frame, pos, names[i].length);
            pos += names[i].length;
        }
        out.write(frame);
        out.flush();
    }

    /** 返回 [类型, 0]；类型 4 表示成功，9 表示错误（同时更新 readLastError）。 */
    private int[] readAck(InputStream in, int index) throws IOException {
        byte[] head = readFully(in, 5);
        long len = getU32(head, 0);
        int type = head[4] & 0xff;
        long payload = len - 1;
        if (payload > 0) {
            byte[] body = readFully(in, (int) payload);
            if (type == 9) {
                readLastError = new String(body, StandardCharsets.UTF_8);
            }
        }
        return new int[]{type, index};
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

    private static long getU32(byte[] b, int off) {
        return ((long) (b[off] & 0xff) << 24)
                | ((long) (b[off + 1] & 0xff) << 16)
                | ((long) (b[off + 2] & 0xff) << 8)
                | (b[off + 3] & 0xff);
    }

    private static String describe(Exception e) {
        String m = e.getMessage();
        if (m == null || m.trim().isEmpty()) m = e.getClass().getSimpleName();
        if (e instanceof java.net.SocketTimeoutException) return "连接超时";
        if (e instanceof java.net.ConnectException) return "对方未开启接收服务或端口不通";
        if (e instanceof java.net.SocketException) return "连接中断";
        return m;
    }

    static Uri uriOf(SendItem item) {
        return item.uri;
    }
}