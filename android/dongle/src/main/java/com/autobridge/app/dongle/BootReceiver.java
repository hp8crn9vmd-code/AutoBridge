package com.autobridge.app.dongle;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** After boot the service is started: it keeps Wi-Fi without power saving and picks up an already plugged-in accessory. */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        context.startService(new Intent(context, RelayService.class));
    }
}
