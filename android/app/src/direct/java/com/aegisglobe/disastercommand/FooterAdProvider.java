package com.aegisglobe.disastercommand;

import android.content.Context;
import android.graphics.Color;
import android.net.Uri;
import android.view.Gravity;
import android.webkit.CookieManager;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

/**
 * Direct-distribution contextual cookie-free AADS 320x50 footer slot (zero third-party ad SDKs).
 */
final class FooterAdProvider {

    interface Host {
        void onFallbackToSponsorBar();
        void onOpenExternalUri(Context context, Uri uri);
        int dp(int value);
    }

    private FooterAdProvider() {
    }

    static boolean isEnabled() {
        return true;
    }

    static String defaultRemoteConfigUrl() {
        return "https://cryptoprince9.github.io/aegisglobe-disaster-command/monetization-config.json";
    }

    static String buildSlotUrl(String unitId) {
        return "https://ad.a-ads.com/" + unitId.trim() + "/?size=320x50";
    }

    static WebView attachSlot(
            final FrameLayout container,
            String unitId,
            final Host host
    ) {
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

            final String slotUrl = buildSlotUrl(unitId);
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
                    host.onOpenExternalUri(container.getContext(), target);
                    return true;
                }

                @Override
                public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                    if (request == null || request.isForMainFrame()) {
                        host.onFallbackToSponsorBar();
                    }
                }

                @Override
                public void onReceivedHttpError(WebView view, WebResourceRequest request, WebResourceResponse errorResponse) {
                    if ((request == null || request.isForMainFrame())
                            && (errorResponse == null || errorResponse.getStatusCode() >= 400)) {
                        host.onFallbackToSponsorBar();
                    }
                }

                @Override
                public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
                    host.onFallbackToSponsorBar();
                    return true;
                }
            });

            wv.loadUrl(slotUrl);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(host.dp(320), host.dp(50), Gravity.CENTER);
            container.setBackgroundColor(Color.parseColor("#070B12"));
            container.addView(wv, lp);
            return wv;
        } catch (Throwable ignored) {
            return null;
        }
    }
}
