package com.autobridge.app.dongle;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

/** Catches USB_ACCESSORY_ATTACHED (on 4.1 only an activity receives it) and passes it to the service right away. */
public class AttachActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Intent svc = new Intent(this, RelayService.class);
        Intent src = getIntent();
        if (src != null && src.getExtras() != null) svc.putExtras(src.getExtras());
        startService(svc);
        finish();
    }
}
