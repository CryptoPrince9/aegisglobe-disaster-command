package com.aegisglobe.disastercommand;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.location.Location;
import android.net.Uri;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import com.aegisglobe.disastercommand.HazardDatabaseHelper.GuardSettings;
import com.aegisglobe.disastercommand.InformRiskStore.InformEntry;
import com.aegisglobe.disastercommand.ProximityEvaluator.HazardRecord;
import com.aegisglobe.disastercommand.ProximityEvaluator.WatchlistLocation;

import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Pure native Android UI controller hosting Live Alerts, Citizen Guard & Watchlist,
 * and Offline Survival Checklists + Consultant Brief Generator backed by SQLite & INFORM Risk.
 */
public final class NativeTabsController {

    public interface HostCallbacks {
        void onRequestSync();
        void onFlyToHazardOnGlobe(HazardRecord hazard);
        void onArmGuard(double radiusKm, String minSeverity, boolean dndOverride, boolean sirenWatchlist);
        void onDisarmGuard();
        void onTestSiren();
        void onOpenNotificationSettings();
        void onOpenExternalUrl(Uri uri);
    }

    private static final int BG_GROUND = Color.parseColor("#070B12");
    private static final int BG_CARD = Color.parseColor("#0F172A");
    private static final int BG_ELEVATED = Color.parseColor("#162238");
    private static final int BORDER_SUBTLE = Color.parseColor("#1E3352");
    private static final int TEXT_PRIMARY = Color.parseColor("#F8FAFC");
    private static final int TEXT_SECONDARY = Color.parseColor("#94A3B8");
    private static final int ACCENT_CYAN = Color.parseColor("#22D3EE");
    private static final int ACCENT_RED = Color.parseColor("#EF4444");
    private static final int ACCENT_ORANGE = Color.parseColor("#F97316");
    private static final int ACCENT_GREEN = Color.parseColor("#22C55E");

    private final Context context;
    private final HostCallbacks callbacks;
    private InformRiskStore informStore = InformRiskStore.empty();
    private List<HazardRecord> cachedHazards = new ArrayList<>();
    private String lastSyncedAt = "";

    // Alerts Tab views & filter state
    private LinearLayout alertsRoot;
    private LinearLayout alertsListContainer;
    private TextView alertsSummaryText;
    private String searchQuery = "";
    private String domainFilter = "all";
    private String severityFilter = "all";
    private boolean sortByInformPriority = false;
    private Button btnDomainAll;
    private Button btnDomainNat;
    private Button btnDomainNonNat;
    private Button btnSevAll;
    private Button btnSevRed;
    private Button btnSevOrange;
    private Button btnSortMode;

    // Guard Tab views
    private LinearLayout guardRoot;
    private TextView guardStatusTitle;
    private TextView guardCoordsText;
    private Button btnToggleGuard;
    private Spinner radiusSpinner;
    private Spinner minSevSpinner;
    private Switch switchDnd;
    private Switch switchWatchlistSiren;
    private LinearLayout watchlistContainer;
    private boolean bindingGuardUi = false;

    // Brief & Checklists Tab views
    private LinearLayout briefRoot;
    private TextView briefMetricsText;
    private TextView briefPreviewText;
    private LinearLayout checklistStepsContainer;
    private String latestMarkdownBrief = "";

    public NativeTabsController(Context context, HostCallbacks callbacks) {
        this.context = context;
        this.callbacks = callbacks;
    }

    public void setInformStore(InformRiskStore store) {
        this.informStore = store != null ? store : InformRiskStore.empty();
        refreshAllTabs();
    }

    public void updateData(List<HazardRecord> hazards, String syncedAt) {
        this.cachedHazards = hazards != null ? new ArrayList<>(hazards) : new ArrayList<HazardRecord>();
        this.lastSyncedAt = syncedAt != null ? syncedAt : "";
        refreshAllTabs();
    }

    public void refreshAllTabs() {
        renderAlertsList();
        renderGuardState();
        renderBriefSummary();
    }

