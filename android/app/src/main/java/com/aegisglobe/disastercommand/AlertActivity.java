package com.aegisglobe.disastercommand;

import android.app.KeyguardManager;
import android.content.Context;
import android.content.Intent;
import android.content.res.AssetFileDescriptor;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;

import com.aegisglobe.disastercommand.ProximityEvaluator.HazardRecord;

import java.util.Locale;

/**
 * Ad-free high-contrast lockscreen emergency siren takeover activity.
 * Plays USAGE_ALARM audio + SOS vibration pattern and offers 56dp+ tactile actions.
 */
public class AlertActivity extends AppCompatActivity {

    public static final String EXTRA_EVENT_ID = "event_id";
    public static final String EXTRA_TITLE = "title";
    public static final String EXTRA_SUBCATEGORY = "subcategory";
    public static final String EXTRA_SEVERITY = "severity";
    public static final String EXTRA_METRIC = "metric";
    public static final String EXTRA_DISTANCE_KM = "distance_km";
    public static final String EXTRA_LAT = "lat";
    public static final String EXTRA_LON = "lon";
    public static final String EXTRA_COUNTRY = "country";
    public static final String EXTRA_SOURCE_NAME = "source_name";
    public static final String EXTRA_PROVENANCE = "provenance";
    public static final String EXTRA_GLIDE_ID = "glide_id";
    public static final String EXTRA_WATCHLIST_NAME = "watchlist_name";
    public static final String EXTRA_IS_TEST = "is_test";
    public static final String EXTRA_OPEN_CHECKLIST_CATEGORY = "open_checklist_category";

    private static final long[] SOS_VIBRATION_PATTERN = {
            0L,
            180L, 120L, 180L, 120L, 180L, 260L,
            420L, 140L, 420L, 140L, 420L, 260L,
            180L, 120L, 180L, 120L, 180L, 650L
    };

    private MediaPlayer mediaPlayer;
    private Vibrator vibrator;

    private String eventId = "";
    private String subcategory = "earthquake";
    private String sosMessage = "";
    private boolean isTestAlert = false;

