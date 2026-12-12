package com.gitbeam.android;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.VpnService;
import android.os.Build;
import android.os.ParcelFileDescriptor;

import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

public class GitBeamVpnService extends VpnService {

    public static final String ACTION_START = "com.gitbeam.android.action.START";
    public static final String ACTION_STOP = "com.gitbeam.android.action.STOP";

    private static final String CHANNEL_ID = "gitbeam";
    private static final int NOTIFICATION_ID = 1;

    private static final String VPN_ADDRESS = "10.111.222.1";
    private static final String VPN_DNS = "10.111.222.2";

    private static final AtomicBoolean RUNNING = new AtomicBoolean(false);
    private static volatile DohResolver activeResolver;

    public static boolean isRunning() {
        return RUNNING.get();
    }

    public static int cachedDomains() {
        DohResolver resolver = activeResolver;
        return resolver == null ? 0 : resolver.size();
    }

    public static DohResolver resolver() {
        return activeResolver;
    }

    public static void clearCache() {
        DohResolver resolver = activeResolver;
        if (resolver != null) {
            resolver.clear();
        }
    }

    private ParcelFileDescriptor tun;
    private FileInputStream input;
    private FileOutputStream output;
    private Thread reader;
    private ExecutorService workers;
    private Prefs prefs;
    private volatile boolean starting;
    private volatile boolean stopRequested;
    private final Object writeLock = new Object();
    private final List<String> upstreams = new ArrayList<>();

