package com.robby.noads;

import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.VpnService;
import android.os.ParcelFileDescriptor;
import android.util.Log;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * DNS-only VPN ad blocker.
 *
 * Only packets addressed to the DNS servers (8.8.8.8 / 8.8.4.4) are routed
 * into the tunnel. Lookups for known ad/tracking domains get a 0.0.0.0
 * answer; everything else is forwarded to Cloudflare DNS. All other app
 * traffic never enters the tunnel.
 */
public class AdBlockVpnService extends VpnService {
    public static final String ACTION_START = "com.robby.noads.START";
    public static final String ACTION_STOP = "com.robby.noads.STOP";
    public static final String PREFS = "noads";
    public static final String KEY_BLOCKED = "blocked_count";
    public static final String KEY_DOMAINS = "domain_count";

    private static final String TAG = "NoAds";
    private static volatile boolean running = false;

    /** Never block these, even if a parent domain is on a list. */
    private static final Set<String> WHITELIST = new HashSet<>(Arrays.asList(
            "google.com", "www.google.com", "mail.google.com", "drive.google.com",
            "docs.google.com", "play.google.com", "accounts.google.com",
            "android.clients.google.com", "gstatic.com", "www.gstatic.com",
            "ssl.gstatic.com", "fonts.gstatic.com", "fonts.googleapis.com",
            "youtube.com", "www.youtube.com", "m.youtube.com", "ytimg.com",
            "i.ytimg.com", "googlevideo.com", "facebook.com", "www.facebook.com",
            "graph.facebook.com", "instagram.com", "www.instagram.com",
            "whatsapp.com", "web.whatsapp.com", "messenger.com", "www.messenger.com",
            "spotify.com", "open.spotify.com", "netflix.com", "www.netflix.com",
            "amazon.com", "www.amazon.com", "twitch.tv", "www.twitch.tv",
            "reddit.com", "www.reddit.com", "discord.com", "telegram.org",
            "wikipedia.org", "en.wikipedia.org", "github.com", "www.github.com"
    ));

    private ParcelFileDescriptor tun;
    private Thread readerThread;
    private ExecutorService executor;
    private Set<String> blocklist = new HashSet<>();
    private final Object writeLock = new Object();
    private final Object countLock = new Object();

