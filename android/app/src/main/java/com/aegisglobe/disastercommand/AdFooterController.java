package com.aegisglobe.disastercommand;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.google.android.gms.ads.AdListener;
import com.google.android.gms.ads.AdRequest;
import com.google.android.gms.ads.AdSize;
import com.google.android.gms.ads.AdView;
import com.google.android.gms.ads.LoadAdError;
import com.google.android.gms.ads.MobileAds;
import com.google.android.gms.common.ConnectionResult;
import com.google.android.gms.common.GoogleApiAvailability;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

/**
 * Policy-compliant native bottom-anchored footnote ad & safety sponsor controller.
 * Never loads Google AdMob inside a WebView; guards Play Services & AdMob calls for Fire OS safety.
 */
public final class AdFooterController {

    public static final String DEFAULT_REMOTE_CONFIG_URL =
            "https://cryptoprince9.github.io/aegisglobe-disaster-command/monetization-config.json";
    public static final String BUNDLED_CONFIG_ASSET = "www/monetization-config.json";
    public static final String SPONSOR_BAR_TEXT =
            "AegisGlobe Free Tier \u00b7 Real-Time Public Safety Sentinel";

    private static final int CONNECT_TIMEOUT_MS = 5000;
    private static final int READ_TIMEOUT_MS = 6000;
    private static final Pattern ADMOB_UNIT_PATTERN =
            Pattern.compile("^ca-app-pub-[0-9]{10,}/[0-9]{6,}$");
    private static final Pattern AADS_UNIT_PATTERN =
            Pattern.compile("^[A-Za-z0-9_-]{3,64}$");

    public enum AdMode {
        ADMOB_BANNER,
        AADS_IFRAME,
        SPONSOR_BAR
    }

    public static final class MonetizationConfig {
        public final boolean admobEnabled;
        public final String admobBannerUnitId;
        public final String aadsUnitId;
        public final String remoteConfigUrl;
        public final boolean fromRemote;

        public MonetizationConfig(
                boolean admobEnabled,
                String admobBannerUnitId,
                String aadsUnitId,
                String remoteConfigUrl,
                boolean fromRemote
        ) {
            this.admobEnabled = admobEnabled;
            this.admobBannerUnitId = admobBannerUnitId != null ? admobBannerUnitId.trim() : "";
            this.aadsUnitId = aadsUnitId != null ? aadsUnitId.trim() : "";
            this.remoteConfigUrl = (remoteConfigUrl != null && remoteConfigUrl.trim().startsWith("https://"))
                    ? remoteConfigUrl.trim()
                    : DEFAULT_REMOTE_CONFIG_URL;
            this.fromRemote = fromRemote;
        }
    }

    private final Context appContext;
    private final FrameLayout container;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    private volatile boolean destroyed = false;
    private View activeAdMobView;
    private WebView activeAadsWebView;

    public AdFooterController(Context context, FrameLayout container) {
        this.appContext = context.getApplicationContext();
        this.container = container;
    }

