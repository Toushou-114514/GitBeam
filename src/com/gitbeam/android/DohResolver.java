package com.gitbeam.android;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;

import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * Resolves accelerated domains over DNS-over-HTTPS.
 *
 * <p>Requests go to a pinned IP while TLS is negotiated with the real host name, so the
 * resolver never depends on the system resolver it is replacing.
 */
public final class DohResolver {

    public interface Protector {
        boolean protect(Socket socket);
    }

    public static final class ProbeResult {
        public String ip;
        public long ms;
        public boolean ok;
    }

    public static final class TestResult {
        public boolean dohOk;
        public long dohMs;
        public final List<String> ips = new ArrayList<>();
        public final List<ProbeResult> probes = new ArrayList<>();
    }

    private static final String[] HOSTS = {
            "doh.pub",
            "dns.alidns.com",
            "cloudflare-dns.com",
            "dns.google"
    };

    private static final String[] PATHS = {
            "/dns-query",
            "/resolve",
            "/dns-query",
            "/resolve"
    };

    private static final String[][] BUILTIN_IPS = {
            {"1.12.12.12", "120.53.53.53"},
            {"223.5.5.5", "223.6.6.6"},
            {"1.1.1.1", "1.0.0.1"},
            {"8.8.8.8", "8.8.4.4"}
    };

    /** Last resort answers, used only when every DoH endpoint fails. */
    private static final String[][] FALLBACK = {
            {"github.com", "20.6.7.17", "20.205.243.166", "20.27.177.113"},
            {"api.github.com", "20.205.243.168", "20.6.7.17"},
            {"codeload.github.com", "20.247.166.65", "20.205.243.165"},
            {"github.githubassets.com", "185.199.110.215", "185.199.108.215", "185.199.109.215", "185.199.111.215"},
            {"githubusercontent.com", "185.199.108.133", "185.199.109.133", "185.199.110.133", "185.199.111.133"},
            {"github.io", "185.199.108.153", "185.199.109.153", "185.199.110.153", "185.199.111.153"}
    };

    private static final long FALLBACK_TTL_MS = 5 * 60 * 1000L;
    private static final int PROBE_TIMEOUT_MS = 1200;
    private static final long FETCH_BUDGET_MS = 4000L;

    private static final class Entry {
        final List<String> ips;
        final long expires;

        Entry(List<String> ips, long expires) {
            this.ips = ips;
            this.expires = expires;
        }
    }

    private final Prefs prefs;
    private final Protector protector;
    private final Map<String, Entry> cache = new ConcurrentHashMap<>();
    private final String[][] endpointIps = new String[HOSTS.length][];
    private final ExecutorService probes;
    private final ExecutorService background;
    private final Semaphore gate = new Semaphore(4);

    public DohResolver(Prefs prefs, Protector protector) {
        this.prefs = prefs;
        this.protector = protector;
        this.probes = Executors.newFixedThreadPool(4, daemon("gitbeam-probe"));
        this.background = Executors.newSingleThreadExecutor(daemon("gitbeam-warmup"));
    }

    private static ThreadFactory daemon(final String name) {
        return new ThreadFactory() {
            @Override
            public Thread newThread(Runnable runnable) {
                Thread thread = new Thread(runnable, name);
                thread.setDaemon(true);
                return thread;
            }
        };
    }

    /** Resolves the DoH hosts once, while the system resolver is still untouched. */
    public void prepareEndpoints() {
        for (int i = 0; i < HOSTS.length; i++) {
            List<String> ips = new ArrayList<>();
            try {
                for (InetAddress address : InetAddress.getAllByName(HOSTS[i])) {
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
            for (String ip : BUILTIN_IPS[i]) {
                if (!ips.contains(ip)) {
                    ips.add(ip);
                }
            }
            endpointIps[i] = ips.toArray(new String[0]);
        }
        Diag.log("DoH endpoints ready: " + describeEndpoints());
    }

    private String describeEndpoints() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < HOSTS.length; i++) {
            if (i > 0) {
                sb.append(", ");
            }
            sb.append(HOSTS[i]).append('=');
            String[] ips = endpointIps[i];
            sb.append(ips == null || ips.length == 0 ? "?" : ips[0]);
        }
        return sb.toString();
    }

    public int size() {
        return cache.size();
    }

    public void clear() {
        cache.clear();
        Diag.log("cache cleared");
    }

    public void close() {
        probes.shutdownNow();
        background.shutdownNow();
    }

    public void warmup(List<String> domains) {
        if (domains == null || domains.isEmpty()) {
            return;
        }
        background.execute(() -> {
            for (String domain : domains) {
                try {
                    get(domain);
                } catch (Exception ignored) {
                }
            }
        });
    }

