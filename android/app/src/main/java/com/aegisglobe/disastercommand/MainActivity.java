package com.aegisglobe.disastercommand;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.NotificationManager;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.location.Location;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.GeolocationPermissions;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.OnApplyWindowInsetsListener;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import com.aegisglobe.disastercommand.HazardDatabaseHelper.GuardSettings;
import com.aegisglobe.disastercommand.ProximityEvaluator.HazardRecord;

import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

/**
 * Primary edge-to-edge dark WebView host stacked cleanly above a native 56dp footnote ad/sponsor bar.
 */
public class MainActivity extends AppCompatActivity {

    public static final String APP_HOST = "appassets.androidplatform.net";
    public static final String APP_BASE_PATH = "/assets/www/";
    public static final String APP_ENTRY_URL = "https://" + APP_HOST + APP_BASE_PATH + "index.html";

    private static final String GROUND_COLOR_HEX = "#070B12";
    private static final int FOOTER_HEIGHT_DP = 56;
    private static final String BASELINE_ASSET_PATH = "www/baseline_hazards.json";
    private static final String INFORM_ASSET_PATH = "www/data/inform_risk.json";

    private LinearLayout rootLayout;
    private FrameLayout contentContainer;
    private WebView webView;
    private View alertsTabView;
    private View guardTabView;
    private View briefTabView;
    private Button[] navTabButtons;
    private TextView nativeHeaderMeta;
    private int activeTabIndex = 0;
    private NativeTabsController nativeTabsController;
    private FrameLayout footerContainer;
    private AdFooterController adFooterController;
    private final ExecutorService cacheExecutor = Executors.newSingleThreadExecutor();

    private volatile boolean pageLoaded = false;
    private String pendingChecklistCategory = null;

    private ActivityResultLauncher<String[]> permissionLauncher;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        configureEdgeToEdgeDarkTheme();
        registerPermissionLauncher();
        buildLayoutHierarchy();
        configureWebView();
        handleLaunchIntent(getIntent());

