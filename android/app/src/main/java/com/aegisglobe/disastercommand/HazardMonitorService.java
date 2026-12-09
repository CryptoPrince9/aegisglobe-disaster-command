package com.aegisglobe.disastercommand;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.media.AudioAttributes;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import androidx.core.app.NotificationCompat;
import androidx.core.app.ServiceCompat;
import androidx.core.content.ContextCompat;

import com.aegisglobe.disastercommand.HazardDatabaseHelper.GuardSettings;
import com.aegisglobe.disastercommand.ProximityEvaluator.AlertAction;
import com.aegisglobe.disastercommand.ProximityEvaluator.AlertDecision;
import com.aegisglobe.disastercommand.ProximityEvaluator.HazardRecord;
import com.aegisglobe.disastercommand.ProximityEvaluator.WatchlistLocation;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Foreground GPS & live hazard feed monitor running every 3 minutes while Citizen Guard is armed.
 */
public class HazardMonitorService extends Service {

    public static final String ACTION_ARM = "com.aegisglobe.disastercommand.ACTION_ARM";
    public static final String ACTION_DISARM = "com.aegisglobe.disastercommand.ACTION_DISARM";
    public static final String ACTION_SYNC_NOW = "com.aegisglobe.disastercommand.ACTION_SYNC_NOW";

    public static final String EXTRA_RADIUS_KM = "radius_km";
    public static final String EXTRA_MIN_SEVERITY = "min_severity";
    public static final String EXTRA_DND_OVERRIDE = "dnd_override";
    public static final String EXTRA_SIREN_WATCHLIST = "siren_for_watchlist";

    public static final String CHANNEL_GUARD_ID = "aegis_guard_channel";
    public static final String CHANNEL_ALERTS_ID = "aegis_alerts_channel";

    private static final int NOTIFICATION_GUARD_ID = 1001;
    private static final int NOTIFICATION_ALERT_BASE_ID = 2000;
    private static final long POLL_INTERVAL_MS = 3L * 60L * 1000L;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final AtomicBoolean pollRunning = new AtomicBoolean(false);
    private final Set<String> sessionDispatchedIds = new HashSet<>();

    private LocationManager locationManager;
    private volatile Location latestLocation;
    private boolean locationUpdatesRegistered = false;

    private final LocationListener locationListener = new LocationListener() {
        @Override
        public void onLocationChanged(Location location) {
            if (location != null) {
                latestLocation = location;
            }
        }

        @Override
        public void onStatusChanged(String provider, int status, Bundle extras) {
        }

        @Override
        public void onProviderEnabled(String provider) {
        }

        @Override
        public void onProviderDisabled(String provider) {
        }
    };