    public List<String> get(String domain) {
        long now = System.currentTimeMillis();
        Entry cached = cache.get(domain);
        if (cached != null && cached.expires > now) {
            return cached.ips;
        }

        long started = System.currentTimeMillis();
        List<String> ips = resolve(domain);
        if (!ips.isEmpty()) {
            List<String> ordered = verifyAndOrder(domain, ips);
            cache.put(domain, new Entry(ordered, now + prefs.cacheMinutes() * 60_000L));
            Diag.dohOk++;
            Diag.log("DoH " + domain + " -> " + String.join(",", ordered)
                    + " (" + (System.currentTimeMillis() - started) + "ms)");
            return ordered;
        }

        List<String> fallback = fallbackFor(domain);
        Diag.dohFail++;
        if (!fallback.isEmpty()) {
            cache.put(domain, new Entry(fallback, now + FALLBACK_TTL_MS));
            Diag.log("DoH " + domain + " FAILED, built-in " + String.join(",", fallback));
            return fallback;
        }
        Diag.log("DoH " + domain + " FAILED, forwarded upstream");
        return cached != null ? cached.ips : Collections.<String>emptyList();
    }

    /** Raw DoH answers without the TLS probe step, for callers that time their own probes. */
    public List<String> answers(String domain) {
        List<String> ips = resolve(domain);
        return ips == null ? Collections.<String>emptyList() : ips;
    }

    public TestResult test(String domain) {
        TestResult result = new TestResult();
        long started = System.currentTimeMillis();
        List<String> ips = resolve(domain);
        result.dohMs = System.currentTimeMillis() - started;
        result.dohOk = !ips.isEmpty();
        result.ips.addAll(ips);
        for (String ip : ips) {
            ProbeResult probe = new ProbeResult();
            probe.ip = ip;
            probe.ms = handshake(ip, domain);
            probe.ok = probe.ms >= 0;
            result.probes.add(probe);
        }
        return result;
    }

    private List<String> resolve(String domain) {
        String query;
        try {
            query = URLEncoder.encode(domain, "UTF-8");
        } catch (Exception e) {
            return Collections.emptyList();
        }

        int chosen = prefs.dohIndex();
        int first = chosen >= 1 && chosen <= HOSTS.length ? chosen - 1 : -1;
        List<Integer> order = new ArrayList<>();
        if (first >= 0) {
            order.add(first);
        }
        for (int i = 0; i < HOSTS.length; i++) {
            if (i != first) {
                order.add(i);
            }
        }

        long deadline = System.currentTimeMillis() + FETCH_BUDGET_MS;
        for (int index : order) {
            if (System.currentTimeMillis() >= deadline) {
                break;
            }
            List<String> ips = fetch(index, query, deadline);
            if (!ips.isEmpty()) {
                return ips;
            }
        }
        return Collections.emptyList();
    }

    private List<String> fetch(int index, String query, long deadline) {
        String[] ips = endpointIps[index];
        if (ips == null) {
            return Collections.emptyList();
        }
        int attempts = 0;
        for (String ip : ips) {
            if (attempts++ >= 2 || System.currentTimeMillis() >= deadline) {
                break;
            }
            String body = httpGet(index, ip, query, deadline);
            if (body == null) {
                continue;
            }
            List<String> answers = parseAnswers(body);
            if (!answers.isEmpty()) {
                return answers;
            }
        }
        return Collections.emptyList();
    }

    private String httpGet(int index, String ip, String query, long deadline) {
        boolean acquired = false;
        Socket raw = new Socket();
        try {
            acquired = gate.tryAcquire(1200, TimeUnit.MILLISECONDS);
            if (!acquired) {
                return null;
            }
            protector.protect(raw);
            long remaining = deadline - System.currentTimeMillis();
            if (remaining < 300) {
                return null;
            }
            raw.connect(new InetSocketAddress(ip, 443), (int) Math.min(900L, remaining));
            int soTimeout = (int) Math.min(2200L, Math.max(600L, deadline - System.currentTimeMillis()));
            raw.setSoTimeout(soTimeout);

            SSLSocket ssl = (SSLSocket) ((SSLSocketFactory) SSLSocketFactory.getDefault())
                    .createSocket(raw, HOSTS[index], 443, true);
            SSLParameters params = ssl.getSSLParameters();
            params.setEndpointIdentificationAlgorithm("HTTPS");
            ssl.setSSLParameters(params);
            ssl.setSoTimeout(soTimeout);
            ssl.startHandshake();

            String request = "GET " + PATHS[index] + "?type=A&name=" + query + " HTTP/1.1\r\n"
                    + "Host: " + HOSTS[index] + "\r\n"
                    + "Accept: application/dns-json\r\n"
                    + "User-Agent: GitBeam/1.1\r\n"
                    + "Connection: close\r\n\r\n";
            OutputStream out = ssl.getOutputStream();
            out.write(request.getBytes(StandardCharsets.US_ASCII));
            out.flush();

            return Http.readResponse(ssl.getInputStream());
        } catch (Exception e) {
            return null;
        } finally {
            if (acquired) {
                gate.release();
            }
            try {
                raw.close();
            } catch (Exception ignored) {
            }
        }
    }