    private TextView titleView;
    private TextView metaView;
    private TextView coordsView;
    private TextView sourceView;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        applyLockscreenFlags();
        buildEmergencyUi();
        populateFromIntent(getIntent());
        startSirenAudio();
        startSosVibration();

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                acknowledgeAndDismiss();
            }
        });
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        populateFromIntent(intent);
    }

    private void applyLockscreenFlags() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
            KeyguardManager km = (KeyguardManager) getSystemService(Context.KEYGUARD_SERVICE);
            if (km != null) {
                km.requestDismissKeyguard(this, null);
            }
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            getWindow().addFlags(
                    WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                            | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
                            | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                            | WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD
            );
        }
    }

    private void buildEmergencyUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(Color.parseColor("#1A0404"));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_VERTICAL);
        int pad = dp(20);
        root.setPadding(pad, dp(28), pad, dp(28));

        // Top siren header badge
        TextView banner = new TextView(this);
        banner.setText(R.string.alert_banner_title);
        banner.setTextColor(Color.WHITE);
        banner.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        banner.setTypeface(Typeface.DEFAULT_BOLD);
        banner.setGravity(Gravity.CENTER);
        banner.setPadding(dp(14), dp(10), dp(14), dp(10));
        banner.setBackground(roundedRect(Color.parseColor("#DC2626"), dp(8)));
        LinearLayout.LayoutParams bannerLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        bannerLp.bottomMargin = dp(18);
        root.addView(banner, bannerLp);

        // Hazard Title
        titleView = new TextView(this);
        titleView.setTextColor(Color.parseColor("#FEF2F2"));
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
        titleView.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        titleLp.bottomMargin = dp(12);
        root.addView(titleView, titleLp);

        // Details Card
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(16), dp(16), dp(16));
        card.setBackground(roundedRectWithStroke(
                Color.parseColor("#2B0909"), Color.parseColor("#EF4444"), dp(12), dp(2)));
        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        cardLp.bottomMargin = dp(22);

        metaView = new TextView(this);
        metaView.setTextColor(Color.parseColor("#FDBA74"));
        metaView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        metaView.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(metaView);

        coordsView = new TextView(this);
        coordsView.setTextColor(Color.parseColor("#FECACA"));
        coordsView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        LinearLayout.LayoutParams coordsLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        coordsLp.topMargin = dp(8);
        card.addView(coordsView, coordsLp);

        sourceView = new TextView(this);
        sourceView.setTextColor(Color.parseColor("#FCA5A5"));
        sourceView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        LinearLayout.LayoutParams srcLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        srcLp.topMargin = dp(8);
        card.addView(sourceView, srcLp);

        root.addView(card, cardLp);

        // Primary Action: Silence & Dismiss (56dp+ tactile target)
        Button btnDismiss = createActionButton(
                getString(R.string.alert_btn_dismiss),
                Color.parseColor("#DC2626"),
                Color.WHITE
        );
        btnDismiss.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                acknowledgeAndDismiss();
            }
        });
        root.addView(btnDismiss, actionButtonLp());

        // WhatsApp SOS
        Button btnWhatsApp = createActionButton(
                getString(R.string.alert_btn_whatsapp),
                Color.parseColor("#15803D"),
                Color.WHITE
        );
        btnWhatsApp.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                ShareBridge.shareToApp(AlertActivity.this, "whatsapp", sosMessage);
            }
        });
        root.addView(btnWhatsApp, actionButtonLp());

        // Telegram SOS
        Button btnTelegram = createActionButton(
                getString(R.string.alert_btn_telegram),
                Color.parseColor("#0284C7"),
                Color.WHITE
        );
        btnTelegram.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                ShareBridge.shareToApp(AlertActivity.this, "telegram", sosMessage);
            }
        });
        root.addView(btnTelegram, actionButtonLp());

        // Open Survival Checklist
        Button btnChecklist = createActionButton(
                getString(R.string.alert_btn_checklist),
                Color.parseColor("#334155"),
                Color.WHITE
        );
        btnChecklist.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openSurvivalChecklist();
            }
        });
        root.addView(btnChecklist, actionButtonLp());

        scroll.addView(root);
        setContentView(scroll);
    }

    private Button createActionButton(String label, int bgColor, int textColor) {
        Button btn = new Button(this);
        btn.setText(label);
        btn.setTextColor(textColor);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        btn.setTypeface(Typeface.DEFAULT_BOLD);
        btn.setAllCaps(true);
        btn.setMinHeight(dp(58));
        btn.setMinimumHeight(dp(58));
        btn.setPadding(dp(16), dp(14), dp(16), dp(14));
        btn.setBackground(roundedRect(bgColor, dp(10)));
        return btn;
    }

    private LinearLayout.LayoutParams actionButtonLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(12);
        return lp;
    }

    private void populateFromIntent(Intent intent) {
        if (intent == null) {
            return;
        }
        eventId = safeExtra(intent, EXTRA_EVENT_ID, "");
        subcategory = safeExtra(intent, EXTRA_SUBCATEGORY, "earthquake");
        isTestAlert = intent.getBooleanExtra(EXTRA_IS_TEST, false);

        String title = safeExtra(intent, EXTRA_TITLE, "Emergency Hazard Proximity Alert");
        String severity = safeExtra(intent, EXTRA_SEVERITY, "red").toUpperCase(Locale.US);
        String metric = safeExtra(intent, EXTRA_METRIC, "");
        double distanceKm = intent.getDoubleExtra(EXTRA_DISTANCE_KM, Double.NaN);
        double lat = intent.getDoubleExtra(EXTRA_LAT, Double.NaN);
        double lon = intent.getDoubleExtra(EXTRA_LON, Double.NaN);
        String country = safeExtra(intent, EXTRA_COUNTRY, "");
        String sourceName = safeExtra(intent, EXTRA_SOURCE_NAME, "Official Hazard Feed");
        String provenance = safeExtra(intent, EXTRA_PROVENANCE, "LIVE");
        String glideId = safeExtra(intent, EXTRA_GLIDE_ID, "");
        String watchlistName = safeExtra(intent, EXTRA_WATCHLIST_NAME, "");

        titleView.setText(title);

        StringBuilder metaSb = new StringBuilder();
        metaSb.append("SEVERITY: ").append(severity);
        if (!metric.isEmpty()) {
            metaSb.append("  •  ").append(metric);
        }
        if (Double.isFinite(distanceKm)) {
            metaSb.append(String.format(Locale.US, "  •  %.1f km away", distanceKm));
        }
        metaView.setText(metaSb.toString());

        StringBuilder coordSb = new StringBuilder();
        if (!watchlistName.isEmpty()) {
            coordSb.append("Watchlist Pin: ").append(watchlistName).append("  |  ");
        }
        if (!country.isEmpty()) {
            coordSb.append(country).append("  |  ");
        }
        if (Double.isFinite(lat) && Double.isFinite(lon)) {
            coordSb.append(String.format(Locale.US, "%.4f, %.4f", lat, lon));
        } else {
            coordSb.append("Coordinates unavailable");
        }
        coordsView.setText(coordSb.toString());

        StringBuilder srcSb = new StringBuilder();
        srcSb.append("Source: ").append(sourceName).append(" [").append(provenance).append(']');
        if (!glideId.isEmpty()) {
            srcSb.append("  |  GLIDE: ").append(glideId);
        }
        sourceView.setText(srcSb.toString());

        HazardRecord record = new HazardRecord.Builder(eventId, subcategory, title)
                .severity(severity.toLowerCase(Locale.US))
                .magnitudeOrMetric(metric)
                .lat(lat)
                .lon(lon)
                .country(country)
                .sourceName(sourceName)
                .provenance(provenance)
                .glideId(glideId)
                .build();
        sosMessage = ShareBridge.formatSosMessage(record, distanceKm);
    }

    private void startSirenAudio() {
        stopSirenAudio();
        AudioAttributes alarmAttrs = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build();

        try {
            AssetFileDescriptor afd = getResources().openRawResourceFd(R.raw.siren_alarm);
            if (afd != null) {
                MediaPlayer mp = new MediaPlayer();
                mp.setAudioAttributes(alarmAttrs);
                mp.setDataSource(afd.getFileDescriptor(), afd.getStartOffset(), afd.getLength());
                afd.close();
                mp.setLooping(true);
                mp.prepare();
                mp.start();
                mediaPlayer = mp;
                return;
            }
        } catch (Exception ignored) {
            // Fall through to system default alarm ringtone
        }

        try {
            Uri alarmUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM);
            if (alarmUri == null) {
                alarmUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION);
            }
            if (alarmUri != null) {
                MediaPlayer mp = new MediaPlayer();
                mp.setAudioAttributes(alarmAttrs);
                mp.setDataSource(this, alarmUri);
                mp.setLooping(true);
                mp.prepare();
                mp.start();
                mediaPlayer = mp;
            }
        } catch (Exception ignored) {
        }
    }

    private void startSosVibration() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                VibratorManager vm = (VibratorManager) getSystemService(Context.VIBRATOR_MANAGER_SERVICE);
                vibrator = vm != null ? vm.getDefaultVibrator() : null;
            } else {
                vibrator = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
            }
            if (vibrator == null || !vibrator.hasVibrator()) {
                return;
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                AudioAttributes attrs = new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .build();
                vibrator.vibrate(VibrationEffect.createWaveform(SOS_VIBRATION_PATTERN, 0), attrs);
            } else {
                vibrator.vibrate(SOS_VIBRATION_PATTERN, 0);
            }
        } catch (Exception ignored) {
        }
    }

    private void stopSirenAudio() {
        if (mediaPlayer != null) {
            try {
                if (mediaPlayer.isPlaying()) {
                    mediaPlayer.stop();
                }
            } catch (Exception ignored) {
            }
            try {
                mediaPlayer.release();
            } catch (Exception ignored) {
            }
            mediaPlayer = null;
        }
    }

    private void stopSosVibration() {
        if (vibrator != null) {
            try {
                vibrator.cancel();
            } catch (Exception ignored) {
            }
        }
    }

    private void stopAndAcknowledge() {
        if (!isTestAlert && !eventId.isEmpty()) {
            try {
                HazardDatabaseHelper.getInstance(this).markAlerted(eventId);
            } catch (Exception ignored) {
            }
        }
        stopSirenAudio();
        stopSosVibration();
    }

    private void acknowledgeAndDismiss() {
        stopAndAcknowledge();
        finish();
    }

    private void openSurvivalChecklist() {
        stopAndAcknowledge();

        Intent launch = getPackageManager().getLaunchIntentForPackage(getPackageName());
        if (launch != null) {
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_CLEAR_TOP
                    | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            launch.putExtra(EXTRA_OPEN_CHECKLIST_CATEGORY, subcategory);
            startActivity(launch);
        }
        finish();
    }

    @Override
    protected void onDestroy() {
        stopSirenAudio();
        stopSosVibration();
        super.onDestroy();
    }

    private static String safeExtra(Intent intent, String key, String fallback) {
        String v = intent.getStringExtra(key);
        return (v != null && !v.trim().isEmpty()) ? v.trim() : fallback;
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics()));
    }

    private static GradientDrawable roundedRect(int fillColor, int radiusPx) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fillColor);
        d.setCornerRadius(radiusPx);
        return d;
    }

    private static GradientDrawable roundedRectWithStroke(int fillColor, int strokeColor, int radiusPx, int strokePx) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fillColor);
        d.setCornerRadius(radiusPx);
        d.setStroke(strokePx, strokeColor);
        return d;
    }
}
