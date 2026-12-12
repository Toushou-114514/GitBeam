package com.gitbeam.android;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class DomainRules {

    public static final String SITE_GITHUB = "github";

    /** github.com plus everything GitHub serves from its own name space. */
    private static final String[] GITHUB = {
            "github.com",
            "githubusercontent.com",
            "githubassets.com",
            "github.io",
            "github.dev",
            "githubapp.com",
            "githubpreview.dev",
            "githubstatus.com",
            "github.blog",
            "github.community",
            "github-cloud.s3.amazonaws.com",
            "ghcr.io",
            "git.io",
            "git-lfs.github.com",
            "ssh.github.com",
            "copilot-proxy.githubusercontent.com"
    };

    private DomainRules() {
    }

    public static String[] githubSuffixes() {
        return GITHUB;
    }

    public static boolean matches(String host, String[] suffixes) {
        if (host == null || suffixes == null) {
            return false;
        }
        String name = normalize(host);
        for (String suffix : suffixes) {
            if (name.equals(suffix) || name.endsWith("." + suffix)) {
                return true;
            }
        }
        return false;
    }

    public static boolean isEnabledDomain(String host, Prefs prefs) {
        if (host == null) {
            return false;
        }
        if (prefs.isSiteEnabled(SITE_GITHUB) && matches(host, GITHUB)) {
            return true;
        }
        List<String> custom = prefs.customDomains();
        return !custom.isEmpty() && matches(host, custom.toArray(new String[0]));
    }

    public static List<String> warmupTargets(Prefs prefs) {
        List<String> targets = new ArrayList<>();
        if (prefs.isSiteEnabled(SITE_GITHUB)) {
            targets.add("github.com");
            targets.add("github.githubassets.com");
            targets.add("avatars.githubusercontent.com");
            targets.add("api.github.com");
            targets.add("codeload.github.com");
            targets.add("raw.githubusercontent.com");
        }
        targets.addAll(prefs.customDomains());
        return targets;
    }

    public static String normalize(String host) {
        String name = host.toLowerCase(Locale.US);
        if (name.endsWith(".")) {
            name = name.substring(0, name.length() - 1);
        }
        return name;
    }

    public static boolean isValidDomain(String value) {
        if (value == null) {
            return false;
        }
        String name = normalize(value.trim());
        if (name.isEmpty() || name.length() > 253 || !name.contains(".")) {
            return false;
        }
        for (String label : name.split("\\.")) {
            if (label.isEmpty() || label.length() > 63) {
                return false;
            }
            if (label.startsWith("-") || label.endsWith("-")) {
                return false;
            }
            for (int i = 0; i < label.length(); i++) {
                char c = label.charAt(i);
                boolean ok = (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '-';
                if (!ok) {
                    return false;
                }
            }
        }
        return true;
    }
}