    private final Runnable pollRunnable = new Runnable() {
        @Override
        public void run() {
            scheduleEvaluationCycle();
            mainHandler.postDelayed(this, POLL_INTERVAL_MS);
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        ensureNotificationChannels(this);
        locationManager = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        ensureNotificationChannels(this);
        String action = intent != null ? intent.getAction() : null;

        if (ACTION_DISARM.equals(action)) {
            HazardDatabaseHelper.getInstance(this).saveGuardSettings(
                    false,
                    HazardDatabaseHelper.getInstance(this).getGuardSettings().radiusKm,
                    HazardDatabaseHelper.getInstance(this).getGuardSettings().minSeverity,
                    HazardDatabaseHelper.getInstance(this).getGuardSettings().dndOverride,
                    HazardDatabaseHelper.getInstance(this).getGuardSettings().sirenForWatchlist
            );
            stopMonitoringAndSelf();
            return START_NOT_STICKY;
        }

        if (ACTION_ARM.equals(action) && intent != null) {
            GuardSettings current = HazardDatabaseHelper.getInstance(this).getGuardSettings();
            double radiusKm = intent.getDoubleExtra(EXTRA_RADIUS_KM, current.radiusKm);
            String minSev = intent.getStringExtra(EXTRA_MIN_SEVERITY);
            if (minSev == null || minSev.trim().isEmpty()) {
                minSev = current.minSeverity;
            }
            boolean dnd = intent.getBooleanExtra(EXTRA_DND_OVERRIDE, current.dndOverride);
            boolean sirenWatchlist = intent.getBooleanExtra(EXTRA_SIREN_WATCHLIST, current.sirenForWatchlist);
            HazardDatabaseHelper.getInstance(this).saveGuardSettings(true, radiusKm, minSev, dnd, sirenWatchlist);
        }

        GuardSettings settings = HazardDatabaseHelper.getInstance(this).getGuardSettings();
        if (!settings.armed && !ACTION_SYNC_NOW.equals(action)) {
            stopMonitoringAndSelf();
            return START_NOT_STICKY;
        }

        startForegroundSafely(buildGuardNotification(settings));
        registerLocationUpdatesSafely();

        mainHandler.removeCallbacks(pollRunnable);
        mainHandler.post(pollRunnable);
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        mainHandler.removeCallbacks(pollRunnable);
        unregisterLocationUpdatesSafely();
        worker.shutdownNow();
        super.onDestroy();
    }

    private void stopMonitoringAndSelf() {
        mainHandler.removeCallbacks(pollRunnable);
        unregisterLocationUpdatesSafely();
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    private void startForegroundSafely(Notification notification) {
        int fgType = 0;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            fgType = ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC;
            if (hasLocationPermission(this)) {
                fgType |= ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION;
            }
        }
        ServiceCompat.startForeground(this, NOTIFICATION_GUARD_ID, notification, fgType);
    }

    private Notification buildGuardNotification(GuardSettings settings) {
        Intent launch = getPackageManager().getLaunchIntentForPackage(getPackageName());
        PendingIntent contentIntent = null;
        if (launch != null) {
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            contentIntent = PendingIntent.getActivity(
                    this,
                    0,
                    launch,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
            );
        }

        String text = String.format(
                Locale.US,
                "Armed • %.0f km radius • Min severity: %s",
                settings.radiusKm,
                settings.minSeverity.toUpperCase(Locale.US)
        );

        NotificationCompat.Builder builder = new NotificationCompat.Builder(this, CHANNEL_GUARD_ID)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(getString(R.string.channel_guard_name))
                .setContentText(text)
                .setOngoing(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setCategory(NotificationCompat.CATEGORY_SERVICE);
        if (contentIntent != null) {
            builder.setContentIntent(contentIntent);
        }
        return builder.build();
    }

    private void registerLocationUpdatesSafely() {
        if (locationUpdatesRegistered || locationManager == null || !hasLocationPermission(this)) {
            return;
        }
        try {
            if (locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                locationManager.requestLocationUpdates(
                        LocationManager.GPS_PROVIDER, 60_000L, 250f, locationListener, Looper.getMainLooper());
                locationUpdatesRegistered = true;
            }
        } catch (SecurityException | IllegalArgumentException ignored) {
        }
        try {
            if (locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                locationManager.requestLocationUpdates(
                        LocationManager.NETWORK_PROVIDER, 120_000L, 500f, locationListener, Looper.getMainLooper());
                locationUpdatesRegistered = true;
            }
        } catch (SecurityException | IllegalArgumentException ignored) {
        }
    }

    private void unregisterLocationUpdatesSafely() {
        if (!locationUpdatesRegistered || locationManager == null) {
            return;
        }
        try {
            locationManager.removeUpdates(locationListener);
        } catch (SecurityException ignored) {
        }
        locationUpdatesRegistered = false;
    }

    private void scheduleEvaluationCycle() {
        if (!pollRunning.compareAndSet(false, true)) {
            return;
        }
        worker.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    runEvaluationCycle();
                } finally {
                    pollRunning.set(false);
                }
            }
        });
    }

    private void runEvaluationCycle() {
        HazardDatabaseHelper db = HazardDatabaseHelper.getInstance(this);
        GuardSettings settings = db.getGuardSettings();
        if (!settings.armed) {
            mainHandler.post(new Runnable() {
                @Override
                public void run() {
                    stopMonitoringAndSelf();
                }
            });
            return;
        }

        FeedSyncClient.SyncResult syncResult = FeedSyncClient.fetchLiveSyncResult();
        List<HazardRecord> hazards = syncResult.hazards;
        if (hazards != null && !hazards.isEmpty()) {
            db.upsertHazards(hazards, syncResult.syncedAt, syncResult.feedsJson);
        } else {
            hazards = db.getAllHazards();
        }

        Location loc = latestLocation != null ? latestLocation : getBestLastKnownLocation(this);
        double gpsLat = loc != null ? loc.getLatitude() : Double.NaN;
        double gpsLon = loc != null ? loc.getLongitude() : Double.NaN;

        List<WatchlistLocation> watchlist = db.getWatchlist();
        Set<String> alertedIds = new HashSet<>(db.getAlertedIds());
        synchronized (sessionDispatchedIds) {
            alertedIds.addAll(sessionDispatchedIds);
        }

        AlertDecision decision = ProximityEvaluator.evaluate(
                hazards,
                gpsLat,
                gpsLon,
                settings.radiusKm,
                watchlist,
                settings.minSeverity,
                settings.sirenForWatchlist,
                alertedIds
        );

        if (decision.action == AlertAction.NONE || decision.matchedHazard == null) {
            return;
        }

        synchronized (sessionDispatchedIds) {
            sessionDispatchedIds.add(decision.matchedHazard.id);
        }

        if (decision.action == AlertAction.TRIGGER_FULL_SCREEN_SIREN) {
            dispatchFullScreenSiren(decision);
        } else if (decision.action == AlertAction.TRIGGER_NOTIFICATION) {
            dispatchWatchlistNotification(decision);
        }
    }

    private void dispatchFullScreenSiren(AlertDecision decision) {
        HazardRecord hazard = decision.matchedHazard;
        Intent alertIntent = new Intent(this, AlertActivity.class);
        alertIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        alertIntent.putExtra(AlertActivity.EXTRA_EVENT_ID, hazard.id);
        alertIntent.putExtra(AlertActivity.EXTRA_TITLE, hazard.title);
        alertIntent.putExtra(AlertActivity.EXTRA_SUBCATEGORY, hazard.subcategory);
        alertIntent.putExtra(AlertActivity.EXTRA_SEVERITY, hazard.severity);
        alertIntent.putExtra(AlertActivity.EXTRA_METRIC, hazard.magnitudeOrMetric);
        alertIntent.putExtra(AlertActivity.EXTRA_DISTANCE_KM, decision.distanceKm);
        alertIntent.putExtra(AlertActivity.EXTRA_LAT, hazard.lat);
        alertIntent.putExtra(AlertActivity.EXTRA_LON, hazard.lon);
        alertIntent.putExtra(AlertActivity.EXTRA_COUNTRY, hazard.country);
        alertIntent.putExtra(AlertActivity.EXTRA_SOURCE_NAME, hazard.sourceName);
        alertIntent.putExtra(AlertActivity.EXTRA_PROVENANCE, hazard.provenance);
        alertIntent.putExtra(AlertActivity.EXTRA_GLIDE_ID, hazard.glideId);
        if (decision.matchedWatchlist != null) {
            alertIntent.putExtra(AlertActivity.EXTRA_WATCHLIST_NAME, decision.matchedWatchlist.name);
        }

        int reqCode = Math.abs(hazard.id.hashCode());
        PendingIntent fullScreenPendingIntent = PendingIntent.getActivity(
                this,
                reqCode,
                alertIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        String body = Double.isFinite(decision.distanceKm)
                ? String.format(Locale.US, "%.1f km away • %s", decision.distanceKm, hazard.magnitudeOrMetric)
                : hazard.summary;

        Notification notification = new NotificationCompat.Builder(this, CHANNEL_ALERTS_ID)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(hazard.title)
                .setContentText(body)
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setAutoCancel(true)
                .setFullScreenIntent(fullScreenPendingIntent, true)
                .setContentIntent(fullScreenPendingIntent)
                .build();

        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            nm.notify(NOTIFICATION_ALERT_BASE_ID + (reqCode % 500), notification);
        }

        try {
            startActivity(alertIntent);
        } catch (Exception ignored) {
            // FullScreenIntent notification handles locked/background presentation on newer Android builds
        }
    }

    private void dispatchWatchlistNotification(AlertDecision decision) {
        HazardRecord hazard = decision.matchedHazard;
        String pinName = decision.matchedWatchlist != null ? decision.matchedWatchlist.name : "Watchlist";
        String body = Double.isFinite(decision.distanceKm)
                ? String.format(Locale.US, "%s: %.1f km from %s", hazard.title, decision.distanceKm, pinName)
                : hazard.title;

        Intent launch = getPackageManager().getLaunchIntentForPackage(getPackageName());
        if (launch != null) {
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            launch.putExtra(AlertActivity.EXTRA_OPEN_CHECKLIST_CATEGORY, hazard.subcategory);
        }
        int reqCode = Math.abs(hazard.id.hashCode());
        PendingIntent contentIntent = launch != null
                ? PendingIntent.getActivity(this, reqCode, launch,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE)
                : null;

        NotificationCompat.Builder builder = new NotificationCompat.Builder(this, CHANNEL_ALERTS_ID)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle("Watchlist Alert: " + pinName)
                .setContentText(body)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(body))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setAutoCancel(true);
        if (contentIntent != null) {
            builder.setContentIntent(contentIntent);
        }

        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            nm.notify(NOTIFICATION_ALERT_BASE_ID + (reqCode % 500), builder.build());
        }
    }

    public static Location getBestLastKnownLocation(Context context) {
        if (context == null || !hasLocationPermission(context)) {
            return null;
        }
        LocationManager lm = (LocationManager) context.getSystemService(Context.LOCATION_SERVICE);
        if (lm == null) {
            return null;
        }
        String[] providers = {
                LocationManager.GPS_PROVIDER,
                LocationManager.NETWORK_PROVIDER,
                LocationManager.PASSIVE_PROVIDER
        };
        Location best = null;
        for (String provider : providers) {
            try {
                Location candidate = lm.getLastKnownLocation(provider);
                if (candidate == null) {
                    continue;
                }
                if (best == null || candidate.getTime() > best.getTime()) {
                    best = candidate;
                }
            } catch (SecurityException | IllegalArgumentException ignored) {
            }
        }
        return best;
    }

    public static boolean hasLocationPermission(Context context) {
        return ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED
                || ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
    }

    public static void ensureNotificationChannels(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return;
        }
        NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) {
            return;
        }

        NotificationChannel guardChannel = new NotificationChannel(
                CHANNEL_GUARD_ID,
                context.getString(R.string.channel_guard_name),
                NotificationManager.IMPORTANCE_LOW
        );
        guardChannel.setDescription(context.getString(R.string.channel_guard_desc));
        guardChannel.setShowBadge(false);
        nm.createNotificationChannel(guardChannel);

        NotificationChannel alertChannel = new NotificationChannel(
                CHANNEL_ALERTS_ID,
                context.getString(R.string.channel_alerts_name),
                NotificationManager.IMPORTANCE_HIGH
        );
        alertChannel.setDescription(context.getString(R.string.channel_alerts_desc));
        alertChannel.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        alertChannel.enableVibration(true);
        alertChannel.setBypassDnd(true);
        Uri sirenUri = Uri.parse("android.resource://" + context.getPackageName() + "/" + R.raw.siren_alarm);
        AudioAttributes alarmAttrs = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build();
        alertChannel.setSound(sirenUri, alarmAttrs);
        nm.createNotificationChannel(alertChannel);
    }
}
