package com.aegisglobe.disastercommand;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;

import com.aegisglobe.disastercommand.ProximityEvaluator.HazardRecord;

import java.util.Locale;

/**
 * Native Android share bridge for WhatsApp, Telegram, and system sharesheet fallbacks.
 */
public final class ShareBridge {

    private static final String WHATSAPP_PKG = "com.whatsapp";
    private static final String WHATSAPP_BUSINESS_PKG = "com.whatsapp.w4b";
    private static final String TELEGRAM_PKG = "org.telegram.messenger";

    private ShareBridge() {
    }

    public static void shareToApp(Context context, String target, String text) {
        if (context == null) {
            return;
        }
        String safeText = text != null ? text : "";
        String normTarget = target != null ? target.trim().toLowerCase(Locale.US) : "system";

        Intent baseIntent = new Intent(Intent.ACTION_SEND);
        baseIntent.setType("text/plain");
        baseIntent.putExtra(Intent.EXTRA_SUBJECT, "AegisGlobe Emergency Alert");
        baseIntent.putExtra(Intent.EXTRA_TEXT, safeText);

        String targetPkg = resolveTargetPackage(context, normTarget);
        if (targetPkg != null) {
            Intent directIntent = new Intent(baseIntent);
            directIntent.setPackage(targetPkg);
            if (!(context instanceof Activity)) {
                directIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            }
            try {
                context.startActivity(directIntent);
                return;
            } catch (ActivityNotFoundException ignored) {
                // Fall back to system sharesheet
            }
        }

        Intent chooser = Intent.createChooser(baseIntent, "Share Emergency Alert");
        if (!(context instanceof Activity)) {
            chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        }
        try {
            context.startActivity(chooser);
        } catch (ActivityNotFoundException ignored) {
        }
    }

    private static String resolveTargetPackage(Context context, String normTarget) {
        if ("whatsapp".equals(normTarget)) {
            if (isPackageInstalled(context, WHATSAPP_PKG)) {
                return WHATSAPP_PKG;
            }
            if (isPackageInstalled(context, WHATSAPP_BUSINESS_PKG)) {
                return WHATSAPP_BUSINESS_PKG;
            }
            return null;
        }
        if ("telegram".equals(normTarget)) {
            return isPackageInstalled(context, TELEGRAM_PKG) ? TELEGRAM_PKG : null;
        }
        return null;
    }

    private static boolean isPackageInstalled(Context context, String pkgName) {
        try {
            PackageManager pm = context.getPackageManager();
            pm.getPackageInfo(pkgName, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        } catch (Exception e) {
            return false;
        }
    }

    public static String formatSosMessage(HazardRecord hazard, double distanceKm) {
        if (hazard == null) {
            return "SOS EMERGENCY ALERT - AegisGlobe Citizen Guard\nActive hazard proximity alert triggered.";
        }
        StringBuilder sb = new StringBuilder();
        sb.append("SOS EMERGENCY ALERT - AegisGlobe Guard\n");
        sb.append(hazard.title).append(" [")
                .append(hazard.severity != null ? hazard.severity.toUpperCase(Locale.US) : "ALERT")
                .append("]\n");
        if (hazard.magnitudeOrMetric != null && !hazard.magnitudeOrMetric.isEmpty()) {
            sb.append("Metric: ").append(hazard.magnitudeOrMetric).append('\n');
        }
        if (Double.isFinite(distanceKm)) {
            sb.append(String.format(Locale.US, "Distance: %.1f km\n", distanceKm));
        }
        if (Double.isFinite(hazard.lat) && Double.isFinite(hazard.lon)) {
            sb.append(String.format(Locale.US, "Location: %s%.4f, %.4f\n",
                    (hazard.country != null && !hazard.country.isEmpty()) ? hazard.country + " | " : "",
                    hazard.lat,
                    hazard.lon));
            sb.append(String.format(Locale.US, "Map: https://maps.google.com/?q=%.4f,%.4f\n",
                    hazard.lat,
                    hazard.lon));
        }
        if (hazard.sourceName != null && !hazard.sourceName.isEmpty()) {
            sb.append("Source: ").append(hazard.sourceName)
                    .append(" [").append(hazard.provenance != null ? hazard.provenance : "LIVE").append(']');
            if (hazard.glideId != null && !hazard.glideId.isEmpty()) {
                sb.append(" | GLIDE: ").append(hazard.glideId);
            }
        }
        return sb.toString().trim();
    }
}