    private static List<String> parseAnswers(String json) {
        try {
            JSONObject root = new JSONObject(json);
            if (root.optInt("Status", 0) != 0) {
                return Collections.emptyList();
            }
            JSONArray answer = root.optJSONArray("Answer");
            if (answer == null) {
                return Collections.emptyList();
            }
            List<String> ips = new ArrayList<>();
            for (int i = 0; i < answer.length() && ips.size() < 4; i++) {
                JSONObject record = answer.optJSONObject(i);
                if (record == null || record.optInt("type", 0) != 1) {
                    continue;
                }
                String data = record.optString("data", "");
                if (isIpv4(data) && !ips.contains(data)) {
                    ips.add(data);
                }
            }
            return ips;
        } catch (Exception e) {
            return Collections.emptyList();
        }
    }

    /**
     * Keeps only addresses that complete a TLS handshake for this host name, fastest first.
     * A plain TCP connect is not enough: block pages and wrong servers also accept TCP.
     */
    private List<String> verifyAndOrder(String host, List<String> ips) {
        if (!prefs.optimize() || ips.size() < 2) {
            return ips;
        }
        final List<String> candidates = new ArrayList<>(ips.subList(0, Math.min(4, ips.size())));
        List<Future<Long>> futures = new ArrayList<>(candidates.size());
        for (String ip : candidates) {
            futures.add(probes.submit(() -> handshake(ip, host)));
        }
        final long[] times = new long[candidates.size()];
        for (int i = 0; i < futures.size(); i++) {
            try {
                times[i] = futures.get(i).get(2000, TimeUnit.MILLISECONDS);
            } catch (Exception e) {
                times[i] = -1;
            }
        }
        List<String> reachable = new ArrayList<>(candidates.size());
        for (int i = 0; i < candidates.size(); i++) {
            if (times[i] >= 0) {
                reachable.add(candidates.get(i));
            }
        }
        if (reachable.isEmpty()) {
            Diag.log("verify " + host + ": no TLS handshake succeeded");
            return ips;
        }
        Integer[] order = new Integer[reachable.size()];
        for (int i = 0; i < order.length; i++) {
            order[i] = i;
        }
        final List<String> pool = reachable;
        Arrays.sort(order, (a, b) -> Long.compare(timeOf(times, candidates, pool.get(a)),
                timeOf(times, candidates, pool.get(b))));
        List<String> ordered = new ArrayList<>(reachable.size());
        for (int i : order) {
            ordered.add(pool.get(i));
        }
        return ordered;
    }

    private static long timeOf(long[] times, List<String> candidates, String ip) {
        int index = candidates.indexOf(ip);
        return index < 0 ? Long.MAX_VALUE : times[index];
    }

    /** Returns the TLS handshake time in milliseconds, or -1 when it fails. */
    private long handshake(String ip, String host) {
        long start = System.nanoTime();
        Socket raw = new Socket();
        try {
            protector.protect(raw);
            raw.connect(new InetSocketAddress(ip, 443), PROBE_TIMEOUT_MS);
            raw.setSoTimeout(PROBE_TIMEOUT_MS);
            SSLSocket ssl = (SSLSocket) ((SSLSocketFactory) SSLSocketFactory.getDefault())
                    .createSocket(raw, host, 443, true);
            SSLParameters params = ssl.getSSLParameters();
            params.setEndpointIdentificationAlgorithm("HTTPS");
            ssl.setSSLParameters(params);
            ssl.setSoTimeout(PROBE_TIMEOUT_MS);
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

    private static List<String> fallbackFor(String host) {
        if (host == null) {
            return Collections.emptyList();
        }
        String name = DomainRules.normalize(host);
        String best = null;
        int bestLength = -1;
        for (String[] row : FALLBACK) {
            String suffix = row[0];
            if (name.equals(suffix)) {
                best = suffix;
                break;
            }
            if (name.endsWith("." + suffix) && suffix.length() > bestLength) {
                best = suffix;
                bestLength = suffix.length();
            }
        }
        if (best == null) {
            return Collections.emptyList();
        }
        for (String[] row : FALLBACK) {
            if (row[0].equals(best)) {
                List<String> ips = new ArrayList<>(row.length - 1);
                for (int i = 1; i < row.length; i++) {
                    ips.add(row[i]);
                }
                return ips;
            }
        }
        return Collections.emptyList();
    }

    private static boolean isIpv4(String value) {
        if (value == null) {
            return false;
        }
        String[] parts = value.split("\\.");
        if (parts.length != 4) {
            return false;
        }
        for (String part : parts) {
            try {
                int v = Integer.parseInt(part);
                if (v < 0 || v > 255) {
                    return false;
                }
            } catch (Exception e) {
                return false;
            }
        }
        return true;
    }
}
