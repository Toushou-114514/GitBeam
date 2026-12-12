package com.gitbeam.android;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public final class Prefs {

    private static final String FILE = "gitbeam";

    public static final int CACHE_5 = 5;
    public static final int CACHE_10 = 10;
    public static final int CACHE_30 = 30;
    public static final int CACHE_60 = 60;

    private final SharedPreferences sp;

    public Prefs(Context context) {
        this.sp = context.getApplicationContext().getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    public boolean isSiteEnabled(String site) {
        return sp.getBoolean("site_" + site, true);
    }

    public void setSiteEnabled(String site, boolean enabled) {
        sp.edit().putBoolean("site_" + site, enabled).apply();
    }

    public boolean optimize() {
        return sp.getBoolean("optimize", true);
    }

    public void setOptimize(boolean enabled) {
        sp.edit().putBoolean("optimize", enabled).apply();
    }

    public boolean blockIpv6() {
        return sp.getBoolean("block_ipv6", true);
    }

    public void setBlockIpv6(boolean enabled) {
        sp.edit().putBoolean("block_ipv6", enabled).apply();
    }

    public int cacheMinutes() {
        int value = sp.getInt("cache_minutes", CACHE_10);
        if (value != CACHE_5 && value != CACHE_10 && value != CACHE_30 && value != CACHE_60) {
            return CACHE_10;
        }
        return value;
    }

    public void setCacheMinutes(int minutes) {
        sp.edit().putInt("cache_minutes", minutes).apply();
    }

    public boolean logging() {
        return sp.getBoolean("logging", true);
    }

    public void setLogging(boolean enabled) {
        sp.edit().putBoolean("logging", enabled).apply();
    }

    public int dohIndex() {
        return sp.getInt("doh", 0);
    }

    public void setDohIndex(int index) {
        sp.edit().putInt("doh", index).apply();
    }

    public String language() {
        return sp.getString("lang", "");
    }

    public void setLanguage(String tag) {
        sp.edit().putString("lang", tag).apply();
    }

    public List<String> customDomains() {
        List<String> list = new ArrayList<>();
        String raw = sp.getString("custom", "");
        if (raw == null || raw.isEmpty()) {
            return list;
        }
        for (String part : raw.split(",")) {
            String value = part.trim();
            if (!value.isEmpty() && !list.contains(value)) {
                list.add(value);
            }
        }
        return list;
    }

    public void setCustomDomains(List<String> domains) {
        Set<String> unique = new LinkedHashSet<>(domains);
        sp.edit().putString("custom", String.join(",", unique)).apply();
    }

    public void addCustomDomain(String domain) {
        List<String> list = customDomains();
        if (!list.contains(domain)) {
            list.add(domain);
            setCustomDomains(list);
        }
    }

    public void removeCustomDomain(String domain) {
        List<String> list = customDomains();
        list.remove(domain);
        setCustomDomains(list);
    }

    public void clearCustomDomains() {
        sp.edit().remove("custom").apply();
    }

    public static final int THEME_SYSTEM = 0;
    public static final int THEME_LIGHT = 1;
    public static final int THEME_DARK = 2;

    public int theme() {
        int value = sp.getInt("theme", THEME_SYSTEM);
        return value < THEME_SYSTEM || value > THEME_DARK ? THEME_SYSTEM : value;
    }

    public void setTheme(int value) {
        sp.edit().putInt("theme", value).apply();
    }

    public boolean autoStart() {
        return sp.getBoolean("autostart", false);
    }

    public void setAutoStart(boolean enabled) {
        sp.edit().putBoolean("autostart", enabled).apply();
    }
}
