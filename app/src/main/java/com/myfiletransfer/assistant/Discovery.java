package com.myfiletransfer.assistant;

import android.content.Context;
import android.net.wifi.WifiManager;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 设备发现，与 Windows 端 discover.c 完全一致：
 *   广播 "FT Q <id> <name> <tcp_port>"，收到后单播回 "FT R <id> <name> <tcp_port>"
 *   8 秒未更新即从列表移除。
 */
final class Discovery {
    interface Listener {
        void onDevicesChanged(List<Device> devices);
    }

    private static final long BROADCAST_INTERVAL = 2000;
    private static final long EXPIRE_MS = 8000;

    private final Listener listener;
    private final WifiManager wifi;
    private final WifiManager.MulticastLock lock;
    private final Map<String, Device> devices = new LinkedHashMap<>();

    private DatagramSocket socket;
    private Thread thread;
    private volatile boolean running;
    private String myId = "";
    private String myName = "Android";
    private int tcpPort = 51831;
    private int udpPort = 51830;

    Discovery(Context context, Listener listener) {
        this.listener = listener;
        this.wifi = (WifiManager) context.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        this.lock = wifi != null ? wifi.createMulticastLock("mfta-discovery") : null;
        if (lock != null) lock.setReferenceCounted(false);
    }

    synchronized void start(String name, int tcp, int udp) {
        stop();
        myName = sanitize(name);
        tcpPort = tcp;
        udpPort = udp;
        myId = "and-" + Long.toHexString(System.currentTimeMillis() & 0xffffff)
                + "-" + Integer.toHexString(myName.hashCode() & 0xffff);
        try {
            socket = new DatagramSocket(null);
            socket.setReuseAddress(true);
            socket.setBroadcast(true);
            socket.bind(new InetSocketAddress(udpPort));
            socket.setSoTimeout(400);
        } catch (Exception e) {
            socket = null;
            return;
        }
        if (lock != null && !lock.isHeld()) lock.acquire();
        running = true;
        thread = new Thread(this::loop, "mfta-discovery");
        thread.setDaemon(true);
        thread.start();
    }

    synchronized void stop() {
        running = false;
        DatagramSocket s = socket;
        socket = null;
        if (s != null) {
            try { s.close(); } catch (Exception ignored) {}
        }
        if (lock != null && lock.isHeld()) lock.release();
        devices.clear();
    }

    synchronized List<Device> devices() {
        return new ArrayList<>(devices.values());
    }

    void refresh() {
        sendQuery();
    }

    private void loop() {
        long lastBroadcast = 0;
        while (running) {
            long now = System.currentTimeMillis();
            if (now - lastBroadcast >= BROADCAST_INTERVAL) {
                lastBroadcast = now;
                sendQuery();
            }
            DatagramSocket s = socket;
            if (s == null) break;
            try {
                byte[] buf = new byte[2048];
                DatagramPacket p = new DatagramPacket(buf, buf.length);
                s.receive(p);
                handle(p);
            } catch (java.net.SocketTimeoutException ignored) {
            } catch (Exception e) {
                if (!running) break;
            }
            expire();
        }
    }

    private void sendQuery() {
        DatagramSocket s = socket;
        if (s == null) return;
        try {
            String text = "FT Q " + myId + " " + myName + " " + tcpPort;
            byte[] data = text.getBytes(StandardCharsets.UTF_8);
            InetAddress bcast = InetAddress.getByName("255.255.255.255");
            s.send(new DatagramPacket(data, data.length, bcast, udpPort));
        } catch (Exception ignored) {}
    }

    private void handle(DatagramPacket p) {
        try {
            String text = new String(p.getData(), 0, p.getLength(), StandardCharsets.UTF_8).trim();
            if (!text.startsWith("FT ") || text.length() < 5) return;
            char type = text.charAt(3);
            if (type != 'Q' && type != 'R') return;

            String rest = text.substring(5).trim();
            String[] parts = rest.split("\\s+");
            if (parts.length < 3) return;
            String id = parts[0];
            String name = parts[1];
            int port;
            try { port = Integer.parseInt(parts[2]); } catch (Exception e) { port = 51831; }
            if (port <= 0 || port > 65535) port = 51831;

            String ip = p.getAddress().getHostAddress();
            if (id.equals(myId)) return;

            if (type == 'Q') reply(p.getAddress(), p.getPort());

            boolean changed = false;
            Device d = devices.get(id);
            if (d == null) {
                d = new Device(id, name, ip, port, false);
                devices.put(id, d);
                changed = true;
            } else {
                if (!d.name.equals(name) || !d.ip.equals(ip) || d.port != port) changed = true;
                d.name = name;
                d.ip = ip;
                d.port = port;
                d.lastSeen = System.currentTimeMillis();
            }
            if (changed && listener != null) listener.onDevicesChanged(devices());
        } catch (Exception ignored) {}
    }

    private void reply(InetAddress address, int port) {
        DatagramSocket s = socket;
        if (s == null) return;
        try {
            String text = "FT R " + myId + " " + myName + " " + tcpPort;
            byte[] data = text.getBytes(StandardCharsets.UTF_8);
            s.send(new DatagramPacket(data, data.length, address, port));
        } catch (Exception ignored) {}
    }

    private void expire() {
        long now = System.currentTimeMillis();
        boolean removed = false;
        Iterator<Map.Entry<String, Device>> it = devices.entrySet().iterator();
        while (it.hasNext()) {
            Device d = it.next().getValue();
            if (now - d.lastSeen > EXPIRE_MS) {
                it.remove();
                removed = true;
            }
        }
        if (removed && listener != null) listener.onDevicesChanged(devices());
    }

    /** 协议用空格分隔字段，昵称里的空白必须替换掉。 */
    private static String sanitize(String name) {
        if (name == null) return "Android";
        String s = name.trim().replaceAll("\\s+", "_").replaceAll("[^\\p{L}\\p{N}_.\\-]", "");
        if (s.isEmpty()) s = "Android";
        return s.length() > 40 ? s.substring(0, 40) : s;
    }

    String myId() {
        return myId;
    }

    static String formatEndpoint(Device d) {
        return String.format(Locale.US, "%s:%d", d.ip, d.port);
    }
}