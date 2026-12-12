package com.gitbeam.android;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * Answers one question: can this network reach GitHub right now?
 *
 * <p>It compares what the system resolver says with a DoH answer, then tries a real TLS
 * handshake (real host name, certificate check) against the addresses it got. A poisoned
 * system answer shows up as an address that never completes the handshake.
 */
public final class NetCheck {

    public static final class Result {
        public boolean systemDnsOk;
        public long systemDnsMs;
        public final List<String> systemIps = new ArrayList<>();

        public boolean dohOk;
        public long dohMs;
        public final List<String> dohIps = new ArrayList<>();

        public boolean reachable;
        public long handshakeMs = -1;
        public String bestIp;

        /** True when the address the system resolver returned cannot complete a handshake. */
        public boolean polluted;

        public long totalMs;
        public String error = "";
    }

    private static final long DNS_BUDGET_MS = 3500;
    private static final int PROBE_TIMEOUT_MS = 4000;
    private static final int SYSTEM_PROBE_TIMEOUT_MS = 3000;
    private static final int MAX_PROBES = 3;
    private static final String HOST = "github.com";

    private NetCheck() {
    }

    public static Result run(final Prefs prefs) {
        long started = System.currentTimeMillis();
        final Result result = new Result();
        ExecutorService pool = Executors.newCachedThreadPool(runnable -> {
            Thread thread = new Thread(runnable, "gitbeam-netcheck");
            thread.setDaemon(true);
            return thread;
        });

        try {
            // 1. What the system resolver hands out, i.e. what a browser would get.
            long dnsStart = System.currentTimeMillis();
            Future<List<String>> lookup = pool.submit(() -> lookup(HOST));
            try {
                result.systemIps.addAll(lookup.get(DNS_BUDGET_MS, TimeUnit.MILLISECONDS));
                result.systemDnsOk = !result.systemIps.isEmpty();
            } catch (Exception e) {
                lookup.cancel(true);
            }
            result.systemDnsMs = System.currentTimeMillis() - dnsStart;

            // Probe the system answers in the background while DoH is being queried.
            Future<long[]> systemProbe = null;
            if (result.systemDnsOk) {
                systemProbe = pool.submit(() -> bestHandshake(result.systemIps,
                        SYSTEM_PROBE_TIMEOUT_MS));
            }

            // 2. A clean DoH answer, using the same resolver order the tunnel uses.
            List<String> dohIps = new ArrayList<>();
            DohResolver resolver = new DohResolver(prefs, socket -> true);
            try {
                resolver.prepareEndpoints();
                long dohStart = System.currentTimeMillis();
                dohIps.addAll(resolver.answers(HOST));
                result.dohMs = System.currentTimeMillis() - dohStart;
                result.dohOk = !dohIps.isEmpty();
                result.dohIps.addAll(dohIps);
            } catch (Exception e) {
                result.error = e.getClass().getSimpleName();
            } finally {
                resolver.close();
            }

            // 3. Does any DoH address really serve GitHub over TLS?
            if (!dohIps.isEmpty()) {
                long[] best = bestHandshake(dohIps, PROBE_TIMEOUT_MS);
                if (best != null) {
                    result.reachable = true;
                    result.handshakeMs = best[0];
                    result.bestIp = dohIps.get((int) best[1]);
                }
            }

            // 4. Fall back to the system answer, and flag it when it is unusable.
            boolean systemTls = false;
            if (systemProbe != null) {
                try {
                    long[] best = systemProbe.get(
                            SYSTEM_PROBE_TIMEOUT_MS + 1000L, TimeUnit.MILLISECONDS);
                    systemTls = best != null;
                    if (systemTls && !result.reachable) {
                        result.reachable = true;
                        result.handshakeMs = best[0];
                        result.bestIp = result.systemIps.get((int) best[1]);
                    }
                } catch (Exception e) {
                    systemProbe.cancel(true);
                }
            }
            result.polluted = result.systemDnsOk && result.dohOk && !systemTls;

            if (result.reachable) {
                Diag.log("net check: OK via " + result.bestIp + " (" + result.handshakeMs + "ms)");
            } else {
                Diag.log("net check: no TLS handshake, " + result.dohIps.size() + " DoH answers");
            }
        } finally {
            pool.shutdownNow();
            result.totalMs = System.currentTimeMillis() - started;
        }
        return result;
    }

    /**
     * Probes up to {@link #MAX_PROBES} addresses in parallel.
     *
     * @return {bestMs, index} or null when none of them completed a handshake.
     */
    private static long[] bestHandshake(List<String> ips, int timeoutMs) {
        if (ips == null || ips.isEmpty()) {
            return null;
        }
        int count = Math.min(MAX_PROBES, ips.size());
        ExecutorService pool = Executors.newFixedThreadPool(count, runnable -> {
            Thread thread = new Thread(runnable, "gitbeam-netcheck-probe");
            thread.setDaemon(true);
            return thread;
        });
        try {
            List<Future<Long>> futures = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                final String ip = ips.get(i);
                futures.add(pool.submit(() -> handshake(ip, HOST, timeoutMs)));
            }
            long bestMs = Long.MAX_VALUE;
            int bestIndex = -1;
            for (int i = 0; i < count; i++) {
                long ms;
                try {
                    ms = futures.get(i).get(timeoutMs + 1000L, TimeUnit.MILLISECONDS);
                } catch (Exception e) {
                    futures.get(i).cancel(true);
                    ms = -1;
                }
                if (ms >= 0 && ms < bestMs) {
                    bestMs = ms;
                    bestIndex = i;
                }
            }
            return bestIndex < 0 ? null : new long[]{bestMs, bestIndex};
        } finally {
            pool.shutdownNow();
        }
    }

    private static List<String> lookup(String host) {
        List<String> ips = new ArrayList<>();
        try {
            for (InetAddress address : InetAddress.getAllByName(host)) {
                byte[] raw = address.getAddress();
                if (raw != null && raw.length == 4) {
                    String ip = address.getHostAddress();
                    if (ip != null && !ips.contains(ip)) {
                        ips.add(ip);
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return ips;
    }

    /** Returns the TLS handshake time in milliseconds, or -1 when it fails. */
    private static long handshake(String ip, String host, int timeoutMs) {
        long start = System.nanoTime();
        Socket raw = new Socket();
        try {
            raw.connect(new InetSocketAddress(ip, 443), timeoutMs);
            raw.setSoTimeout(timeoutMs);
            SSLSocket ssl = (SSLSocket) ((SSLSocketFactory) SSLSocketFactory.getDefault())
                    .createSocket(raw, host, 443, true);
            SSLParameters params = ssl.getSSLParameters();
            params.setEndpointIdentificationAlgorithm("HTTPS");
            ssl.setSSLParameters(params);
            ssl.setSoTimeout(timeoutMs);
            ssl.startHandshake();
            return (System.nanoTime() - start) / 1_000_000L;
        } catch (Exception e) {
            return -1;
        } finally {
            try {
                raw.close();
            } catch (Exception ignored) {
            }
        }
    }
}
