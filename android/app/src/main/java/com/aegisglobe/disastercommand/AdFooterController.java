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
import android.view.ViewGroup;
import android.webkit.CookieManager;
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
 * Privacy-first, zero-SDK bottom-anchored footnote safety banner controller.
 * Bundles zero third-party ad network libraries and requests zero Advertising IDs:
 * displays a contextual, cookie-free 320x50 AADS footnote slot when online and configured,
 * falling back seamlessly to the native AegisGlobe public safety sponsor bar offline.
 */
public final class AdFooterController {

    public static final String DEFAULT_REMOTE_CONFIG_URL =
            "https://cryptoprince9.github.io/aegisglobe-disaster-command/monetization-config.json";
    public static final String BUNDLED_CONFIG_ASSET = "www/monetization-config.json";
    public static final String SPONSOR_BAR_TEXT =
            "AegisGlobe Free Tier \u00b7 Real-Time Public Safety Sentinel";

    private static final int CONNECT_TIMEOUT_MS = 5000;
    private static final int READ_TIMEOUT_MS = 6000;
    private static final Pattern AADS_UNIT_PATTERN =
            Pattern.compile("^[A-Za-z0-9_-]{3,64}$");

    public enum AdMode {
        AADS_IFRAME,
        SPONSOR_BAR
    }

    public static final class MonetizationConfig {
        public final String aadsUnitId;
        public final String remoteConfigUrl;
        public final boolean fromRemote;

        public MonetizationConfig(
                String aadsUnitId,
                String remoteConfigUrl,
                boolean fromRemote
        ) {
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

                final AdMode mode = resolveAdMode(effective, online);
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
        if (activeAadsWebView != null) {
            try {
                activeAadsWebView.onResume();
            } catch (Throwable ignored) {
            }
        }
    }

    public void onPause() {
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
        if (mode == AdMode.AADS_IFRAME || (online && cfg != null && isValidAadsUnitId(cfg.aadsUnitId))) {
            if (attachAadsSlot(cfg.aadsUnitId)) {
                return;
            }
        }
        renderSponsorBar();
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
            try {
                CookieManager cm = CookieManager.getInstance();
                cm.setAcceptThirdPartyCookies(wv, false);
            } catch (Throwable ignored) {
            }

            final String slotUrl = buildAadsSlotUrl(aadsUnitId);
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

    public static String buildAadsSlotUrl(String aadsUnitId) {
        return "https://ad.a-ads.com/" + aadsUnitId.trim() + "/?size=320x50";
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
        LinearLayout bar = new LinearLayout(ctx);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER);
        bar.setBackgroundColor(Color.parseColor("#0B1320"));
        bar.setPadding(dp(12), dp(6), dp(12), dp(6));

        TextView badge = new TextView(ctx);
        badge.setText("GUARD");
        badge.setTextColor(Color.parseColor("#07131B"));
        badge.setBackgroundColor(Color.parseColor("#22D3EE"));
        badge.setTypeface(Typeface.DEFAULT_BOLD);
        badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        badge.setPadding(dp(6), dp(2), dp(6), dp(2));

        TextView label = new TextView(ctx);
        label.setText("  " + SPONSOR_BAR_TEXT);
        label.setTextColor(Color.parseColor("#C6D4E6"));
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        label.setSingleLine(true);

        bar.addView(badge);
        bar.addView(label);

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
        );
        container.addView(bar, lp);
    }

    private void clearActiveViews() {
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
        return new MonetizationConfig("", DEFAULT_REMOTE_CONFIG_URL, false);
    }

    public static MonetizationConfig parseConfig(String jsonText, boolean fromRemote) {
        if (jsonText == null || jsonText.trim().isEmpty()) {
            return new MonetizationConfig("", DEFAULT_REMOTE_CONFIG_URL, fromRemote);
        }
        try {
            JSONObject obj = new JSONObject(jsonText);
            String aadsUnit = obj.optString("aads_unit_id", "");
            String remoteUrl = obj.optString("remote_config_url", DEFAULT_REMOTE_CONFIG_URL);
            return new MonetizationConfig(aadsUnit, remoteUrl, fromRemote);
        } catch (Exception ignored) {
            return new MonetizationConfig("", DEFAULT_REMOTE_CONFIG_URL, fromRemote);
        }
    }

    public static AdMode resolveAdMode(MonetizationConfig cfg, boolean isOnline) {
        if (cfg != null && isOnline && isValidAadsUnitId(cfg.aadsUnitId)) {
            return AdMode.AADS_IFRAME;
        }
        return AdMode.SPONSOR_BAR;
    }

    public static boolean isValidAadsUnitId(String unitId) {
        return unitId != null && AADS_UNIT_PATTERN.matcher(unitId.trim()).matches();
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

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, container.getResources().getDisplayMetrics()));
    }
}
