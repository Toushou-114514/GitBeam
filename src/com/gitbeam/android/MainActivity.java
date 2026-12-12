package com.gitbeam.android;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.net.VpnService;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.divider.MaterialDivider;
import com.google.android.material.floatingactionbutton.FloatingActionButton;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.snackbar.Snackbar;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

import java.util.List;

public class MainActivity extends AppCompatActivity {

    private static final int REQUEST_VPN = 1001;
    private static final int REQUEST_NOTIFICATIONS = 1002;

    private static final int TAB_ACCEL = 0;
    private static final int TAB_SETTINGS = 1;
    private static final int TAB_DIAG = 2;

    private static final int MATCH = Ui.MATCH;
    private static final int WRAP = Ui.WRAP;

    private static final String REPO_URL = "https://github.com/Toushou-114514/GitBeam";
    private static final String AUTHOR_URL = "https://github.com/Toushou-114514";
    private static final String VERSION = "1.1.0";

    private Prefs prefs;
    private Ui ui;
    private Handler handler;
    private int tab = TAB_ACCEL;

    private MaterialToolbar toolbar;
    private com.google.android.material.bottomnavigation.BottomNavigationView bottomNav;
    private final View[] pages = new View[3];

    private FloatingActionButton powerFab;
    private TextView statusTitle;
    private TextView statusDesc;
    private TextView statLine;
    private TextView warning;
    private TextView recent;
    private Boolean lastPowerState;

    private MaterialSwitch optimizeSwitch;
    private MaterialSwitch ipv6Switch;
    private MaterialSwitch loggingSwitch;
    private MaterialSwitch autostartSwitch;
    private TextView dohValue;
    private TextView cacheValue;
    private TextView customValue;
    private TextView themeValue;
    private TextView langValue;

    private TextView statIntercepted;
    private TextView statAccelerated;
    private TextView statDohOk;
    private TextView statDohFail;
    private TextView testValue;
    private TextView events;
    private String eventSignature = "";
    private String netSignature = "";

