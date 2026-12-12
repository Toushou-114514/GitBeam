package com.gitbeam.android;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Small in-memory ring buffer so the UI can show what the tunnel is doing. */
public final class Diag {

    private static final int MAX = 120;
    private static final ArrayDeque<String> LINES = new ArrayDeque<>();
    private static final SimpleDateFormat TIME = new SimpleDateFormat("HH:mm:ss", Locale.US);

    public static volatile int intercepted;
    public static volatile int accelerated;
    public static volatile int dohOk;
    public static volatile int dohFail;

    private static volatile boolean enabled = true;

    private Diag() {
    }

    public static void setEnabled(boolean value) {
        enabled = value;
        if (!value) {
            clear();
        }
    }

    public static boolean enabled() {
        return enabled;
    }

    public static void log(String message) {
        if (!enabled) {
            return;
        }
        String stamp;
        synchronized (TIME) {
            stamp = TIME.format(new Date());
        }
        synchronized (LINES) {
            LINES.addFirst(stamp + "  " + message);
            while (LINES.size() > MAX) {
                LINES.removeLast();
            }
        }
    }

    public static List<String> lines() {
        synchronized (LINES) {
            return new ArrayList<>(LINES);
        }
    }

    public static void clear() {
        synchronized (LINES) {
            LINES.clear();
        }
        intercepted = 0;
        accelerated = 0;
        dohOk = 0;
        dohFail = 0;
    }
}