        adFooterController = new AdFooterController(this, footerContainer);
        adFooterController.loadAndAttach();

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (webView != null && webView.canGoBack()) {
                    webView.goBack();
                } else {
                    setEnabled(false);
                    getOnBackPressedDispatcher().onBackPressed();
                }
            }
        });

        requestRequiredRuntimePermissions();
        hydrateNativeTabsAsync();

        String initialUrl = APP_ENTRY_URL;
        if (pendingChecklistCategory != null && !pendingChecklistCategory.isEmpty()) {
            initialUrl = APP_ENTRY_URL + "?checklist=" + Uri.encode(pendingChecklistCategory);
        }
        webView.loadUrl(initialUrl);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleLaunchIntent(intent);
        if (pageLoaded && pendingChecklistCategory != null && !pendingChecklistCategory.isEmpty()) {
            openChecklistInWebView(pendingChecklistCategory);
            pendingChecklistCategory = null;
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (webView != null) {
            webView.onResume();
        }
        if (adFooterController != null) {
            adFooterController.onResume();
        }
    }

    @Override
    protected void onPause() {
        if (adFooterController != null) {
            adFooterController.onPause();
        }
        if (webView != null) {
            webView.onPause();
        }
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        cacheExecutor.shutdownNow();
        if (adFooterController != null) {
            adFooterController.onDestroy();
            adFooterController = null;
        }
        if (webView != null) {
            try {
                webView.removeJavascriptInterface("AegisNative");
                webView.stopLoading();
                webView.destroy();
            } catch (Throwable ignored) {
            }
            webView = null;
        }
        super.onDestroy();
    }

    private void configureEdgeToEdgeDarkTheme() {
        int ground = Color.parseColor(GROUND_COLOR_HEX);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        getWindow().setStatusBarColor(ground);
        getWindow().setNavigationBarColor(ground);

        WindowInsetsControllerCompat insetsCtrl =
                WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        if (insetsCtrl != null) {
            insetsCtrl.setAppearanceLightStatusBars(false);
            insetsCtrl.setAppearanceLightNavigationBars(false);
        }
    }

    private void buildLayoutHierarchy() {
        int ground = Color.parseColor(GROUND_COLOR_HEX);
        int barBg = Color.parseColor("#0B1320");
        int border = Color.parseColor("#1E3352");

        rootLayout = new LinearLayout(this);
        rootLayout.setOrientation(LinearLayout.VERTICAL);
        rootLayout.setBackgroundColor(ground);

        // 1. Native Tactical Top Bar (always visible across all 4 tabs)
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setBackgroundColor(barBg);
        topBar.setPadding(dp(12), dp(8), dp(12), dp(8));

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        TextView titleTv = new TextView(this);
        titleTv.setText("AEGISGLOBE COMMAND");
        titleTv.setTextColor(Color.parseColor("#F8FAFC"));
        titleTv.setTypeface(Typeface.DEFAULT_BOLD);
        titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        nativeHeaderMeta = new TextView(this);
        nativeHeaderMeta.setText("28 Crisis Categories · 23 Live Feeds · INFORM 2026");
        nativeHeaderMeta.setTextColor(Color.parseColor("#22D3EE"));
        nativeHeaderMeta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        titleCol.addView(titleTv);
        titleCol.addView(nativeHeaderMeta);
        topBar.addView(titleCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button topSyncBtn = new Button(this);
        topSyncBtn.setText("Sync Live");
        topSyncBtn.setAllCaps(false);
        topSyncBtn.setTextColor(Color.parseColor("#07131B"));
        topSyncBtn.setBackgroundColor(Color.parseColor("#22D3EE"));
        topSyncBtn.setTypeface(Typeface.DEFAULT_BOLD);
        topSyncBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        topSyncBtn.setPadding(dp(10), dp(4), dp(10), dp(4));
        topSyncBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                triggerNativeBackgroundSync(true);
            }
        });
        topBar.addView(topSyncBtn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)));
        rootLayout.addView(topBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 2. Multi-Tab Content Stage (3D Globe WebView + 3 Pure-Native Android Tabs)
        contentContainer = new FrameLayout(this);
        contentContainer.setBackgroundColor(ground);

        webView = new WebView(this);
        webView.setBackgroundColor(ground);
        contentContainer.addView(webView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        nativeTabsController = new NativeTabsController(this, new NativeTabsController.HostCallbacks() {
            @Override
            public void onRequestSync() {
                triggerNativeBackgroundSync(true);
            }

            @Override
            public void onFlyToHazardOnGlobe(final HazardRecord hazard) {
                selectTab(0);
                if (webView != null && hazard != null) {
                    final String script = String.format(Locale.US,
                            "(function(){if(window.__aegisApp&&window.__aegisApp.getGlobe()){window.__aegisApp.getGlobe().flyTo(%f,%f,4.0);}})();",
                            hazard.lat, hazard.lon);
                    webView.post(new Runnable() {
                        @Override
                        public void run() {
                            if (webView != null) webView.evaluateJavascript(script, null);
                        }
                    });
                }
            }

            @Override
            public void onArmGuard(double radiusKm, String minSeverity, boolean dndOverride, boolean sirenWatchlist) {
                HazardDatabaseHelper.getInstance(MainActivity.this)
                        .saveGuardSettings(true, radiusKm, minSeverity, dndOverride, sirenWatchlist);
                startMonitorServiceArmed(radiusKm, minSeverity, dndOverride, sirenWatchlist);
                requestRequiredRuntimePermissions();
                Toast.makeText(getApplicationContext(), "Citizen GPS Guard ARMED", Toast.LENGTH_SHORT).show();
            }

            @Override
            public void onDisarmGuard() {
                HazardDatabaseHelper db = HazardDatabaseHelper.getInstance(MainActivity.this);
                GuardSettings current = db.getGuardSettings();
                db.saveGuardSettings(false, current.radiusKm, current.minSeverity,
                        current.dndOverride, current.sirenForWatchlist);
                Intent disarmIntent = new Intent(MainActivity.this, HazardMonitorService.class);
                disarmIntent.setAction(HazardMonitorService.ACTION_DISARM);
                try {
                    startService(disarmIntent);
                } catch (Exception ignored) {
                    try { stopService(disarmIntent); } catch (Exception ignoredStop) {}
                }
                Toast.makeText(getApplicationContext(), "Citizen GPS Guard Disarmed", Toast.LENGTH_SHORT).show();
            }

            @Override
            public void onTestSiren() {
                new AegisNativeBridge().testFullScreenSiren();
            }

            @Override
            public void onOpenNotificationSettings() {
                new AegisNativeBridge().openSystemNotificationSettings();
            }

            @Override
            public void onOpenExternalUrl(Uri uri) {
                openExternalUri(MainActivity.this, uri);
            }
        });

        alertsTabView = nativeTabsController.buildAlertsTab();
        alertsTabView.setVisibility(View.GONE);
        contentContainer.addView(alertsTabView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        guardTabView = nativeTabsController.buildGuardTab();
        guardTabView.setVisibility(View.GONE);
        contentContainer.addView(guardTabView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        briefTabView = nativeTabsController.buildBriefAndChecklistsTab();
        briefTabView.setVisibility(View.GONE);
        contentContainer.addView(briefTabView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        rootLayout.addView(contentContainer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1.0f));

        // 3. Native 4-Tab Bottom Navigation Bar
        View divider = new View(this);
        divider.setBackgroundColor(border);
        rootLayout.addView(divider, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));

        LinearLayout navBar = new LinearLayout(this);
        navBar.setOrientation(LinearLayout.HORIZONTAL);
        navBar.setBackgroundColor(barBg);
        String[] tabLabels = {"3D Globe", "Live Alerts", "Guard", "Brief & Prep"};
        navTabButtons = new Button[tabLabels.length];
        for (int i = 0; i < tabLabels.length; i++) {
            final int tabIdx = i;
            Button btn = new Button(this);
            btn.setText(tabLabels[i]);
            btn.setAllCaps(false);
            btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            btn.setPadding(dp(4), dp(8), dp(4), dp(8));
            btn.setBackgroundColor(barBg);
            btn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    selectTab(tabIdx);
                }
            });
            navTabButtons[i] = btn;
            navBar.addView(btn, new LinearLayout.LayoutParams(0, dp(46), 1f));
        }
        rootLayout.addView(navBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        selectTab(0);

        // 4. Footer Bar Container (56dp)
        footerContainer = new FrameLayout(this);
        footerContainer.setBackgroundColor(ground);
        LinearLayout.LayoutParams footerLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(FOOTER_HEIGHT_DP));
        rootLayout.addView(footerContainer, footerLp);

        ViewCompat.setOnApplyWindowInsetsListener(rootLayout, new OnApplyWindowInsetsListener() {
            @Override
            public WindowInsetsCompat onApplyWindowInsets(View v, WindowInsetsCompat windowInsets) {
                Insets bars = windowInsets.getInsets(
                        WindowInsetsCompat.Type.systemBars()
                                | WindowInsetsCompat.Type.displayCutout()
                                | WindowInsetsCompat.Type.ime());
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                return WindowInsetsCompat.CONSUMED;
            }
        });

        setContentView(rootLayout);
    }

    private void selectTab(int index) {
        activeTabIndex = index;
        if (webView != null) webView.setVisibility(index == 0 ? View.VISIBLE : View.GONE);
        if (alertsTabView != null) alertsTabView.setVisibility(index == 1 ? View.VISIBLE : View.GONE);
        if (guardTabView != null) guardTabView.setVisibility(index == 2 ? View.VISIBLE : View.GONE);
        if (briefTabView != null) briefTabView.setVisibility(index == 3 ? View.VISIBLE : View.GONE);
        if (navTabButtons != null) {
            for (int i = 0; i < navTabButtons.length; i++) {
                boolean active = (i == index);
                navTabButtons[i].setTextColor(active ? Color.parseColor("#22D3EE") : Color.parseColor("#94A3B8"));
                navTabButtons[i].setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
                navTabButtons[i].setBackgroundColor(active ? Color.parseColor("#132238") : Color.parseColor("#0B1320"));
            }
        }
        if (index > 0 && nativeTabsController != null) {
            nativeTabsController.refreshAllTabs();
        }
    }

    private void submitCacheTask(Runnable task) {
        if (task == null || cacheExecutor.isShutdown() || isFinishing() || isDestroyed()) {
            return;
        }
        try {
            cacheExecutor.execute(task);
        } catch (RejectedExecutionException ignored) {
        }
    }

    private void hydrateNativeTabsAsync() {
        submitCacheTask(new Runnable() {
            @Override
            public void run() {
                String informJson = readAssetText(INFORM_ASSET_PATH);
                final InformRiskStore store = InformRiskStore.fromJson(informJson);
                HazardDatabaseHelper db = HazardDatabaseHelper.getInstance(MainActivity.this);
                List<HazardRecord> loaded = db.getAllHazards();
                String synced = db.getGuardSettings().lastSyncedAt;
                if (loaded.isEmpty()) {
                    String baseline = readAssetText(BASELINE_ASSET_PATH);
                    if (baseline != null && !baseline.isEmpty()) {
                        FeedSyncClient.SyncResult parsed = FeedSyncClient.parseSnapshotResult(baseline);
                        loaded = parsed.hazards;
                        synced = parsed.syncedAt;
                    }
                }
                final List<HazardRecord> finalList = loaded;
                final String finalSynced = synced;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing() || isDestroyed()) {
                            return;
                        }
                        if (nativeTabsController != null) {
                            nativeTabsController.setInformStore(store);
                            nativeTabsController.updateData(finalList, finalSynced);
                        }
                        updateNativeHeaderSummary(finalList.size(), finalSynced);
                    }
                });
            }
        });
    }

    private void triggerNativeBackgroundSync(final boolean notifyUser) {
        submitCacheTask(new Runnable() {
            @Override
            public void run() {
                final FeedSyncClient.SyncResult result = FeedSyncClient.fetchLiveSyncResult();
                if (result != null && !result.hazards.isEmpty()) {
                    HazardDatabaseHelper.getInstance(MainActivity.this)
                            .upsertHazards(result.hazards, result.syncedAt, result.feedsJson);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (isFinishing() || isDestroyed()) {
                                return;
                            }
                            if (nativeTabsController != null) {
                                nativeTabsController.updateData(result.hazards, result.syncedAt);
                            }
                            updateNativeHeaderSummary(result.hazards.size(), result.syncedAt);
                            if (webView != null && pageLoaded) {
                                webView.evaluateJavascript(
                                        "(function(){if(window.__aegisApp&&window.__aegisApp.reloadFromNativeCache){window.__aegisApp.reloadFromNativeCache();}})();",
                                        null);
                            }
                            if (notifyUser) {
                                Toast.makeText(getApplicationContext(),
                                        "Synced " + result.hazards.size() + " live hazards",
                                        Toast.LENGTH_SHORT).show();
                            }
                        }
                    });
                } else if (notifyUser) {
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (isFinishing() || isDestroyed()) {
                                return;
                            }
                            Toast.makeText(getApplicationContext(),
                                    "Offline — showing local SQLite snapshot",
                                    Toast.LENGTH_SHORT).show();
                        }
                    });
                }
            }
        });
    }

    private void updateNativeHeaderSummary(int count, String syncedAt) {
        if (nativeHeaderMeta == null) return;
        String ts = (syncedAt != null && syncedAt.length() >= 16)
                ? syncedAt.replace('T', ' ').substring(0, 16) + " UTC"
                : "Offline Cache";
        nativeHeaderMeta.setText(String.format(Locale.US, "%d Active · %s · INFORM 2026", count, ts));
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void configureWebView() {
        webView.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        webView.setOverScrollMode(View.OVER_SCROLL_NEVER);

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setBuiltInZoomControls(false);
        settings.setDisplayZoomControls(false);
        settings.setSupportZoom(false);
        settings.setLoadWithOverviewMode(true);
        settings.setUseWideViewPort(true);

        webView.addJavascriptInterface(new AegisNativeBridge(), "AegisNative");
        webView.setWebViewClient(new AssetWebViewClient());
        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onGeolocationPermissionsShowPrompt(
                    String origin,
                    GeolocationPermissions.Callback callback
            ) {
                boolean allowedOrigin = origin != null && origin.startsWith("https://" + APP_HOST);
                boolean hasPerm = HazardMonitorService.hasLocationPermission(MainActivity.this);
                callback.invoke(origin, allowedOrigin && hasPerm, false);
            }
        });
    }

    private void registerPermissionLauncher() {
        permissionLauncher = registerForActivityResult(
                new ActivityResultContracts.RequestMultiplePermissions(),
                new ActivityResultCallback<Map<String, Boolean>>() {
                    @Override
                    public void onActivityResult(Map<String, Boolean> result) {
                        if (result == null) {
                            return;
                        }
                        boolean locGranted = Boolean.TRUE.equals(result.get(Manifest.permission.ACCESS_FINE_LOCATION))
                                || Boolean.TRUE.equals(result.get(Manifest.permission.ACCESS_COARSE_LOCATION));
                        if (locGranted && webView != null && pageLoaded) {
                            refreshLocationInWebView();
                        }
                    }
                }
        );
    }

    private void requestRequiredRuntimePermissions() {
        List<String> needed = new ArrayList<>();
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
                != PackageManager.PERMISSION_GRANTED
                && ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION)
                != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.ACCESS_FINE_LOCATION);
            needed.add(Manifest.permission.ACCESS_COARSE_LOCATION);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        if (!needed.isEmpty() && permissionLauncher != null) {
            permissionLauncher.launch(needed.toArray(new String[0]));
        }
    }

    private void handleLaunchIntent(Intent intent) {
        if (intent == null) {
            return;
        }
        String checklistCat = intent.getStringExtra(AlertActivity.EXTRA_OPEN_CHECKLIST_CATEGORY);
        if (checklistCat != null && !checklistCat.trim().isEmpty()) {
            pendingChecklistCategory = checklistCat.trim().toLowerCase(Locale.US);
        }
        if (intent.getBooleanExtra("rearm_guard_prompt", false)) {
            GuardSettings settings = HazardDatabaseHelper.getInstance(this).getGuardSettings();
            if (settings.armed) {
                startMonitorServiceArmed(
                        settings.radiusKm,
                        settings.minSeverity,
                        settings.dndOverride,
                        settings.sirenForWatchlist
                );
            }
        }
    }

    private void openChecklistInWebView(String category) {
        if (webView == null || category == null || category.trim().isEmpty()) {
            return;
        }
        final String quotedCat = JSONObject.quote(category.trim().toLowerCase(Locale.US));
        final String script = "(function(){var tries=0;function attempt(){"
                + "var btn=document.getElementById('btn-open-checklists');"
                + "var sel=document.getElementById('checklist-category-select');"
                + "if(btn&&sel&&sel.options&&sel.options.length>0){"
                + "btn.click();"
                + "sel.value=" + quotedCat + ";"
                + "sel.dispatchEvent(new Event('change'));"
                + "return;"
                + "}"
                + "if(++tries<20){setTimeout(attempt,150);}"
                + "}attempt();})();";
        webView.post(new Runnable() {
            @Override
            public void run() {
                if (webView != null) {
                    webView.evaluateJavascript(script, null);
                }
            }
        });
    }

    private void refreshLocationInWebView() {
        final String script = "(function(){if(window.AegisDataClient&&window.__aegisApp){"
                + "window.AegisDataClient.getCurrentLocation().then(function(pos){"
                + "var cfg=window.AegisDataClient.getGuardConfig();"
                + "window.__aegisApp.applyUserLocation(pos.lat,pos.lon,cfg.radiusKm,{label:'LIVE GPS',autoAlert:Boolean(cfg.armed)});"
                + "}).catch(function(){});}})();";
        webView.post(new Runnable() {
            @Override
            public void run() {
                if (webView != null) {
                    webView.evaluateJavascript(script, null);
                }
            }
        });
    }

    private void startMonitorServiceArmed(
            double radiusKm,
            String minSeverity,
            boolean dndOverride,
            boolean sirenForWatchlist
    ) {
        Intent serviceIntent = new Intent(this, HazardMonitorService.class);
        serviceIntent.setAction(HazardMonitorService.ACTION_ARM);
        serviceIntent.putExtra(HazardMonitorService.EXTRA_RADIUS_KM, radiusKm);
        serviceIntent.putExtra(HazardMonitorService.EXTRA_MIN_SEVERITY, minSeverity);
        serviceIntent.putExtra(HazardMonitorService.EXTRA_DND_OVERRIDE, dndOverride);
        serviceIntent.putExtra(HazardMonitorService.EXTRA_SIREN_WATCHLIST, sirenForWatchlist);
        try {
            ContextCompat.startForegroundService(this, serviceIntent);
        } catch (Exception ignored) {
        }
    }

    private String readAssetText(String assetPath) {
        try (InputStream is = getAssets().open(assetPath)) {
            byte[] buf = new byte[8192];
            StringBuilder sb = new StringBuilder();
            int read;
            while ((read = is.read(buf)) != -1) {
                sb.append(new String(buf, 0, read, StandardCharsets.UTF_8));
            }
            return sb.toString();
        } catch (IOException ignored) {
            return null;
        }
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics()));
    }

    private static void openExternalUri(Context context, Uri uri) {
        String scheme = uri != null ? uri.getScheme() : null;
        if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) {
            return;
        }
        Intent intent = new Intent(Intent.ACTION_VIEW, uri);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            context.startActivity(intent);
        } catch (ActivityNotFoundException | SecurityException ignored) {
        }
    }

    /**
     * Bridges WebView UI actions to native SQLite persistence, GPS LocationManager,
     * foreground HazardMonitorService, lockscreen AlertActivity, and native Share intents.
     */
    private final class AegisNativeBridge {

        @JavascriptInterface
        public boolean isNativeAndroid() {
            return true;
        }

        @JavascriptInterface
        public String getOfflineOrLiveHazards() {
            HazardDatabaseHelper db = HazardDatabaseHelper.getInstance(MainActivity.this);
            if (!db.getAllHazards().isEmpty()) {
                return db.getAllHazardsJson(false);
            }
            String baseline = readAssetText(BASELINE_ASSET_PATH);
            return baseline != null ? baseline : "{\"synced_at\":\"\",\"count\":0,\"hazards\":[],\"feeds\":[]}";
        }

        @JavascriptInterface
        public void cacheLiveSnapshot(final String snapshotJson) {
            if (snapshotJson == null || snapshotJson.trim().isEmpty()) {
                return;
            }
            submitCacheTask(new Runnable() {
                @Override
                public void run() {
                    try {
                        HazardDatabaseHelper db = HazardDatabaseHelper.getInstance(MainActivity.this);
                        db.saveRawSnapshot(snapshotJson);
                        final List<HazardRecord> updated = db.getAllHazards();
                        final String synced = db.getGuardSettings().lastSyncedAt;
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                if (isFinishing() || isDestroyed()) {
                                    return;
                                }
                                if (nativeTabsController != null && !updated.isEmpty()) {
                                    nativeTabsController.updateData(updated, synced);
                                }
                                if (!updated.isEmpty()) {
                                    updateNativeHeaderSummary(updated.size(), synced);
                                }
                            }
                        });
                    } catch (Throwable ignored) {
                    }
                }
            });
        }

        @JavascriptInterface
        public String syncLiveHazardsNow() {
            try {
                final FeedSyncClient.SyncResult result = FeedSyncClient.fetchLiveSyncResult();
                if (result != null && !result.hazards.isEmpty()) {
                    HazardDatabaseHelper db = HazardDatabaseHelper.getInstance(MainActivity.this);
                    db.upsertHazards(result.hazards, result.syncedAt, result.feedsJson);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (isFinishing() || isDestroyed()) {
                                return;
                            }
                            if (nativeTabsController != null) {
                                nativeTabsController.updateData(result.hazards, result.syncedAt);
                            }
                            updateNativeHeaderSummary(result.hazards.size(), result.syncedAt);
                        }
                    });
                    return db.getAllHazardsJson(false);
                }
            } catch (Throwable ignored) {
            }
            return "";
        }

        @JavascriptInterface
        public String getCurrentLocation() {
            Location best = HazardMonitorService.getBestLastKnownLocation(MainActivity.this);
            if (best == null) {
                return "";
            }
            try {
                JSONObject obj = new JSONObject();
                obj.put("lat", best.getLatitude());
                obj.put("lon", best.getLongitude());
                obj.put("accuracy", best.hasAccuracy() ? best.getAccuracy() : 0.0);
                obj.put("provider", best.getProvider() != null ? best.getProvider() : "android");
                obj.put("timestamp", best.getTime());
                return obj.toString();
            } catch (Exception ignored) {
                return "";
            }
        }

        @JavascriptInterface
        public void armGuard(
                double radiusKm,
                String minSeverity,
                boolean dndOverride,
                boolean sirenForWatchlist
        ) {
            String safeSev = (minSeverity != null && !minSeverity.trim().isEmpty())
                    ? minSeverity.trim().toLowerCase(Locale.US)
                    : "orange";
            HazardDatabaseHelper.getInstance(MainActivity.this)
                    .saveGuardSettings(true, radiusKm, safeSev, dndOverride, sirenForWatchlist);
            startMonitorServiceArmed(radiusKm, safeSev, dndOverride, sirenForWatchlist);
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    if (isFinishing() || isDestroyed()) {
                        return;
                    }
                    requestRequiredRuntimePermissions();
                }
            });
        }

        @JavascriptInterface
        public void disarmGuard() {
            HazardDatabaseHelper db = HazardDatabaseHelper.getInstance(MainActivity.this);
            GuardSettings current = db.getGuardSettings();
            db.saveGuardSettings(
                    false,
                    current.radiusKm,
                    current.minSeverity,
                    current.dndOverride,
                    current.sirenForWatchlist
            );
            Intent disarmIntent = new Intent(MainActivity.this, HazardMonitorService.class);
            disarmIntent.setAction(HazardMonitorService.ACTION_DISARM);
            try {
                startService(disarmIntent);
            } catch (IllegalStateException | SecurityException ignored) {
                try {
                    stopService(disarmIntent);
                } catch (Exception ignoredStop) {
                }
            }
        }

        @JavascriptInterface
        public void testFullScreenSiren() {
            Location loc = HazardMonitorService.getBestLastKnownLocation(MainActivity.this);
            double lat = loc != null ? loc.getLatitude() : 30.0444;
            double lon = loc != null ? loc.getLongitude() : 31.2357;

            Intent alertIntent = new Intent(MainActivity.this, AlertActivity.class);
            alertIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            alertIntent.putExtra(AlertActivity.EXTRA_EVENT_ID, "drill-test-siren");
            alertIntent.putExtra(AlertActivity.EXTRA_TITLE, "DRILL: M 6.4 Proximity Siren Test");
            alertIntent.putExtra(AlertActivity.EXTRA_SUBCATEGORY, "earthquake");
            alertIntent.putExtra(AlertActivity.EXTRA_SEVERITY, "red");
            alertIntent.putExtra(AlertActivity.EXTRA_METRIC, "M 6.4 • Test Drill");
            alertIntent.putExtra(AlertActivity.EXTRA_DISTANCE_KM, 4.2);
            alertIntent.putExtra(AlertActivity.EXTRA_LAT, lat);
            alertIntent.putExtra(AlertActivity.EXTRA_LON, lon);
            alertIntent.putExtra(AlertActivity.EXTRA_COUNTRY, "Local Drill Zone");
            alertIntent.putExtra(AlertActivity.EXTRA_SOURCE_NAME, "AegisGlobe Citizen Guard");
            alertIntent.putExtra(AlertActivity.EXTRA_PROVENANCE, "DRILL");
            alertIntent.putExtra(AlertActivity.EXTRA_IS_TEST, true);
            startActivity(alertIntent);
        }

        @JavascriptInterface
        public void saveWatchlist(String json) {
            HazardDatabaseHelper.getInstance(MainActivity.this).saveWatchlistJson(json);
        }

        @JavascriptInterface
        public String getWatchlist() {
            return HazardDatabaseHelper.getInstance(MainActivity.this).getWatchlistJson();
        }

        @JavascriptInterface
        public void shareToApp(String target, String text) {
            ShareBridge.shareToApp(MainActivity.this, target, text);
        }

        @JavascriptInterface
        public void openSystemNotificationSettings() {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    if (isFinishing() || isDestroyed()) {
                        return;
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                        NotificationManager nm =
                                (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
                        if (nm != null && !nm.isNotificationPolicyAccessGranted()) {
                            try {
                                startActivity(new Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS));
                                return;
                            } catch (ActivityNotFoundException ignored) {
                            }
                        }
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        try {
                            Intent intent = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
                            intent.putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName());
                            startActivity(intent);
                            return;
                        } catch (ActivityNotFoundException ignored) {
                        }
                    }
                    try {
                        Intent fallback = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
                        fallback.setData(Uri.fromParts("package", getPackageName(), null));
                        startActivity(fallback);
                    } catch (ActivityNotFoundException ignored) {
                    }
                }
            });
        }
    }

    /**
     * Serves bundled web/ assets at https://appassets.androidplatform.net/assets/www/...
     * directly from AssetManager and routes external links to the system browser/apps.
     */
    private final class AssetWebViewClient extends WebViewClient {

        @Override
        public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
            if (request == null || request.getUrl() == null) {
                return null;
            }
            Uri uri = request.getUrl();
            if (!"https".equalsIgnoreCase(uri.getScheme()) || !APP_HOST.equalsIgnoreCase(uri.getHost())) {
                return null;
            }
            String path = uri.getPath();
            if (path == null) {
                return null;
            }

            String assetRelPath;
            if ("/assets/www".equals(path) || "/assets/www/".equals(path)) {
                assetRelPath = "www/index.html";
            } else if (path.startsWith(APP_BASE_PATH)) {
                assetRelPath = "www/" + path.substring(APP_BASE_PATH.length());
            } else {
                return null;
            }

            if (assetRelPath.contains("..") || assetRelPath.contains("\\")) {
                return notFoundResponse();
            }

            String mime = resolveMimeType(assetRelPath);
            String encoding = isTextMimeType(mime) ? "UTF-8" : null;
            Map<String, String> headers = new HashMap<>();
            headers.put("Access-Control-Allow-Origin", "https://" + APP_HOST);
            headers.put("Cache-Control", "no-store");

            try {
                InputStream is = getAssets().open(assetRelPath);
                return new WebResourceResponse(mime, encoding, 200, "OK", headers, is);
            } catch (IOException ignored) {
                return notFoundResponse();
            }
        }

        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            Uri uri = request != null ? request.getUrl() : null;
            if (uri == null) {
                return false;
            }
            if ("https".equalsIgnoreCase(uri.getScheme())
                    && APP_HOST.equalsIgnoreCase(uri.getHost())
                    && uri.getPath() != null
                    && uri.getPath().startsWith("/assets/www")) {
                return false;
            }
            openExternalUri(MainActivity.this, uri);
            return true;
        }

        @Override
        public void onPageFinished(WebView view, String url) {
            super.onPageFinished(view, url);
            pageLoaded = true;
            if (pendingChecklistCategory != null && !pendingChecklistCategory.isEmpty()) {
                String cat = pendingChecklistCategory;
                pendingChecklistCategory = null;
                openChecklistInWebView(cat);
            }
        }

        private WebResourceResponse notFoundResponse() {
            Map<String, String> headers = new HashMap<>();
            headers.put("Access-Control-Allow-Origin", "https://" + APP_HOST);
            return new WebResourceResponse(
                    "application/json",
                    "UTF-8",
                    404,
                    "Not Found",
                    headers,
                    new ByteArrayInputStream(new byte[0])
            );
        }

        private String resolveMimeType(String assetPath) {
            String lower = assetPath.toLowerCase(Locale.US);
            if (lower.endsWith(".html") || lower.endsWith(".htm")) return "text/html";
            if (lower.endsWith(".js") || lower.endsWith(".mjs")) return "application/javascript";
            if (lower.endsWith(".css")) return "text/css";
            if (lower.endsWith(".json") || lower.endsWith(".topojson")) return "application/json";
            if (lower.endsWith(".svg")) return "image/svg+xml";
            if (lower.endsWith(".png")) return "image/png";
            if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) return "image/jpeg";
            if (lower.endsWith(".webp")) return "image/webp";
            if (lower.endsWith(".woff2")) return "font/woff2";
            return "application/octet-stream";
        }

        private boolean isTextMimeType(String mime) {
            return mime.startsWith("text/")
                    || "application/javascript".equals(mime)
                    || "application/json".equals(mime)
                    || "image/svg+xml".equals(mime);
        }
    }
}