    private ImageView netIcon;
    private TextView netStatus;
    private TextView netDetail;
    private NetCheck.Result netResult;
    private boolean netTesting;
    private boolean netAutoDone;

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            refresh();
            handler.postDelayed(this, 1000);
        }
    };

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(LocaleHelper.wrap(base));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = new Prefs(this);
        ui = new Ui(this);
        handler = new Handler(Looper.getMainLooper());
        Diag.setEnabled(prefs.logging());
        setContentView(R.layout.activity_main);

        toolbar = findViewById(R.id.toolbar);
        toolbar.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == R.id.action_about) {
                showAbout();
                return true;
            }
            return false;
        });

        FrameLayout content = findViewById(R.id.content);
        LayoutInflater inflater = LayoutInflater.from(this);
        pages[TAB_ACCEL] = inflater.inflate(R.layout.page_accel, content, false);
        pages[TAB_SETTINGS] = inflater.inflate(R.layout.page_settings, content, false);
        pages[TAB_DIAG] = inflater.inflate(R.layout.page_diag, content, false);
        for (View page : pages) {
            page.setVisibility(View.GONE);
            content.addView(page, new FrameLayout.LayoutParams(MATCH, MATCH));
        }

        bottomNav = findViewById(R.id.bottom_nav);
        bottomNav.setOnItemSelectedListener(item -> {
            int index = tabIndex(item.getItemId());
            if (index >= 0) {
                applyTab(index);
            }
            return true;
        });

        bindAccel();
        bindSettings();
        bindDiag();

        requestNotificationPermission();
        // The listener applies the page; calling applyTab as well covers the
        // case where setSelectedItemId does not dispatch (already selected).
        bottomNav.setSelectedItemId(R.id.tab_accel);
        applyTab(TAB_ACCEL);
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.post(ticker);
        if (!netAutoDone) {
            netAutoDone = true;
            handler.postDelayed(this::runNetCheck, 400);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(ticker);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_VPN) {
            return;
        }
        if (resultCode == RESULT_OK) {
            startService(new Intent(this, GitBeamVpnService.class)
                    .setAction(GitBeamVpnService.ACTION_START));
        } else {
            toast(getString(R.string.vpn_denied));
        }
        handler.postDelayed(this::refresh, 400);
    }

    // ---------------------------------------------------------------- pages

    private static int tabIndex(int itemId) {
        if (itemId == R.id.tab_accel) {
            return TAB_ACCEL;
        }
        if (itemId == R.id.tab_settings) {
            return TAB_SETTINGS;
        }
        if (itemId == R.id.tab_diag) {
            return TAB_DIAG;
        }
        return -1;
    }

    private void applyTab(int index) {
        tab = index;
        for (int i = 0; i < pages.length; i++) {
            pages[i].setVisibility(i == index ? View.VISIBLE : View.GONE);
        }
        eventSignature = "";
        refresh();
    }

    private void bindAccel() {
        View page = pages[TAB_ACCEL];
        powerFab = page.findViewById(R.id.power_fab);
        powerFab.setOnClickListener(v -> toggle());

        statusTitle = page.findViewById(R.id.status_title);
        statusDesc = page.findViewById(R.id.status_desc);
        statLine = page.findViewById(R.id.stat_line);
        warning = page.findViewById(R.id.warning);
        recent = page.findViewById(R.id.recent);

        netIcon = page.findViewById(R.id.net_icon);
        netStatus = page.findViewById(R.id.net_status);
        netDetail = page.findViewById(R.id.net_detail);

        View netRow = page.findViewById(R.id.net_row);
        netRow.setOnClickListener(v -> runNetCheck());
        netDetail.setOnClickListener(v -> runNetCheck());
    }

    private void bindSettings() {
        View page = pages[TAB_SETTINGS];

        customValue = page.findViewById(R.id.custom_value);
        page.findViewById(R.id.row_custom_domains).setOnClickListener(v -> showDomainsDialog());

        dohValue = page.findViewById(R.id.doh_value);
        page.findViewById(R.id.row_doh).setOnClickListener(v -> showDohDialog());

        optimizeSwitch = page.findViewById(R.id.switch_optimize);
        optimizeSwitch.setChecked(prefs.optimize());
        optimizeSwitch.setOnCheckedChangeListener((button, checked) -> prefs.setOptimize(checked));

        ipv6Switch = page.findViewById(R.id.switch_ipv6);
        ipv6Switch.setChecked(prefs.blockIpv6());
        ipv6Switch.setOnCheckedChangeListener((button, checked) -> prefs.setBlockIpv6(checked));

        cacheValue = page.findViewById(R.id.cache_value);
        page.findViewById(R.id.row_cache).setOnClickListener(v -> showCacheDialog());

        loggingSwitch = page.findViewById(R.id.switch_logging);
        loggingSwitch.setChecked(prefs.logging());
        loggingSwitch.setOnCheckedChangeListener((button, checked) -> {
            prefs.setLogging(checked);
            Diag.setEnabled(checked);
            refresh();
        });

        autostartSwitch = page.findViewById(R.id.switch_autostart);
        autostartSwitch.setChecked(prefs.autoStart());
        autostartSwitch.setOnCheckedChangeListener((button, checked) -> prefs.setAutoStart(checked));

        themeValue = page.findViewById(R.id.theme_value);
        page.findViewById(R.id.row_theme).setOnClickListener(v -> showThemeDialog());

        langValue = page.findViewById(R.id.lang_value);
        page.findViewById(R.id.row_language).setOnClickListener(v -> showLanguageDialog());

        TextView aboutVersion = page.findViewById(R.id.about_version);
        aboutVersion.setText(getString(R.string.about_version, VERSION));
        page.findViewById(R.id.row_about).setOnClickListener(v -> showAbout());
    }

    private void bindDiag() {
        View page = pages[TAB_DIAG];
        statIntercepted = page.findViewById(R.id.stat_intercepted);
        statAccelerated = page.findViewById(R.id.stat_accelerated);
        statDohOk = page.findViewById(R.id.stat_doh_ok);
        statDohFail = page.findViewById(R.id.stat_doh_fail);
        testValue = page.findViewById(R.id.test_value);
        events = page.findViewById(R.id.events);

        page.findViewById(R.id.test_row).setOnClickListener(v -> runTest());

        MaterialButton clear = page.findViewById(R.id.clear_events);
        clear.setOnClickListener(v -> {
            Diag.clear();
            eventSignature = "";
            refresh();
        });
    }

    // ---------------------------------------------------------------- refresh

    private void refresh() {
        boolean running = GitBeamVpnService.isRunning();
        refreshHero(running);
        refreshSettings();
        if (tab == TAB_DIAG) {
            refreshDiag();
        }
    }

    private void refreshHero(boolean running) {
        if (powerFab == null) {
            return;
        }
        if (lastPowerState == null || lastPowerState != running) {
            lastPowerState = running;
            int container = ui.color(running ? R.color.md_primary : R.color.md_primary_container);
            int content = ui.color(running ? R.color.md_on_primary : R.color.md_on_primary_container);
            powerFab.setBackgroundTintList(ColorStateList.valueOf(container));
            powerFab.setImageTintList(ColorStateList.valueOf(content));
            powerFab.setContentDescription(getString(
                    running ? R.string.status_on : R.string.status_off));
        }

        statusTitle.setText(running ? R.string.status_on : R.string.status_off);
        statusTitle.setTextColor(ui.color(running ? R.color.md_success : R.color.md_on_surface));
        statusDesc.setText(running ? R.string.status_on_desc : R.string.status_off_desc);
        statLine.setText(getString(R.string.stat_line,
                GitBeamVpnService.cachedDomains(), Diag.intercepted));

        warning.setVisibility(privateDnsBypasses() ? View.VISIBLE : View.GONE);
        recent.setText(recentText());
        refreshNet();
    }

    private void runNetCheck() {
        if (netTesting) {
            return;
        }
        netTesting = true;
        netSignature = "";
        refreshNet();
        new Thread(() -> {
            final NetCheck.Result result = NetCheck.run(prefs);
            runOnUiThread(() -> {
                netResult = result;
                netTesting = false;
                netSignature = "";
                refreshNet();
            });
        }, "gitbeam-netcheck").start();
    }

    private void refreshNet() {
        if (netStatus == null) {
            return;
        }

        String status;
        String detail;
        int tone;
        if (netTesting) {
            status = getString(R.string.net_status_checking);
            detail = "";
            tone = R.color.md_primary;
        } else if (netResult == null) {
            status = getString(R.string.net_status_idle);
            detail = getString(R.string.net_hint);
            tone = R.color.md_on_surface_variant;
        } else {
            NetCheck.Result result = netResult;
            if (result.reachable) {
                status = getString(R.string.net_status_ok, result.handshakeMs);
                tone = R.color.md_success;
            } else {
                status = getString(R.string.net_status_fail);
                tone = R.color.md_warning;
            }

            StringBuilder builder = new StringBuilder(
                    getString(R.string.net_detail, result.dohMs, result.dohIps.size()));
            if (!result.dohOk) {
                builder.append('\n').append(getString(R.string.net_doh_blocked));
            } else if (result.reachable) {
                builder.append('\n').append(
                        getString(R.string.net_best, result.handshakeMs, result.bestIp));
            } else {
                builder.append('\n').append(getString(R.string.net_no_handshake));
            }
            if (result.polluted && !result.systemIps.isEmpty()) {
                builder.append('\n').append(
                        getString(R.string.net_polluted, result.systemIps.get(0)));
            }
            detail = builder.toString();
        }

        String signature = status + '|' + detail + '|' + tone;
        if (signature.equals(netSignature)) {
            return;
        }
        netSignature = signature;

        netStatus.setText(status);
        netStatus.setTextColor(ui.color(tone));
        netDetail.setText(detail);
        netIcon.setImageTintList(ColorStateList.valueOf(ui.color(tone)));
    }

    private String recentText() {
        List<String> lines = Diag.lines();
        if (lines.isEmpty()) {
            return getString(R.string.diag_empty);
        }
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < Math.min(3, lines.size()); i++) {
            if (i > 0) {
                builder.append('\n');
            }
            builder.append(lines.get(i));
        }
        return builder.toString();
    }

    private void refreshSettings() {
        if (dohValue == null) {
            return;
        }
        sync(optimizeSwitch, prefs.optimize());
        sync(ipv6Switch, prefs.blockIpv6());
        sync(loggingSwitch, prefs.logging());
        sync(autostartSwitch, prefs.autoStart());

        dohValue.setText(dohName());
        cacheValue.setText(getString(R.string.cache_value, prefs.cacheMinutes()));
        customValue.setText(getString(R.string.custom_count, prefs.customDomains().size()));
        themeValue.setText(themeName());
        langValue.setText(langName());
    }

    private void refreshDiag() {
        statIntercepted.setText(String.valueOf(Diag.intercepted));
        statAccelerated.setText(String.valueOf(Diag.accelerated));
        statDohOk.setText(String.valueOf(Diag.dohOk));
        statDohFail.setText(String.valueOf(Diag.dohFail));

        List<String> lines = Diag.lines();
        String signature = lines.size() + ":" + (lines.isEmpty() ? "" : lines.get(0));
        if (signature.equals(eventSignature)) {
            return;
        }
        eventSignature = signature;
        events.setText(lines.isEmpty()
                ? getString(R.string.diag_empty)
                : String.join("\n", lines));
    }

    private void sync(MaterialSwitch view, boolean checked) {
        if (view != null && view.isChecked() != checked) {
            view.setChecked(checked);
        }
    }

    // ---------------------------------------------------------------- dialogs

    private void showDohDialog() {
        String[] items = {
                getString(R.string.doh_auto),
                getString(R.string.doh_dnspod),
                getString(R.string.doh_ali),
                getString(R.string.doh_cloudflare),
                getString(R.string.doh_google)
        };
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.doh_title)
                .setSingleChoiceItems(items, prefs.dohIndex(), (dialog, which) -> {
                    prefs.setDohIndex(which);
                    GitBeamVpnService.clearCache();
                    dialog.dismiss();
                    refresh();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void showCacheDialog() {
        final int[] values = {Prefs.CACHE_5, Prefs.CACHE_10, Prefs.CACHE_30, Prefs.CACHE_60};
        String[] items = new String[values.length];
        int selected = 0;
        for (int i = 0; i < values.length; i++) {
            items[i] = getString(R.string.cache_value, values[i]);
            if (values[i] == prefs.cacheMinutes()) {
                selected = i;
            }
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.cache_title)
                .setSingleChoiceItems(items, selected, (dialog, which) -> {
                    prefs.setCacheMinutes(values[which]);
                    dialog.dismiss();
                    refresh();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void showThemeDialog() {
        final int[] values = {Prefs.THEME_SYSTEM, Prefs.THEME_LIGHT, Prefs.THEME_DARK};
        String[] items = {
                getString(R.string.theme_system),
                getString(R.string.theme_light),
                getString(R.string.theme_dark)
        };
        int selected = 0;
        for (int i = 0; i < values.length; i++) {
            if (values[i] == prefs.theme()) {
                selected = i;
            }
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.theme_title)
                .setSingleChoiceItems(items, selected, (dialog, which) -> {
                    prefs.setTheme(values[which]);
                    dialog.dismiss();
                    AppCompatDelegate.setDefaultNightMode(GitBeamApp.nightMode(values[which]));
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void showLanguageDialog() {
        final String[] tags = {"", "zh-CN", "zh-TW", "en"};
        String[] items = {
                getString(R.string.lang_system),
                getString(R.string.lang_zh_cn),
                getString(R.string.lang_zh_tw),
                getString(R.string.lang_en)
        };
        int selected = 0;
        String current = prefs.language();
        for (int i = 0; i < tags.length; i++) {
            if (tags[i].equals(current)) {
                selected = i;
            }
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.language_title)
                .setSingleChoiceItems(items, selected, (dialog, which) -> {
                    prefs.setLanguage(tags[which]);
                    dialog.dismiss();
                    recreate();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void showDomainsDialog() {
        List<String> domains = prefs.customDomains();

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(24), dp(4), dp(24), 0);

        TextView hint = new TextView(this);
        hint.setText(R.string.custom_domains_desc);
        ui.appearance(hint, com.google.android.material.R.style.TextAppearance_Material3_BodySmall);
        hint.setTextColor(ui.attr(com.google.android.material.R.attr.colorOnSurfaceVariant));
        hint.setPadding(0, 0, 0, dp(8));
        box.addView(hint);

        ScrollView scroll = new ScrollView(this);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(list);
        box.addView(scroll, new LinearLayout.LayoutParams(MATCH, dp(200)));

        final AlertDialog dialog = new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.custom_domains)
                .setView(box)
                .setPositiveButton(R.string.add_domain, null)
                .setNegativeButton(R.string.ok, null)
                .create();

        if (domains.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText(R.string.domains_empty);
            ui.appearance(empty, com.google.android.material.R.style.TextAppearance_Material3_BodyMedium);
            empty.setTextColor(ui.attr(com.google.android.material.R.attr.colorOnSurfaceVariant));
            list.addView(empty);
        } else {
            for (final String domain : domains) {
                TextView item = new TextView(this);
                item.setText(domain);
                ui.appearance(item, com.google.android.material.R.style.TextAppearance_Material3_BodyLarge);
                item.setTextColor(ui.attr(com.google.android.material.R.attr.colorOnSurface));
                item.setMinHeight(dp(48));
                item.setGravity(Gravity.CENTER_VERTICAL);
                item.setBackground(ui.attrDrawable(android.R.attr.selectableItemBackground));
                item.setOnClickListener(v -> {
                    prefs.removeCustomDomain(domain);
                    dialog.dismiss();
                    refresh();
                    showDomainsDialog();
                });
                list.addView(item);
                list.addView(new MaterialDivider(this),
                        new LinearLayout.LayoutParams(MATCH, WRAP));
            }
            TextView removeHint = new TextView(this);
            removeHint.setText(R.string.remove_hint);
            ui.appearance(removeHint,
                    com.google.android.material.R.style.TextAppearance_Material3_BodySmall);
            removeHint.setTextColor(ui.attr(com.google.android.material.R.attr.colorOnSurfaceVariant));
            removeHint.setPadding(0, dp(8), 0, 0);
            list.addView(removeHint);
        }

        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            dialog.dismiss();
            showAddDomainDialog();
        });
    }

    private void showAddDomainDialog() {
        TextInputLayout field = new TextInputLayout(this, null,
                com.google.android.material.R.attr.textInputOutlinedStyle);
        field.setHint(getString(R.string.domain_hint));

        TextInputEditText input = new TextInputEditText(field.getContext());
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        input.setSingleLine(true);
        field.addView(input, new LinearLayout.LayoutParams(MATCH, WRAP));

        FrameLayout wrapper = new FrameLayout(this);
        wrapper.setPadding(dp(24), dp(8), dp(24), 0);
        wrapper.addView(field);

        final AlertDialog dialog = new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.add_domain)
                .setView(wrapper)
                .setPositiveButton(R.string.add, null)
                .setNegativeButton(R.string.cancel, null)
                .create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String value = input.getText() == null ? "" : input.getText().toString().trim();
            if (!DomainRules.isValidDomain(value)) {
                toast(getString(R.string.domain_invalid));
                return;
            }
            prefs.addCustomDomain(DomainRules.normalize(value));
            toast(getString(R.string.domain_added));
            dialog.dismiss();
            refresh();
        });
    }

    private void showAbout() {
        View box = LayoutInflater.from(this).inflate(R.layout.dialog_about, null, false);
        ((TextView) box.findViewById(R.id.about_version))
                .setText(getString(R.string.about_version, VERSION));

        TextView repo = box.findViewById(R.id.link_repo);
        repo.setText(REPO_URL);
        repo.setOnClickListener(v -> openLink(REPO_URL));

        TextView author = box.findViewById(R.id.link_author);
        author.setText(AUTHOR_URL);
        author.setOnClickListener(v -> openLink(AUTHOR_URL));

        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.about_title)
                .setView(box)
                .setPositiveButton(R.string.ok, null)
                .show();
    }

    private void openLink(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception e) {
            toast(url);
        }
    }

    // ---------------------------------------------------------------- actions

    private void toggle() {
        if (GitBeamVpnService.isRunning()) {
            stopVpn();
        } else {
            startVpn();
        }
    }

    private void startVpn() {
        Intent prepare = VpnService.prepare(this);
        if (prepare != null) {
            try {
                startActivityForResult(prepare, REQUEST_VPN);
            } catch (Exception e) {
                toast(getString(R.string.vpn_denied));
                refresh();
            }
            return;
        }
        startService(new Intent(this, GitBeamVpnService.class)
                .setAction(GitBeamVpnService.ACTION_START));
        handler.postDelayed(this::refresh, 400);
        handler.postDelayed(this::runNetCheck, 1800);
    }

    private void stopVpn() {
        startService(new Intent(this, GitBeamVpnService.class)
                .setAction(GitBeamVpnService.ACTION_STOP));
        handler.postDelayed(this::refresh, 400);
        handler.postDelayed(this::runNetCheck, 1200);
    }

    private void runTest() {
        final DohResolver resolver = GitBeamVpnService.resolver();
        if (resolver == null) {
            testValue.setText(R.string.diag_off);
            return;
        }
        testValue.setText(R.string.test_running);
        new Thread(() -> {
            final DohResolver.TestResult result = resolver.test("github.com");
            runOnUiThread(() -> showTestResult(result));
        }, "gitbeam-test").start();
    }

    private void showTestResult(DohResolver.TestResult result) {
        if (!result.dohOk) {
            testValue.setText(R.string.test_report_fail);
            return;
        }
        String best = null;
        long bestMs = Long.MAX_VALUE;
        for (DohResolver.ProbeResult probe : result.probes) {
            if (probe.ok && probe.ms < bestMs) {
                bestMs = probe.ms;
                best = probe.ip;
            }
        }
        StringBuilder text = new StringBuilder(
                getString(R.string.test_report, result.ips.size(), result.dohMs));
        if (best != null) {
            text.append('\n').append(getString(R.string.test_best, best, bestMs));
        } else {
            text.append('\n').append(getString(R.string.test_all_failed));
        }
        testValue.setText(text.toString());
    }

    // ---------------------------------------------------------------- misc

    private String dohName() {
        switch (prefs.dohIndex()) {
            case 1:
                return getString(R.string.doh_dnspod);
            case 2:
                return getString(R.string.doh_ali);
            case 3:
                return getString(R.string.doh_cloudflare);
            case 4:
                return getString(R.string.doh_google);
            default:
                return getString(R.string.doh_auto);
        }
    }

    private String themeName() {
        switch (prefs.theme()) {
            case Prefs.THEME_LIGHT:
                return getString(R.string.theme_light);
            case Prefs.THEME_DARK:
                return getString(R.string.theme_dark);
            default:
                return getString(R.string.theme_system);
        }
    }

    private String langName() {
        switch (prefs.language()) {
            case "zh-CN":
                return getString(R.string.lang_zh_cn);
            case "zh-TW":
                return getString(R.string.lang_zh_tw);
            case "en":
                return getString(R.string.lang_en);
            default:
                return getString(R.string.lang_system);
        }
    }

    /** Private DNS set to a host name sends queries over DoT directly, bypassing us. */
    private boolean privateDnsBypasses() {
        try {
            String mode = Settings.Global.getString(getContentResolver(), "private_dns_mode");
            return "hostname".equals(mode);
        } catch (Exception e) {
            return false;
        }
    }

    private void requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},
                    REQUEST_NOTIFICATIONS);
        }
    }

    private int color(int res) {
        return ui.color(res);
    }

    private int dp(float value) {
        return ui.dp(value);
    }

    private void toast(String message) {
        View root = findViewById(R.id.root);
        Snackbar.make(root, message, Snackbar.LENGTH_SHORT)
                .setAnchorView(R.id.bottom_nav)
                .show();
    }
}