    public static boolean isRunning() {
        return running;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopVpn();
            stopSelf();
            return START_NOT_STICKY;
        }
        if (!running) {
            startVpn();
        }
        return START_STICKY;
    }

    private void startVpn() {
        blocklist = loadBlocklist();
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putInt(KEY_DOMAINS, blocklist.size()).apply();

        Builder builder = new Builder();
        builder.setSession("NoAds");
        builder.setMtu(1500);
        builder.addAddress("10.0.0.2", 32);
        builder.addRoute("8.8.8.8", 32);
        builder.addRoute("8.8.4.4", 32);
        builder.addDnsServer("8.8.8.8");
        builder.addDnsServer("8.8.4.4");
        builder.setBlocking(true);
        try {
            builder.addDisallowedApplication(getPackageName());
        } catch (PackageManager.NameNotFoundException ignored) {
        }

        tun = builder.establish();
        if (tun == null) {
            Log.e(TAG, "Failed to establish VPN");
            stopSelf();
            return;
        }
        running = true;
        executor = Executors.newCachedThreadPool();
        readerThread = new Thread(this::readLoop, "noads-reader");
        readerThread.start();
        Log.i(TAG, "NoAds running, " + blocklist.size() + " domains blocked");
    }

    private void stopVpn() {
        running = false;
        if (executor != null) {
            executor.shutdownNow();
            executor = null;
        }
        if (tun != null) {
            try { tun.close(); } catch (IOException ignored) {}
            tun = null;
        }
    }

    @Override
    public void onRevoke() {
        stopVpn();
        stopSelf();
    }

    @Override
    public void onDestroy() {
        stopVpn();
        super.onDestroy();
    }

    private Set<String> loadBlocklist() {
        Set<String> set = new HashSet<>(120000);
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                getAssets().open("blocklist.txt"), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                line = line.trim().toLowerCase(Locale.US);
                if (!line.isEmpty() && line.indexOf('.') > 0) {
                    set.add(line);
                }
            }
        } catch (IOException e) {
            Log.e(TAG, "Could not load blocklist", e);
        }
        return set;
    }

    private boolean isBlocked(String domain) {
        if (WHITELIST.contains(domain)) return false;
        String d = domain;
        while (d.indexOf('.') >= 0) {
            if (blocklist.contains(d)) return true;
            d = d.substring(d.indexOf('.') + 1);
        }
        return false;
    }

    private void readLoop() {
        FileInputStream in = new FileInputStream(tun.getFileDescriptor());
        byte[] buffer = new byte[32767];
        while (running) {
            int length;
            try {
                length = in.read(buffer);
            } catch (IOException e) {
                break;
            }
            if (length <= 0) {
                if (!running) break;
                continue;
            }
            byte[] packet = Arrays.copyOf(buffer, length);
            ExecutorService exec = executor;
            if (exec != null) {
                try {
                    exec.execute(() -> handlePacket(packet));
                } catch (Exception ignored) {
                    // Pool shut down while stopping.
                }
            }
        }
    }

    private void handlePacket(byte[] packet) {
        try {
            if (packet.length < 28) return;
            int version = (packet[0] >> 4) & 0xF;
            if (version != 4) return;
            int ihl = (packet[0] & 0xF) * 4;
            int protocol = packet[9] & 0xFF;
            if (protocol != 17) return; // UDP only
            byte[] srcIp = Arrays.copyOfRange(packet, 12, 16);
            byte[] dstIp = Arrays.copyOfRange(packet, 16, 20);
            int srcPort = u16(packet, ihl);
            int dstPort = u16(packet, ihl + 2);
            if (dstPort != 53) return;
            int udpLength = u16(packet, ihl + 4);
            int dnsStart = ihl + 8;
            int dnsLength = Math.min(udpLength - 8, packet.length - dnsStart);
            if (dnsLength < 12) return;
            byte[] query = Arrays.copyOfRange(packet, dnsStart, dnsStart + dnsLength);

            DnsQuestion question = parseQuestion(query);
            byte[] response;
            if (question != null && isBlocked(question.domain)) {
                response = buildBlockedResponse(query, question);
                incrementBlocked();
            } else {
                response = forward(query);
                if (response == null) {
                    response = buildErrorResponse(query, 2); // SERVFAIL
                }
            }
            writePacket(dstIp, dstPort, srcIp, srcPort, response);
        } catch (Exception e) {
            Log.w(TAG, "Packet handling failed", e);
        }
    }

    private byte[] forward(byte[] query) {
        String[] upstreams = {"1.1.1.1", "8.8.8.8"};
        for (String upstream : upstreams) {
            DatagramSocket socket = null;
            try {
                socket = new DatagramSocket();
                protect(socket);
                socket.setSoTimeout(4000);
                InetAddress address = InetAddress.getByName(upstream);
                socket.send(new DatagramPacket(query, query.length, address, 53));
                byte[] buf = new byte[4096];
                DatagramPacket reply = new DatagramPacket(buf, buf.length);
                socket.receive(reply);
                return Arrays.copyOf(reply.getData(), reply.getLength());
            } catch (IOException e) {
                // Try the next upstream.
            } finally {
                if (socket != null) socket.close();
            }
        }
        return null;
    }

    private void writePacket(byte[] srcIp, int srcPort, byte[] dstIp, int dstPort, byte[] payload) {
        int totalLength = 20 + 8 + payload.length;
        byte[] packet = new byte[totalLength];
        packet[0] = 0x45;
        put16(packet, 2, totalLength);
        packet[8] = 64; // TTL
        packet[9] = 17; // UDP
        System.arraycopy(srcIp, 0, packet, 12, 4);
        System.arraycopy(dstIp, 0, packet, 16, 4);
        put16(packet, 10, ipChecksum(packet, 20));
        put16(packet, 20, srcPort);
        put16(packet, 22, dstPort);
        put16(packet, 24, 8 + payload.length);
        // UDP checksum 0 is valid for IPv4.
        System.arraycopy(payload, 0, packet, 28, payload.length);
        synchronized (writeLock) {
            if (tun == null) return;
            try {
                FileOutputStream out = new FileOutputStream(tun.getFileDescriptor());
                out.write(packet);
            } catch (IOException ignored) {
            }
        }
    }

    private void incrementBlocked() {
        synchronized (countLock) {
            SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
            long count = prefs.getLong(KEY_BLOCKED, 0) + 1;
            prefs.edit().putLong(KEY_BLOCKED, count).apply();
        }
    }

    // ---- DNS helpers ----

    private static class DnsQuestion {
        String domain;
        int qtype;
        int questionEnd; // offset just past QTYPE/QCLASS
    }

    private static DnsQuestion parseQuestion(byte[] dns) {
        try {
            int qdcount = u16(dns, 4);
            if (qdcount < 1) return null;
            StringBuilder domain = new StringBuilder();
            int pos = 12;
            while (pos < dns.length) {
                int len = dns[pos] & 0xFF;
                if (len == 0) {
                    pos++;
                    break;
                }
                if ((len & 0xC0) != 0) return null; // compression not expected in a query
                if (domain.length() > 0) domain.append('.');
                domain.append(new String(dns, pos + 1, len, StandardCharsets.US_ASCII));
                pos += len + 1;
            }
            if (pos + 4 > dns.length) return null;
            DnsQuestion q = new DnsQuestion();
            q.domain = domain.toString().toLowerCase(Locale.US);
            q.qtype = u16(dns, pos);
            q.questionEnd = pos + 4;
            return q;
        } catch (Exception e) {
            return null;
        }
    }

    private static byte[] buildBlockedResponse(byte[] query, DnsQuestion q) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        // Header: copy ID, set QR+RA, keep RD, rcode 0.
        out.write(query[0]); out.write(query[1]);
        int flags = u16(query, 2);
        flags = 0x8000 | 0x0080 | (flags & 0x0100);
        out.write((flags >> 8) & 0xFF); out.write(flags & 0xFF);
        boolean answerable = (q.qtype == 1 || q.qtype == 28); // A or AAAA
        out.write(0); out.write(1);                        // QDCOUNT
        out.write(0); out.write(answerable ? 1 : 0);       // ANCOUNT
        out.write(0); out.write(0);                        // NSCOUNT
        out.write(0); out.write(0);                        // ARCOUNT
        out.write(query, 12, q.questionEnd - 12);
        if (answerable) {
            out.write(0xC0); out.write(0x0C);              // name pointer
            out.write((q.qtype >> 8) & 0xFF); out.write(q.qtype & 0xFF);
            out.write(0); out.write(1);                    // CLASS IN
            out.write(0); out.write(0); out.write(0); out.write(60); // TTL
            if (q.qtype == 1) {
                out.write(0); out.write(4);
                out.write(0); out.write(0); out.write(0); out.write(0); // 0.0.0.0
            } else {
                out.write(0); out.write(16);
                for (int i = 0; i < 16; i++) out.write(0); // ::
            }
        }
        return out.toByteArray();
    }

    private static byte[] buildErrorResponse(byte[] query, int rcode) {
        byte[] response = Arrays.copyOf(query, Math.min(query.length, 512));
        int flags = u16(query, 2);
        flags = 0x8000 | 0x0080 | (flags & 0x0100) | rcode;
        response[2] = (byte) ((flags >> 8) & 0xFF);
        response[3] = (byte) (flags & 0xFF);
        // Zero answer/authority/additional counts.
        for (int i = 6; i < 12; i++) response[i] = 0;
        return response;
    }

    private static int u16(byte[] b, int offset) {
        return ((b[offset] & 0xFF) << 8) | (b[offset + 1] & 0xFF);
    }

    private static void put16(byte[] b, int offset, int value) {
        b[offset] = (byte) ((value >> 8) & 0xFF);
        b[offset + 1] = (byte) (value & 0xFF);
    }

    private static int ipChecksum(byte[] header, int length) {
        long sum = 0;
        for (int i = 0; i < length; i += 2) {
            sum += ((header[i] & 0xFF) << 8) | (header[i + 1] & 0xFF);
        }
        while ((sum >> 16) != 0) {
            sum = (sum & 0xFFFF) + (sum >> 16);
        }
        return (int) (~sum & 0xFFFF);
    }
}
