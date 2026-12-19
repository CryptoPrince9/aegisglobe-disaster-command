package com.aegisglobe.disastercommand;

import android.content.Context;
import android.net.Uri;
import android.webkit.WebView;
import android.widget.FrameLayout;

/**
 * Amazon Appstore build flavor: strictly ad-free native public-safety footer bar.
 * Contains zero third-party ad domains, zero ad WebViews, and zero remote ad config fetches.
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
        return false;
    }

    static String defaultRemoteConfigUrl() {
        return "";
    }

    static String buildSlotUrl(String unitId) {
        return "";
    }

    static WebView attachSlot(FrameLayout container, String unitId, Host host) {
        return null;
    }
}