    // =========================================================================
    // TAB 1: NATIVE LIVE ALERTS FEED (SQLite + Search + Domain/Severity + INFORM)
    // =========================================================================
    public View buildAlertsTab() {
        alertsRoot = new LinearLayout(context);
        alertsRoot.setOrientation(LinearLayout.VERTICAL);
        alertsRoot.setBackgroundColor(BG_GROUND);
        alertsRoot.setPadding(dp(12), dp(10), dp(12), dp(8));

        // Search + Sync Row
        LinearLayout searchRow = new LinearLayout(context);
        searchRow.setOrientation(LinearLayout.HORIZONTAL);
        searchRow.setGravity(Gravity.CENTER_VERTICAL);

        EditText searchInput = new EditText(context);
        searchInput.setHint("Search city, country, GLIDE, hazard...");
        searchInput.setHintTextColor(TEXT_SECONDARY);
        searchInput.setTextColor(TEXT_PRIMARY);
        searchInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        searchInput.setSingleLine(true);
        searchInput.setPadding(dp(12), dp(8), dp(12), dp(8));
        searchInput.setBackground(roundedBox(BG_CARD, BORDER_SUBTLE, 8));
        searchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override
            public void afterTextChanged(Editable s) {
                searchQuery = s != null ? s.toString().trim().toLowerCase(Locale.US) : "";
                renderAlertsList();
            }
        });
        LinearLayout.LayoutParams searchLp = new LinearLayout.LayoutParams(0, dp(42), 1f);
        searchLp.rightMargin = dp(8);
        searchRow.addView(searchInput, searchLp);

        Button syncBtn = pillButton("Sync", ACCENT_CYAN, Color.parseColor("#07131B"));
        syncBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Toast.makeText(context, "Syncing live disaster feeds...", Toast.LENGTH_SHORT).show();
                callbacks.onRequestSync();
            }
        });
        searchRow.addView(syncBtn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(42)));
        alertsRoot.addView(searchRow);

        // Domain Filter Chips
        LinearLayout domainRow = new LinearLayout(context);
        domainRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowLp.topMargin = dp(8);

        btnDomainAll = chipButton("All", true);
        btnDomainNat = chipButton("Natural", false);
        btnDomainNonNat = chipButton("Non-Natural", false);
        btnSortMode = chipButton("Sort: Severity", false);

        btnDomainAll.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { domainFilter = "all"; updateFilterChipStyles(); renderAlertsList(); }
        });
        btnDomainNat.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { domainFilter = "natural"; updateFilterChipStyles(); renderAlertsList(); }
        });
        btnDomainNonNat.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { domainFilter = "non_natural"; updateFilterChipStyles(); renderAlertsList(); }
        });
        btnSortMode.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                sortByInformPriority = !sortByInformPriority;
                btnSortMode.setText(sortByInformPriority ? "Sort: INFORM" : "Sort: Severity");
                updateFilterChipStyles();
                renderAlertsList();
            }
        });

        addRowChild(domainRow, btnDomainAll, dp(6));
        addRowChild(domainRow, btnDomainNat, dp(6));
        addRowChild(domainRow, btnDomainNonNat, dp(6));
        domainRow.addView(btnSortMode);
        alertsRoot.addView(domainRow, rowLp);

        // Severity Filter Chips
        LinearLayout sevRow = new LinearLayout(context);
        sevRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams sevRowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sevRowLp.topMargin = dp(6);
        btnSevAll = chipButton("Any Severity", true);
        btnSevRed = chipButton("Red", false);
        btnSevOrange = chipButton("Red + Orange", false);
        btnSevAll.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { severityFilter = "all"; updateFilterChipStyles(); renderAlertsList(); }
        });
        btnSevRed.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { severityFilter = "red"; updateFilterChipStyles(); renderAlertsList(); }
        });
        btnSevOrange.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { severityFilter = "orange"; updateFilterChipStyles(); renderAlertsList(); }
        });
        addRowChild(sevRow, btnSevAll, dp(6));
        addRowChild(sevRow, btnSevRed, dp(6));
        sevRow.addView(btnSevOrange);
        alertsRoot.addView(sevRow, sevRowLp);

        alertsSummaryText = new TextView(context);
        alertsSummaryText.setTextColor(TEXT_SECONDARY);
        alertsSummaryText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        alertsSummaryText.setPadding(dp(2), dp(8), dp(2), dp(6));
        alertsRoot.addView(alertsSummaryText);

        ScrollView scroll = new ScrollView(context);
        alertsListContainer = new LinearLayout(context);
        alertsListContainer.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(alertsListContainer, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        alertsRoot.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        renderAlertsList();
        return alertsRoot;
    }

    private void updateFilterChipStyles() {
        if (btnDomainAll == null) return;
        styleChip(btnDomainAll, "all".equals(domainFilter));
        styleChip(btnDomainNat, "natural".equals(domainFilter));
        styleChip(btnDomainNonNat, "non_natural".equals(domainFilter));
        styleChip(btnSortMode, sortByInformPriority);
        styleChip(btnSevAll, "all".equals(severityFilter));
        styleChip(btnSevRed, "red".equals(severityFilter));
        styleChip(btnSevOrange, "orange".equals(severityFilter));
    }

    private void renderAlertsList() {
        if (alertsListContainer == null || alertsSummaryText == null) return;
        alertsListContainer.removeAllViews();

        List<HazardRecord> filtered = new ArrayList<>();
        for (HazardRecord h : cachedHazards) {
            if ("natural".equals(domainFilter) && !"natural".equals(h.domain)) continue;
            if ("non_natural".equals(domainFilter) && !"non_natural".equals(h.domain)) continue;
            if ("red".equals(severityFilter) && !"red".equals(h.severity)) continue;
            if ("orange".equals(severityFilter) && !"red".equals(h.severity) && !"orange".equals(h.severity)) continue;
            if (!searchQuery.isEmpty()) {
                String hay = (h.title + " " + h.country + " " + h.category + " " + h.glideId + " " + h.sourceName)
                        .toLowerCase(Locale.US);
                if (!hay.contains(searchQuery)) continue;
            }
            filtered.add(h);
        }

        if (sortByInformPriority) {
            Collections.sort(filtered, new Comparator<HazardRecord>() {
                @Override
                public int compare(HazardRecord a, HazardRecord b) {
                    double pa = InformRiskStore.computeRiskWeightedPriority(
                            a.severityScore, informStore.lookupCountry(a.country), a.populationExposed);
                    double pb = InformRiskStore.computeRiskWeightedPriority(
                            b.severityScore, informStore.lookupCountry(b.country), b.populationExposed);
                    return Double.compare(pb, pa);
                }
            });
        }

        alertsSummaryText.setText(String.format(Locale.US,
                "Showing %d of %d alerts · %s · %s",
                Math.min(60, filtered.size()),
                cachedHazards.size(),
                informStore.getReleaseName(),
                lastSyncedAt.isEmpty() ? "Offline Cache" : lastSyncedAt));

        if (filtered.isEmpty()) {
            TextView empty = new TextView(context);
            empty.setText("No active hazards match your current filters.");
            empty.setTextColor(TEXT_SECONDARY);
            empty.setPadding(dp(12), dp(24), dp(12), dp(24));
            alertsListContainer.addView(empty);
            return;
        }

        NumberFormat nf = NumberFormat.getIntegerInstance(Locale.US);
        int limit = Math.min(60, filtered.size());
        for (int i = 0; i < limit; i++) {
            final HazardRecord h = filtered.get(i);
            LinearLayout card = new LinearLayout(context);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackground(roundedBox(BG_CARD, BORDER_SUBTLE, 10));
            card.setPadding(dp(12), dp(10), dp(12), dp(10));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(8);

            // Top badge row
            LinearLayout topRow = new LinearLayout(context);
            topRow.setOrientation(LinearLayout.HORIZONTAL);
            topRow.setGravity(Gravity.CENTER_VERTICAL);

            TextView sevBadge = badgeText(h.severity.toUpperCase(Locale.US), severityColor(h.severity), Color.WHITE);
            addRowChild(topRow, sevBadge, dp(6));

            TextView catBadge = badgeText(
                    ("natural".equals(h.domain) ? "NAT" : "NON-NAT") + " · " + (h.category.isEmpty() ? h.subcategory : h.category),
                    BG_ELEVATED, TEXT_SECONDARY);
            addRowChild(topRow, catBadge, dp(6));

            InformEntry inf = informStore.lookupCountry(h.country);
            if (inf != null) {
                TextView infBadge = badgeText(
                        String.format(Locale.US, "INFORM %.1f", inf.risk),
                        informBgColor(inf.risk), Color.WHITE);
                topRow.addView(infBadge);
            }
            card.addView(topRow);

            TextView title = new TextView(context);
            title.setText(h.title);
            title.setTextColor(TEXT_PRIMARY);
            title.setTypeface(Typeface.DEFAULT_BOLD);
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
            title.setPadding(0, dp(5), 0, dp(3));
            card.addView(title);

            StringBuilder metaSb = new StringBuilder();
            metaSb.append(h.country != null && !h.country.isEmpty() ? h.country : "Global");
            metaSb.append(" · ").append(h.sourceName).append(" [").append(h.provenance).append("]");
            if (h.populationExposed > 0) {
                metaSb.append(" · Exposed: ").append(nf.format(h.populationExposed));
            }
            if (InformRiskStore.isValidGlideId(h.glideId)) {
                metaSb.append(" · GLIDE: ").append(h.glideId);
            }
            TextView meta = new TextView(context);
            meta.setText(metaSb.toString());
            meta.setTextColor(TEXT_SECONDARY);
            meta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            card.addView(meta);

            card.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showNativeHazardDetailDialog(h);
                }
            });
            alertsListContainer.addView(card, lp);
        }
    }

    private void showNativeHazardDetailDialog(final HazardRecord h) {
        InformEntry inf = informStore.lookupCountry(h.country);
        NumberFormat nf = NumberFormat.getIntegerInstance(Locale.US);
        StringBuilder body = new StringBuilder();
        body.append("Severity: ").append(h.severity.toUpperCase(Locale.US))
                .append(h.sirenEligible ? " (Siren Eligible)\n" : " (Advisory)\n");
        body.append("Country: ").append(h.country.isEmpty() ? "Global" : h.country)
                .append(String.format(Locale.US, " (%.3f, %.3f)\n", h.lat, h.lon));
        if (h.magnitudeOrMetric != null && !h.magnitudeOrMetric.isEmpty()) {
            body.append("Metric: ").append(h.magnitudeOrMetric).append("\n");
        }
        if (h.populationExposed > 0) {
            body.append("GDACS / Reported Exposure: ").append(nf.format(h.populationExposed)).append(" people\n");
        }
        if (inf != null) {
            body.append(String.format(Locale.US,
                    "INFORM Risk (%s): %.1f/10 %s\n(Hazard %.1f · Vulnerability %.1f · Lack of Coping %.1f)\n",
                    informStore.getReleaseName(), inf.risk, inf.riskClass,
                    inf.hazard, inf.vulnerability, inf.coping));
        }
        final String ochaUrl = InformRiskStore.ochaGlideUrl(h.glideId, h.sourceUrl);
        if (InformRiskStore.isValidGlideId(h.glideId)) {
            body.append("GLIDE ID: ").append(h.glideId).append("\n");
        }
        body.append("Source: ").append(h.sourceName).append(" [").append(h.provenance).append("]\n\n");
        body.append(h.summary != null && !h.summary.isEmpty() ? h.summary : "Verified telemetry alert.");

        AlertDialog.Builder dlg = new AlertDialog.Builder(context)
                .setTitle(h.title)
                .setMessage(body.toString())
                .setPositiveButton("Show on 3D Globe", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        callbacks.onFlyToHazardOnGlobe(h);
                    }
                })
                .setNeutralButton("Share Alert", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        String msg = "AEGISGLOBE ALERT [" + h.severity.toUpperCase(Locale.US) + "]\n"
                                + h.title + " (" + h.country + ")\nSource: " + h.sourceName
                                + (InformRiskStore.isValidGlideId(h.glideId) ? " | GLIDE: " + h.glideId : "")
                                + String.format(Locale.US, "\nMap: https://maps.google.com/?q=%.4f,%.4f", h.lat, h.lon);
                        ShareBridge.shareToApp(context, "system", msg);
                    }
                });

        final String targetUrl = !ochaUrl.isEmpty() ? ochaUrl : h.sourceUrl;
        if (targetUrl != null && (targetUrl.startsWith("https://") || targetUrl.startsWith("http://"))) {
            dlg.setNegativeButton(!ochaUrl.isEmpty() ? "OCHA / ReliefWeb" : "Open Source",
                    new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface dialog, int which) {
                            callbacks.onOpenExternalUrl(Uri.parse(targetUrl));
                        }
                    });
        } else {
            dlg.setNegativeButton("Close", null);
        }
        dlg.show();
    }

    // =========================================================================
    // TAB 2: NATIVE CITIZEN GUARD & FAMILY WATCHLIST (SQLite + Foreground Service)
    // =========================================================================
    public View buildGuardTab() {
        ScrollView scroll = new ScrollView(context);
        scroll.setBackgroundColor(BG_GROUND);

        guardRoot = new LinearLayout(context);
        guardRoot.setOrientation(LinearLayout.VERTICAL);
        guardRoot.setPadding(dp(12), dp(12), dp(12), dp(16));

        // Guard Status Card
        LinearLayout statusCard = cardContainer();
        guardStatusTitle = sectionTitle("CITIZEN GPS GUARD · STANDBY", ACCENT_CYAN);
        statusCard.addView(guardStatusTitle);

        guardCoordsText = bodyText("Location: Checking Android GPS/Network provider...");
        statusCard.addView(guardCoordsText);

        btnToggleGuard = pillButton("Arm Background GPS Guard", ACCENT_GREEN, Color.parseColor("#04160A"));
        LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(46));
        btnLp.topMargin = dp(10);
        btnToggleGuard.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                GuardSettings cur = HazardDatabaseHelper.getInstance(context).getGuardSettings();
                if (cur.armed) {
                    callbacks.onDisarmGuard();
                } else {
                    persistAndArmFromControls();
                }
                renderGuardState();
            }
        });
        statusCard.addView(btnToggleGuard, btnLp);

        // Radius & Min Severity controls
        statusCard.addView(labelText("Monitoring Perimeter Radius"));
        radiusSpinner = styledSpinner(new String[]{"25 km", "50 km", "100 km", "250 km", "500 km"});
        statusCard.addView(radiusSpinner);

        statusCard.addView(labelText("Minimum Automatic Siren Severity"));
        minSevSpinner = styledSpinner(new String[]{"red", "orange", "yellow", "all"});
        statusCard.addView(minSevSpinner);

        switchDnd = new Switch(context);
        switchDnd.setText("Override Do Not Disturb for Red/Orange Sirens");
        switchDnd.setTextColor(TEXT_PRIMARY);
        switchDnd.setPadding(0, dp(10), 0, dp(6));
        statusCard.addView(switchDnd);

        switchWatchlistSiren = new Switch(context);
        switchWatchlistSiren.setText("Trigger Full-Screen Siren for Family Watchlist");
        switchWatchlistSiren.setTextColor(TEXT_PRIMARY);
        switchWatchlistSiren.setPadding(0, dp(4), 0, dp(8));
        statusCard.addView(switchWatchlistSiren);

        View.OnClickListener applySwitchListener = new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (bindingGuardUi) return;
                GuardSettings cur = HazardDatabaseHelper.getInstance(context).getGuardSettings();
                if (cur.armed) {
                    persistAndArmFromControls();
                } else {
                    saveGuardOnly();
                }
            }
        };
        switchDnd.setOnClickListener(applySwitchListener);
        switchWatchlistSiren.setOnClickListener(applySwitchListener);

        AdapterView.OnItemSelectedListener spinListener = new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                if (bindingGuardUi) return;
                GuardSettings cur = HazardDatabaseHelper.getInstance(context).getGuardSettings();
                double selRadius = selectedRadiusKm();
                String selSev = selectedMinSeverity();
                if (Math.abs(selRadius - cur.radiusKm) < 0.5 && selSev.equalsIgnoreCase(cur.minSeverity)) {
                    return;
                }
                if (cur.armed) {
                    persistAndArmFromControls();
                } else {
                    saveGuardOnly();
                }
            }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        };
        radiusSpinner.setOnItemSelectedListener(spinListener);
        minSevSpinner.setOnItemSelectedListener(spinListener);

        // Test Siren & DND Settings Row
        LinearLayout actionRow = new LinearLayout(context);
        actionRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams actLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        actLp.topMargin = dp(8);

        Button testSirenBtn = pillButton("Test Siren Drill", ACCENT_RED, Color.WHITE);
        testSirenBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { callbacks.onTestSiren(); }
        });
        Button permsBtn = pillButton("Alert / DND Settings", BG_ELEVATED, TEXT_PRIMARY);
        permsBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { callbacks.onOpenNotificationSettings(); }
        });
        actionRow.addView(testSirenBtn, new LinearLayout.LayoutParams(0, dp(42), 1f));
        View spacer = new View(context);
        actionRow.addView(spacer, new LinearLayout.LayoutParams(dp(8), dp(1)));
        actionRow.addView(permsBtn, new LinearLayout.LayoutParams(0, dp(42), 1f));
        statusCard.addView(actionRow, actLp);
        guardRoot.addView(statusCard);

        // Family Watchlist Card
        LinearLayout wlCard = cardContainer();
        LinearLayout wlHeader = new LinearLayout(context);
        wlHeader.setOrientation(LinearLayout.HORIZONTAL);
        wlHeader.setGravity(Gravity.CENTER_VERTICAL);
        TextView wlTitle = sectionTitle("FAMILY LOCATIONS WATCHLIST", ACCENT_CYAN);
        wlHeader.addView(wlTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button addPinBtn = pillButton("+ Add Pin", ACCENT_CYAN, Color.parseColor("#07131B"));
        addPinBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showAddWatchlistPinDialog(); }
        });
        wlHeader.addView(addPinBtn);
        wlCard.addView(wlHeader);

        watchlistContainer = new LinearLayout(context);
        watchlistContainer.setOrientation(LinearLayout.VERTICAL);
        wlCard.addView(watchlistContainer);
        guardRoot.addView(wlCard);

        // Native SOS Share Card
        LinearLayout sosCard = cardContainer();
        sosCard.addView(sectionTitle("EMERGENCY SOS & SAFE CHECK-IN", ACCENT_ORANGE));
        LinearLayout sosRow = new LinearLayout(context);
        sosRow.setOrientation(LinearLayout.HORIZONTAL);
        Button waBtn = pillButton("WhatsApp SOS", Color.parseColor("#16A34A"), Color.WHITE);
        waBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { shareNativeSos("whatsapp"); }
        });
        Button tgBtn = pillButton("Telegram SOS", Color.parseColor("#0284C7"), Color.WHITE);
        tgBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { shareNativeSos("telegram"); }
        });
        sosRow.addView(waBtn, new LinearLayout.LayoutParams(0, dp(42), 1f));
        sosRow.addView(new View(context), new LinearLayout.LayoutParams(dp(8), dp(1)));
        sosRow.addView(tgBtn, new LinearLayout.LayoutParams(0, dp(42), 1f));
        sosCard.addView(sosRow);
        guardRoot.addView(sosCard);

        scroll.addView(guardRoot);
        renderGuardState();
        return scroll;
    }

    private double selectedRadiusKm() {
        double[] values = {25.0, 50.0, 100.0, 250.0, 500.0};
        int idx = radiusSpinner != null ? radiusSpinner.getSelectedItemPosition() : 2;
        return (idx >= 0 && idx < values.length) ? values[idx] : 100.0;
    }

    private String selectedMinSeverity() {
        Object sel = minSevSpinner != null ? minSevSpinner.getSelectedItem() : "orange";
        return sel != null ? sel.toString() : "orange";
    }

    private void saveGuardOnly() {
        HazardDatabaseHelper.getInstance(context).saveGuardSettings(
                false, selectedRadiusKm(), selectedMinSeverity(),
                switchDnd != null && switchDnd.isChecked(),
                switchWatchlistSiren != null && switchWatchlistSiren.isChecked());
    }

    private void persistAndArmFromControls() {
        callbacks.onArmGuard(
                selectedRadiusKm(),
                selectedMinSeverity(),
                switchDnd != null && switchDnd.isChecked(),
                switchWatchlistSiren != null && switchWatchlistSiren.isChecked());
    }

    private void renderGuardState() {
        if (guardStatusTitle == null) return;
        bindingGuardUi = true;
        try {
            HazardDatabaseHelper db = HazardDatabaseHelper.getInstance(context);
            GuardSettings s = db.getGuardSettings();
            guardStatusTitle.setText(s.armed
                    ? "CITIZEN GPS GUARD · ARMED"
                    : "CITIZEN GPS GUARD · STANDBY");
            guardStatusTitle.setTextColor(s.armed ? ACCENT_GREEN : ACCENT_CYAN);
            btnToggleGuard.setText(s.armed ? "Disarm Background GPS Guard" : "Arm Background GPS Guard");
            btnToggleGuard.setBackground(roundedBox(s.armed ? ACCENT_RED : ACCENT_GREEN, 0, 8));
            btnToggleGuard.setTextColor(s.armed ? Color.WHITE : Color.parseColor("#04160A"));

            Location loc = HazardMonitorService.getBestLastKnownLocation(context);
            guardCoordsText.setText(loc != null
                    ? String.format(Locale.US, "GPS Fix: %.4f, %.4f (±%.0fm) · Perimeter: %.0f km",
                            loc.getLatitude(), loc.getLongitude(),
                            loc.hasAccuracy() ? loc.getAccuracy() : 0f, s.radiusKm)
                    : String.format(Locale.US, "GPS: Awaiting location fix · Perimeter: %.0f km", s.radiusKm));

            double[] radii = {25.0, 50.0, 100.0, 250.0, 500.0};
            int rIdx = 2;
            for (int i = 0; i < radii.length; i++) {
                if (Math.abs(radii[i] - s.radiusKm) < 1.0) rIdx = i;
            }
            radiusSpinner.setSelection(rIdx, false);
            int sevIdx = "red".equals(s.minSeverity) ? 0
                    : ("yellow".equals(s.minSeverity) ? 2
                    : ("all".equals(s.minSeverity) ? 3 : 1));
            minSevSpinner.setSelection(sevIdx, false);
            switchDnd.setChecked(s.dndOverride);
            switchWatchlistSiren.setChecked(s.sirenForWatchlist);

            renderWatchlistRows(db.getWatchlist());
        } finally {
            bindingGuardUi = false;
        }
    }

    private void renderWatchlistRows(final List<WatchlistLocation> pins) {
        if (watchlistContainer == null) return;
        watchlistContainer.removeAllViews();
        if (pins.isEmpty()) {
            watchlistContainer.addView(bodyText("No saved family pins yet. Tap '+ Add Pin' to monitor distant cities."));
            return;
        }
        for (int i = 0; i < pins.size(); i++) {
            final WatchlistLocation pin = pins.get(i);
            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setBackground(roundedBox(BG_ELEVATED, BORDER_SUBTLE, 8));
            row.setPadding(dp(10), dp(8), dp(10), dp(8));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = dp(6);

            TextView tv = new TextView(context);
            tv.setText(String.format(Locale.US, "%s\n%.3f, %.3f · %.0f km",
                    pin.name, pin.lat, pin.lon, pin.radiusKm));
            tv.setTextColor(TEXT_PRIMARY);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            row.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            Button del = pillButton("Remove", BG_CARD, ACCENT_RED);
            del.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    List<WatchlistLocation> updated = new ArrayList<>();
                    for (WatchlistLocation item : HazardDatabaseHelper.getInstance(context).getWatchlist()) {
                        if (!item.id.equals(pin.id)) updated.add(item);
                    }
                    saveWatchlistList(updated);
                    renderGuardState();
                }
            });
            row.addView(del);
            watchlistContainer.addView(row, lp);
        }
    }

    private void showAddWatchlistPinDialog() {
        LinearLayout form = new LinearLayout(context);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(18), dp(10), dp(18), dp(6));

        final EditText nameEt = new EditText(context);
        nameEt.setHint("Location label (e.g. Cairo Family)");
        final EditText latEt = new EditText(context);
        latEt.setHint("Latitude (e.g. 30.0444)");
        latEt.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL | InputType.TYPE_NUMBER_FLAG_SIGNED);
        final EditText lonEt = new EditText(context);
        lonEt.setHint("Longitude (e.g. 31.2357)");
        lonEt.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL | InputType.TYPE_NUMBER_FLAG_SIGNED);

        form.addView(nameEt);
        form.addView(latEt);
        form.addView(lonEt);

        new AlertDialog.Builder(context)
                .setTitle("Add Family Watchlist Pin")
                .setView(form)
                .setPositiveButton("Save Pin", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        try {
                            String name = nameEt.getText().toString().trim();
                            double lat = Double.parseDouble(latEt.getText().toString().trim());
                            double lon = Double.parseDouble(lonEt.getText().toString().trim());
                            if (name.isEmpty()) name = "Saved Pin";
                            List<WatchlistLocation> cur = HazardDatabaseHelper.getInstance(context).getWatchlist();
                            cur.add(new WatchlistLocation("pin-" + System.currentTimeMillis(), name, lat, lon, 100.0));
                            saveWatchlistList(cur);
                            renderGuardState();
                        } catch (Exception e) {
                            Toast.makeText(context, "Enter valid numeric coordinates", Toast.LENGTH_SHORT).show();
                        }
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void saveWatchlistList(List<WatchlistLocation> list) {
        org.json.JSONArray arr = new org.json.JSONArray();
        try {
            for (WatchlistLocation w : list) {
                org.json.JSONObject o = new org.json.JSONObject();
                o.put("id", w.id);
                o.put("name", w.name);
                o.put("lat", w.lat);
                o.put("lon", w.lon);
                o.put("radiusKm", w.radiusKm);
                arr.put(o);
            }
        } catch (Exception ignored) {
        }
        HazardDatabaseHelper.getInstance(context).saveWatchlistJson(arr.toString());
    }

    private void shareNativeSos(String channel) {
        Location loc = HazardMonitorService.getBestLastKnownLocation(context);
        String msg = loc != null
                ? String.format(Locale.US,
                        "SOS EMERGENCY CHECK-IN — AegisGlobe Citizen Guard\nCoordinates: %.4f, %.4f\nMap: https://maps.google.com/?q=%.4f,%.4f",
                        loc.getLatitude(), loc.getLongitude(), loc.getLatitude(), loc.getLongitude())
                : "SOS EMERGENCY CHECK-IN — AegisGlobe Citizen Guard\nPlease respond when safe.";
        ShareBridge.shareToApp(context, channel, msg);
    }

    // =========================================================================
    // TAB 3: NATIVE CONSULTANT BRIEF GENERATOR & 28 OFFLINE SURVIVAL CHECKLISTS
    // =========================================================================
    public View buildBriefAndChecklistsTab() {
        ScrollView scroll = new ScrollView(context);
        scroll.setBackgroundColor(BG_GROUND);

        briefRoot = new LinearLayout(context);
        briefRoot.setOrientation(LinearLayout.VERTICAL);
        briefRoot.setPadding(dp(12), dp(12), dp(12), dp(16));

        // Consultant Markdown Situation Brief Card
        LinearLayout briefCard = cardContainer();
        briefCard.addView(sectionTitle("CONSULTANT SITUATION BRIEF (GLIDE + INFORM)", ACCENT_CYAN));
        briefMetricsText = bodyText("Ready to generate OCHA/GLIDE + INFORM brief from SQLite cache.");
        briefCard.addView(briefMetricsText);

        LinearLayout btnRow = new LinearLayout(context);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams btnRowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        btnRowLp.topMargin = dp(8);
        btnRowLp.bottomMargin = dp(8);

        Button copyBtn = pillButton("Copy Markdown", ACCENT_CYAN, Color.parseColor("#07131B"));
        copyBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                ClipboardManager cm = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) {
                    cm.setPrimaryClip(ClipData.newPlainText("AegisGlobe Brief", latestMarkdownBrief));
                    Toast.makeText(context, "Markdown Situation Brief copied", Toast.LENGTH_SHORT).show();
                }
            }
        });
        Button shareBtn = pillButton("Share Brief", BG_ELEVATED, TEXT_PRIMARY);
        shareBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                ShareBridge.shareToApp(context, "system", latestMarkdownBrief);
            }
        });
        btnRow.addView(copyBtn, new LinearLayout.LayoutParams(0, dp(42), 1f));
        btnRow.addView(new View(context), new LinearLayout.LayoutParams(dp(8), dp(1)));
        btnRow.addView(shareBtn, new LinearLayout.LayoutParams(0, dp(42), 1f));
        briefCard.addView(btnRow, btnRowLp);

        briefPreviewText = new TextView(context);
        briefPreviewText.setTextColor(Color.parseColor("#CBD5E1"));
        briefPreviewText.setTypeface(Typeface.MONOSPACE);
        briefPreviewText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        briefPreviewText.setBackground(roundedBox(BG_GROUND, BORDER_SUBTLE, 8));
        briefPreviewText.setPadding(dp(10), dp(8), dp(10), dp(8));
        briefCard.addView(briefPreviewText);
        briefRoot.addView(briefCard);

        // 28 Offline Survival Checklists Card
        LinearLayout chkCard = cardContainer();
        chkCard.addView(sectionTitle("OFFLINE SURVIVAL CHECKLISTS (28 HAZARDS)", ACCENT_GREEN));
        final List<String> cats = InformRiskStore.getAllChecklistCategories();
        Spinner catSpinner = styledSpinner(cats.toArray(new String[0]));
        chkCard.addView(catSpinner);

        checklistStepsContainer = new LinearLayout(context);
        checklistStepsContainer.setOrientation(LinearLayout.VERTICAL);
        checklistStepsContainer.setPadding(0, dp(8), 0, dp(4));
        chkCard.addView(checklistStepsContainer);

        catSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (position >= 0 && position < cats.size()) {
                    renderChecklistSteps(cats.get(position));
                }
            }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });
        if (!cats.isEmpty()) {
            renderChecklistSteps(cats.get(0));
        }

        briefRoot.addView(chkCard);
        scroll.addView(briefRoot);
        renderBriefSummary();
        return scroll;
    }

    private void renderBriefSummary() {
        if (briefMetricsText == null || briefPreviewText == null) return;
        latestMarkdownBrief = InformRiskStore.buildMarkdownBrief(cachedHazards, informStore, lastSyncedAt);
        InformRiskStore.BriefMetrics metrics = InformRiskStore.computeBriefMetrics(cachedHazards);
        NumberFormat nf = NumberFormat.getIntegerInstance(Locale.US);
        briefMetricsText.setText(String.format(Locale.US,
                "%d Active Hazards · %d GLIDE Crises · %s Exposed · %s",
                cachedHazards.size(), metrics.uniqueGlideCount, nf.format(metrics.deduplicatedExposure),
                informStore.getReleaseName()));
        String preview = latestMarkdownBrief.length() > 1800
                ? latestMarkdownBrief.substring(0, 1800) + "\n... (Copy or Share for full brief)"
                : latestMarkdownBrief;
        briefPreviewText.setText(preview);
    }

    private void renderChecklistSteps(String categoryLabel) {
        if (checklistStepsContainer == null) return;
        checklistStepsContainer.removeAllViews();
        List<String> steps = InformRiskStore.getChecklistSteps(categoryLabel);
        for (int i = 0; i < steps.size(); i++) {
            TextView tv = new TextView(context);
            tv.setText((i + 1) + ". " + steps.get(i));
            tv.setTextColor(TEXT_PRIMARY);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            tv.setPadding(dp(8), dp(6), dp(8), dp(6));
            tv.setBackground(roundedBox(BG_ELEVATED, BORDER_SUBTLE, 6));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(6);
            checklistStepsContainer.addView(tv, lp);
        }
    }

    // =========================================================================
    // UI Helpers
    // =========================================================================
    private LinearLayout cardContainer() {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundedBox(BG_CARD, BORDER_SUBTLE, 10));
        card.setPadding(dp(12), dp(12), dp(12), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(12);
        card.setLayoutParams(lp);
        return card;
    }

    private TextView sectionTitle(String text, int color) {
        TextView tv = new TextView(context);
        tv.setText(text);
        tv.setTextColor(color);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tv.setPadding(0, 0, 0, dp(6));
        return tv;
    }

    private TextView labelText(String text) {
        TextView tv = new TextView(context);
        tv.setText(text);
        tv.setTextColor(TEXT_SECONDARY);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        tv.setPadding(0, dp(10), 0, dp(4));
        return tv;
    }

    private TextView bodyText(String text) {
        TextView tv = new TextView(context);
        tv.setText(text);
        tv.setTextColor(TEXT_SECONDARY);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        return tv;
    }

    private Spinner styledSpinner(String[] items) {
        Spinner sp = new Spinner(context);
        ArrayAdapter<String> adapter = new ArrayAdapter<String>(
                context, android.R.layout.simple_spinner_item, items) {
            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                View v = super.getView(position, convertView, parent);
                if (v instanceof TextView) {
                    ((TextView) v).setTextColor(TEXT_PRIMARY);
                    ((TextView) v).setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
                }
                return v;
            }
        };
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        sp.setAdapter(adapter);
        sp.setBackground(roundedBox(BG_ELEVATED, BORDER_SUBTLE, 8));
        sp.setPadding(dp(8), dp(8), dp(8), dp(8));
        return sp;
    }

    private Button pillButton(String label, int bgColor, int textColor) {
        Button b = new Button(context);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(textColor);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        b.setBackground(roundedBox(bgColor, 0, 8));
        b.setPadding(dp(12), dp(6), dp(12), dp(6));
        return b;
    }

    private Button chipButton(String label, boolean active) {
        Button b = new Button(context);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        b.setPadding(dp(10), dp(4), dp(10), dp(4));
        b.setMinimumHeight(dp(34));
        b.setMinimumWidth(0);
        styleChip(b, active);
        return b;
    }

    private void styleChip(Button b, boolean active) {
        b.setBackground(roundedBox(active ? ACCENT_CYAN : BG_CARD, active ? ACCENT_CYAN : BORDER_SUBTLE, 16));
        b.setTextColor(active ? Color.parseColor("#07131B") : TEXT_SECONDARY);
        b.setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
    }

    private TextView badgeText(String text, int bgColor, int textColor) {
        TextView tv = new TextView(context);
        tv.setText(text);
        tv.setTextColor(textColor);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
        tv.setBackground(roundedBox(bgColor, 0, 4));
        tv.setPadding(dp(6), dp(2), dp(6), dp(2));
        return tv;
    }

    private void addRowChild(LinearLayout row, View child, int rightMarginPx) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = rightMarginPx;
        row.addView(child, lp);
    }

    private static int severityColor(String sev) {
        if ("red".equals(sev)) return Color.parseColor("#DC2626");
        if ("orange".equals(sev)) return Color.parseColor("#EA580C");
        if ("yellow".equals(sev)) return Color.parseColor("#CA8A04");
        return Color.parseColor("#16A34A");
    }

    private static int informBgColor(double risk) {
        if (risk >= 6.5) return Color.parseColor("#991B1B");
        if (risk >= 5.0) return Color.parseColor("#C2410C");
        if (risk >= 3.5) return Color.parseColor("#A16207");
        if (risk >= 2.0) return Color.parseColor("#166534");
        return Color.parseColor("#115E59");
    }

    private GradientDrawable roundedBox(int fillColor, int strokeColor, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fillColor);
        d.setCornerRadius(dp(radiusDp));
        if (strokeColor != 0) {
            d.setStroke(dp(1), strokeColor);
        }
        return d;
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, context.getResources().getDisplayMetrics()));
    }
}