    public void loadAndAttach() {
        renderSponsorBar();
        executor.execute(new Runnable() {
            @Override
            public void run() {
                if (destroyed) {
                    return;
                }
                MonetizationConfig bundled = readBundledConfig();
                boolean online = isNetworkAvailable(appContext);
                MonetizationConfig effective = bundled;

                if (online) {
                    String remoteJson = httpGetHttps(bundled.remoteConfigUrl);
                    if (remoteJson != null) {
                        MonetizationConfig remoteCfg = parseConfig(remoteJson, true);
                        if (remoteCfg != null) {
                            effective = remoteCfg;
                        }
                    }
                }

                boolean playServicesOk = isPlayServicesAvailable(appContext);
                final AdMode mode = resolveAdMode(effective, playServicesOk, online);
                final MonetizationConfig finalCfg = effective;
                final boolean finalOnline = online;

                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (destroyed) {
                            return;
                        }
                        applyAdMode(mode, finalCfg, finalOnline);
                    }
                });
            }
        });
    }

    public void onResume() {
        if (activeAdMobView != null) {
            AdMobBinder.resume(activeAdMobView);
        }
        if (activeAadsWebView != null) {
            try {
                activeAadsWebView.onResume();
            } catch (Throwable ignored) {
            }
        }
    }

    public void onPause() {
        if (activeAdMobView != null) {
            AdMobBinder.pause(activeAdMobView);
        }
        if (activeAadsWebView != null) {
            try {
                activeAadsWebView.onPause();
            } catch (Throwable ignored) {
            }
        }
    }

    public void onDestroy() {
        destroyed = true;
        mainHandler.removeCallbacksAndMessages(null);
        executor.shutdownNow();
        clearActiveViews();
    }

    private void applyAdMode(AdMode mode, MonetizationConfig cfg, boolean online) {
        if (mode == AdMode.ADMOB_BANNER) {
            boolean attached = attachNativeAdMob(cfg.admobBannerUnitId, new Runnable() {
                @Override
                public void run() {
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (destroyed) {
                                return;
                            }
                            if (online && isValidAadsUnitId(cfg.aadsUnitId)) {
                                if (!attachAadsSlot(cfg.aadsUnitId)) {
                                    renderSponsorBar();
                                }
                            } else {
                                renderSponsorBar();
                            }
                        }
                    });
                }
            });
            if (attached) {
                return;
            }
        }

        if (mode == AdMode.AADS_IFRAME || (online && isValidAadsUnitId(cfg.aadsUnitId))) {
            if (attachAadsSlot(cfg.aadsUnitId)) {
                return;
            }
        }

        renderSponsorBar();
    }

    private boolean attachNativeAdMob(String unitId, final Runnable onFailureFallback) {
        clearActiveViews();
        try {
            View adView = AdMobBinder.createAndLoadBanner(appContext, unitId, onFailureFallback);
            if (adView == null) {
                return false;
            }
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER
            );
            container.setBackgroundColor(Color.parseColor("#070B12"));
            container.addView(adView, lp);
            activeAdMobView = adView;
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private boolean attachAadsSlot(String aadsUnitId) {
        if (!isValidAadsUnitId(aadsUnitId)) {
            return false;
        }
        clearActiveViews();
        try {
            WebView wv = new WebView(container.getContext());
            wv.setBackgroundColor(Color.parseColor("#070B12"));
            wv.setVerticalScrollBarEnabled(false);
            wv.setHorizontalScrollBarEnabled(false);
            WebSettings settings = wv.getSettings();
            settings.setJavaScriptEnabled(true);
            settings.setAllowFileAccess(false);
            settings.setAllowContentAccess(false);
            settings.setDomStorageEnabled(false);
            settings.setSupportZoom(false);

            final String slotUrl = "https://ad.a-ads.com/" + Uri.encode(aadsUnitId) + "?size=320x50";
            wv.setWebViewClient(new WebViewClient() {
                @Override
                public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                    Uri target = request != null ? request.getUrl() : null;
                    if (target == null) {
                        return true;
                    }
                    String str = target.toString();
                    if (str.startsWith("https://ad.a-ads.com/")) {
                        return false;
                    }
                    openExternalUri(container.getContext(), target);
                    return true;
                }

                @Override
                public void onReceivedError(
                        WebView view,
                        WebResourceRequest request,
                        WebResourceError error
                ) {
                    if (request == null || request.isForMainFrame()) {
                        fallbackToSponsorBar();
                    }
                }

                @Override
                public void onReceivedHttpError(
                        WebView view,
                        WebResourceRequest request,
                        WebResourceResponse errorResponse
                ) {
                    if ((request == null || request.isForMainFrame())
                            && (errorResponse == null || errorResponse.getStatusCode() >= 400)) {
                        fallbackToSponsorBar();
                    }
                }

                @Override
                public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
                    fallbackToSponsorBar();
                    return true;
                }
            });

            wv.loadUrl(slotUrl);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(dp(320), dp(50), Gravity.CENTER);
            container.setBackgroundColor(Color.parseColor("#070B12"));
            container.addView(wv, lp);
            activeAadsWebView = wv;
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private void fallbackToSponsorBar() {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (!destroyed) {
                    renderSponsorBar();
                }
            }
        });
    }

    private void renderSponsorBar() {
        clearActiveViews();
        Context ctx = container.getContext();
        container.setBackgroundColor(Color.parseColor("#0D1524"));

        View topDivider = new View(ctx);
        topDivider.setBackgroundColor(Color.parseColor("#1E293B"));
        container.addView(topDivider, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1)), Gravity.TOP));

        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);
        row.setPadding(dp(12), dp(4), dp(12), dp(4));

        TextView dot = new TextView(ctx);
        dot.setText("\u25cf");
        dot.setTextColor(Color.parseColor("#22D3EE"));
        dot.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9);
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dotLp.rightMargin = dp(8);
        row.addView(dot, dotLp);

        TextView label = new TextView(ctx);
        label.setText(SPONSOR_BAR_TEXT);
        label.setTextColor(Color.parseColor("#94A3B8"));
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        label.setTypeface(Typeface.SANS_SERIF, Typeface.BOLD);
        label.setSingleLine(true);
        row.addView(label);

        container.addView(row, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER));
    }

    private void clearActiveViews() {
        if (activeAdMobView != null) {
            AdMobBinder.destroy(activeAdMobView);
            activeAdMobView = null;
        }
        if (activeAadsWebView != null) {
            try {
                activeAadsWebView.stopLoading();
                activeAadsWebView.destroy();
            } catch (Throwable ignored) {
            }
            activeAadsWebView = null;
        }
        container.removeAllViews();
    }

    private MonetizationConfig readBundledConfig() {
        try (InputStream is = appContext.getAssets().open(BUNDLED_CONFIG_ASSET);
             BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line).append('\n');
            }
            MonetizationConfig parsed = parseConfig(sb.toString(), false);
            if (parsed != null) {
                return parsed;
            }
        } catch (Exception ignored) {
        }
        return new MonetizationConfig(false, "", "", DEFAULT_REMOTE_CONFIG_URL, false);
    }

    public static MonetizationConfig parseConfig(String json, boolean fromRemote) {
        if (json == null || json.trim().isEmpty()) {
            return new MonetizationConfig(false, "", "", DEFAULT_REMOTE_CONFIG_URL, fromRemote);
        }
        try {
            JSONObject obj = new JSONObject(json);
            boolean admobEnabled = obj.optBoolean("admob_enabled", false);
            String admobBannerId = obj.optString("admob_banner_unit_id", "");
            String aadsUnitId = obj.optString("aads_unit_id", "");
            String remoteUrl = obj.optString("remote_config_url", DEFAULT_REMOTE_CONFIG_URL);
            return new MonetizationConfig(admobEnabled, admobBannerId, aadsUnitId, remoteUrl, fromRemote);
        } catch (Exception ignored) {
            return null;
        }
    }

    public static AdMode resolveAdMode(
            MonetizationConfig cfg,
            boolean playServicesAvailable,
            boolean isOnline
    ) {
        if (cfg != null
                && cfg.fromRemote
                && cfg.admobEnabled
                && playServicesAvailable
                && isValidAdMobBannerUnitId(cfg.admobBannerUnitId)) {
            return AdMode.ADMOB_BANNER;
        }
        if (cfg != null && isOnline && isValidAadsUnitId(cfg.aadsUnitId)) {
            return AdMode.AADS_IFRAME;
        }
        return AdMode.SPONSOR_BAR;
    }

    public static boolean isValidAdMobBannerUnitId(String unitId) {
        if (unitId == null) {
            return false;
        }
        String trimmed = unitId.trim();
        if (!ADMOB_UNIT_PATTERN.matcher(trimmed).matches()) {
            return false;
        }
        return !trimmed.contains("0000000000");
    }

    public static boolean isValidAadsUnitId(String unitId) {
        return unitId != null && AADS_UNIT_PATTERN.matcher(unitId.trim()).matches();
    }

    public static boolean isPlayServicesAvailable(Context context) {
        if (context == null) {
            return false;
        }
        try {
            return GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context)
                    == ConnectionResult.SUCCESS;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean isNetworkAvailable(Context context) {
        if (context == null) {
            return false;
        }
        try {
            ConnectivityManager cm =
                    (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) {
                return false;
            }
            Network network = cm.getActiveNetwork();
            if (network == null) {
                return false;
            }
            NetworkCapabilities caps = cm.getNetworkCapabilities(network);
            return caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static String httpGetHttps(String urlString) {
        if (urlString == null || !urlString.startsWith("https://")) {
            return null;
        }
        HttpURLConnection conn = null;
        try {
            URL url = new URL(urlString);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setRequestProperty("Accept", "application/json");
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                return null;
            }
            try (InputStream is = conn.getInputStream();
                 BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = br.readLine()) != null) {
                    sb.append(line).append('\n');
                }
                return sb.toString();
            }
        } catch (Exception ignored) {
            return null;
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private static void openExternalUri(Context context, Uri uri) {
        Intent intent = new Intent(Intent.ACTION_VIEW, uri);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            context.startActivity(intent);
        } catch (ActivityNotFoundException | SecurityException ignored) {
        }
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, container.getResources().getDisplayMetrics()));
    }

    /**
     * Isolated AdMob binder so Fire OS devices never touch GMS Ads classes unless Play Services is SUCCESS.
     */
    private static final class AdMobBinder {
        private static boolean initialized = false;

        static View createAndLoadBanner(
                Context appContext,
                String unitId,
                final Runnable onFailureFallback
        ) {
            if (!initialized) {
                MobileAds.initialize(appContext);
                initialized = true;
            }
            AdView adView = new AdView(appContext);
            adView.setAdSize(AdSize.BANNER);
            adView.setAdUnitId(unitId);
            adView.setAdListener(new AdListener() {
                @Override
                public void onAdFailedToLoad(LoadAdError error) {
                    if (onFailureFallback != null) {
                        onFailureFallback.run();
                    }
                }
            });
            adView.loadAd(new AdRequest.Builder().build());
            return adView;
        }

        static void resume(View view) {
            try {
                if (view instanceof AdView) {
                    ((AdView) view).resume();
                }
            } catch (Throwable ignored) {
            }
        }

        static void pause(View view) {
            try {
                if (view instanceof AdView) {
                    ((AdView) view).pause();
                }
            } catch (Throwable ignored) {
            }
        }

        static void destroy(View view) {
            try {
                if (view instanceof AdView) {
                    ((AdView) view).destroy();
                }
            } catch (Throwable ignored) {
            }
        }
    }
}