    @Override
    public void onCreate() {
        super.onCreate();
        prefs = new Prefs(this);
        Diag.setEnabled(prefs.logging());
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            stopRequested = true;
            Diag.log("stop requested");
            shutdown();
            stopSelf();
            return START_NOT_STICKY;
        }
        startForegroundNotification();
        if (!RUNNING.get() && !starting) {
            starting = true;
            stopRequested = false;
            new Thread(() -> {
                try {
                    startVpn();
                } finally {
                    starting = false;
                }
            }, "gitbeam-start").start();
        }
        return START_STICKY;
    }

    private void startVpn() {
        Diag.setEnabled(prefs.logging());
        collectUpstreams();

        // Resolve the DoH endpoints before the tunnel exists, so the lookup does not
        // depend on the DNS server we are about to replace.
        final DohResolver resolver = new DohResolver(prefs, socket -> protect(socket));
        resolver.prepareEndpoints();

        Builder builder = new Builder();
        builder.setSession("GitBeam");
        builder.addAddress(VPN_ADDRESS, 24);
        builder.addDnsServer(VPN_DNS);
        builder.addRoute("10.111.222.0", 24);
        // Also take over the network's own resolvers. Some apps and the system fall back to
        // them, and then their queries would silently bypass us.
        for (String upstream : upstreams) {
            if (!upstream.startsWith("10.111.222.")) {
                builder.addRoute(upstream, 32);
            }
        }
        builder.setMtu(1500);
        builder.setBlocking(true);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            builder.setMetered(false);
        }

        try {
            tun = builder.establish();
        } catch (Exception e) {
            tun = null;
            Diag.log("establish failed: " + e.getClass().getSimpleName() + " " + e.getMessage());
        }
        if (tun == null || stopRequested) {
            resolver.close();
            if (tun != null) {
                try {
                    tun.close();
                } catch (Exception ignored) {
                }
                tun = null;
            }
            if (!stopRequested) {
                Diag.log("establish returned null");
            }
            stopSelf();
            return;
        }

        activeResolver = resolver;
        workers = Executors.newFixedThreadPool(8);
        input = new FileInputStream(tun.getFileDescriptor());
        output = new FileOutputStream(tun.getFileDescriptor());
        RUNNING.set(true);
        Diag.log("tunnel up, upstream " + String.join(",", upstreams));
        reader = new Thread(this::readLoop, "gitbeam-dns");
        reader.start();
        resolver.warmup(DomainRules.warmupTargets(prefs));
    }

    private void collectUpstreams() {
        upstreams.clear();
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            Network network = cm.getActiveNetwork();
            LinkProperties lp = cm.getLinkProperties(network);
            if (lp != null) {
                for (InetAddress address : lp.getDnsServers()) {
                    if (address instanceof Inet4Address) {
                        String host = address.getHostAddress();
                        if (host != null && !upstreams.contains(host)) {
                            upstreams.add(host);
                        }
                    }
                }
            }
        } catch (Exception ignored) {
        }
        if (upstreams.isEmpty()) {
            upstreams.add("223.5.5.5");
        }
        if (!upstreams.contains("119.29.29.29")) {
            upstreams.add("119.29.29.29");
        }
    }

    private void readLoop() {
        byte[] buffer = new byte[32768];
        while (RUNNING.get()) {
            int length;
            try {
                length = input.read(buffer);
            } catch (Exception e) {
                Diag.log("tun read stopped: " + e.getClass().getSimpleName());
                break;
            }
            if (length <= 0) {
                sleepQuietly(5);
                continue;
            }
            final byte[] packet = Arrays.copyOf(buffer, length);
            try {
                workers.execute(() -> handle(packet));
            } catch (Exception ignored) {
            }
        }
        RUNNING.set(false);
    }

    private static void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }

    private void handle(byte[] packet) {
        try {
            if (packet.length < 28) {
                return;
            }
            if (((packet[0] >> 4) & 0x0F) != 4) {
                return;
            }
            int headerLength = (packet[0] & 0x0F) * 4;
            if (headerLength < 20 || packet.length < headerLength + 8) {
                return;
            }
            if ((packet[9] & 0xFF) != 17) {
                return;
            }
            int sourcePort = ((packet[headerLength] & 0xFF) << 8) | (packet[headerLength + 1] & 0xFF);
            int destPort = ((packet[headerLength + 2] & 0xFF) << 8) | (packet[headerLength + 3] & 0xFF);
            if (destPort != 53) {
                return;
            }
            int udpLength = ((packet[headerLength + 4] & 0xFF) << 8) | (packet[headerLength + 5] & 0xFF);
            int dnsOffset = headerLength + 8;
            int dnsLength = Math.min(udpLength - 8, packet.length - dnsOffset);
            if (dnsLength < 12) {
                return;
            }

            DnsPacket.Query query = DnsPacket.parse(packet, dnsOffset, dnsLength);
            if (query == null) {
                return;
            }
            Diag.intercepted++;

            boolean accelerated = DomainRules.isEnabledDomain(query.name, prefs);
            DohResolver resolver = activeResolver;
            byte[] payload;

            if (accelerated && query.type == 1 && resolver != null) {
                Diag.accelerated++;
                List<String> ips = resolver.get(query.name);
                if (ips.isEmpty()) {
                    payload = forward(packet, dnsOffset, dnsLength);
                } else {
                    payload = DnsPacket.answers(packet, dnsOffset, query, ips, 60);
                    Diag.log("DNS " + query.name + " A -> " + ips.get(0));
                }
            } else if (accelerated && query.type == 28 && prefs.blockIpv6()) {
                Diag.accelerated++;
                payload = DnsPacket.empty(packet, dnsOffset, query);
            } else {
                payload = forward(packet, dnsOffset, dnsLength);
            }

            if (payload != null) {
                writeUdp(packet, sourcePort, destPort, payload);
            }
        } catch (Exception ignored) {
        }
    }

    private byte[] forward(byte[] packet, int dnsOffset, int dnsLength) {
        byte[] query = Arrays.copyOfRange(packet, dnsOffset, dnsOffset + dnsLength);
        for (String upstream : upstreams) {
            DatagramSocket socket = null;
            try {
                socket = new DatagramSocket();
                protect(socket);
                socket.setSoTimeout(2000);
                DatagramPacket request = new DatagramPacket(query, query.length,
                        InetAddress.getByName(upstream), 53);
                socket.send(request);
                byte[] buffer = new byte[1500];
                DatagramPacket response = new DatagramPacket(buffer, buffer.length);
                socket.receive(response);
                return Arrays.copyOf(buffer, response.getLength());
            } catch (Exception ignored) {
            } finally {
                if (socket != null) {
                    socket.close();
                }
            }
        }
        return null;
    }

    private void writeUdp(byte[] query, int sourcePort, int destPort, byte[] payload) {
        byte[] packet = Udp.reply(query, sourcePort, destPort, payload);
        synchronized (writeLock) {
            try {
                output.write(packet);
            } catch (Exception ignored) {
            }
        }
    }

    private void shutdown() {
        RUNNING.set(false);
        DohResolver resolver = activeResolver;
        activeResolver = null;
        if (resolver != null) {
            resolver.close();
        }
        try {
            if (tun != null) {
                tun.close();
            }
        } catch (Exception ignored) {
        }
        if (workers != null) {
            workers.shutdownNow();
        }
        if (reader != null) {
            reader.interrupt();
        }
        try {
            stopForeground(true);
        } catch (Exception ignored) {
        }
    }

    @Override
    public void onRevoke() {
        Diag.log("revoked by the system");
        shutdown();
        stopSelf();
        super.onRevoke();
    }

    @Override
    public void onDestroy() {
        shutdown();
        super.onDestroy();
    }

    private void startForegroundNotification() {
        NotificationManager manager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && manager != null) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID, "GitBeam", NotificationManager.IMPORTANCE_LOW);
            channel.setShowBadge(false);
            manager.createNotificationChannel(channel);
        }

        Intent intent = new Intent(this, MainActivity.class);
        PendingIntent pending = PendingIntent.getActivity(
                this, 0, intent, PendingIntent.FLAG_IMMUTABLE);

        Notification.Builder builder;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            builder = new Notification.Builder(this, CHANNEL_ID);
        } else {
            builder = new Notification.Builder(this);
        }
        Notification notification = builder
                .setContentTitle(getString(R.string.notification_title))
                .setContentText(getString(R.string.notification_text))
                .setSmallIcon(R.drawable.ic_stat)
                .setContentIntent(pending)
                .setOngoing(true)
                .build();
        startForeground(NOTIFICATION_ID, notification);
    }
}
