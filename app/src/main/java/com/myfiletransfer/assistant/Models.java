package com.myfiletransfer.assistant;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** 数据模型与配置存储。 */
final class Models {
    private Models() {}
}

final class Device {
    String id;
    String name;
    String ip;
    int port;
    long lastSeen;
    boolean manual;

    Device(String id, String name, String ip, int port, boolean manual) {
        this.id = id;
        this.name = name;
        this.ip = ip;
        this.port = port;
        this.manual = manual;
        this.lastSeen = System.currentTimeMillis();
    }

    String endpoint() {
        return ip + ":" + port;
    }

    String statusText() {
        return manual ? "手动" : "在线";
    }
}

final class SendItem {
    Uri uri;
    String name;
    String relativeName;
    long size;

    SendItem(Uri uri, String name, String relativeName, long size) {
        this.uri = uri;
        this.name = name;
        this.relativeName = relativeName;
        this.size = size;
    }
}

final class RecvLog {
    String time;
    String name;
    String sizeText;
    String status;
    String detail;
}

final class Fmt {
    private Fmt() {}

    static String size(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format(Locale.US, "%.1f KB", bytes / 1024.0);
        if (bytes < 1024L * 1024 * 1024) return String.format(Locale.US, "%.2f MB", bytes / 1024.0 / 1024);
        return String.format(Locale.US, "%.2f GB", bytes / 1024.0 / 1024 / 1024);
    }

    static String speed(double bytesPerSecond) {
        if (bytesPerSecond <= 0) return "--";
        return size((long) bytesPerSecond) + "/s";
    }

    static long total(List<SendItem> items) {
        long sum = 0;
        for (SendItem i : items) sum += i.size;
        return sum;
    }

    static List<SendItem> copy(List<SendItem> src) {
        return new ArrayList<>(src);
    }
}

final class Prefs {
    private static final String FILE = "mfta";
    private final SharedPreferences sp;

    Prefs(Context c) {
        sp = c.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    String nickname() {
        return sp.getString("nickname", defaultNickname());
    }

    void nickname(String v) {
        sp.edit().putString("nickname", v).apply();
    }

    int tcpPort() {
        return sp.getInt("tcp_port", 51831);
    }

    int udpPort() {
        return sp.getInt("udp_port", 51830);
    }

    void ports(int tcp, int udp) {
        sp.edit().putInt("tcp_port", tcp).putInt("udp_port", udp).apply();
    }

    String lastIp() {
        return sp.getString("last_ip", "");
    }

    void lastIp(String v) {
        sp.edit().putString("last_ip", v).apply();
    }

    private static String defaultNickname() {
        String model = android.os.Build.MODEL;
        if (model == null || model.trim().isEmpty()) model = "Android";
        return model.trim();
    }
}