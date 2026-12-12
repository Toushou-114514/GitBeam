package com.gitbeam.android;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.net.VpnService;
import android.os.Build;

/** Starts the tunnel after a reboot when the user asked for it. */
public class BootReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) {
            return;
        }
        Prefs prefs = new Prefs(context);
        if (!prefs.autoStart()) {
            return;
        }
        // Without a previous consent there is nothing we can do from the background.
        if (VpnService.prepare(context) != null) {
            return;
        }
        Intent service = new Intent(context, GitBeamVpnService.class)
                .setAction(GitBeamVpnService.ACTION_START);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(service);
            } else {
                context.startService(service);
            }
        } catch (Exception ignored) {
        }
    }
}
