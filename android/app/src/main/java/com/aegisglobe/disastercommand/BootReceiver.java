package com.aegisglobe.disastercommand;

import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import androidx.core.app.NotificationCompat;

import com.aegisglobe.disastercommand.HazardDatabaseHelper.GuardSettings;

/**
 * Prompts the user with a one-tap notification to re-arm Citizen Guard after device reboot or app update.
 */
public class BootReceiver extends BroadcastReceiver {

    private static final int NOTIFICATION_BOOT_REARM_ID = 1002;

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) {
            return;
        }
        String action = intent.getAction();
        if (!Intent.ACTION_BOOT_COMPLETED.equals(action)
                && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            return;
        }

        GuardSettings settings = HazardDatabaseHelper.getInstance(context).getGuardSettings();
        if (!settings.armed) {
            return;
        }

        HazardMonitorService.ensureNotificationChannels(context);

        Intent launchIntent = context.getPackageManager().getLaunchIntentForPackage(context.getPackageName());
        if (launchIntent == null) {
            return;
        }
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        launchIntent.putExtra("rearm_guard_prompt", true);

        PendingIntent pendingIntent = PendingIntent.getActivity(
                context,
                NOTIFICATION_BOOT_REARM_ID,
                launchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        NotificationCompat.Builder builder = new NotificationCompat.Builder(context, HazardMonitorService.CHANNEL_GUARD_ID)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(context.getString(R.string.boot_rearm_title))
                .setContentText(context.getString(R.string.boot_rearm_text))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(pendingIntent)
                .addAction(0, context.getString(R.string.boot_rearm_action), pendingIntent);

        NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            nm.notify(NOTIFICATION_BOOT_REARM_ID, builder.build());
        }
    }
}
