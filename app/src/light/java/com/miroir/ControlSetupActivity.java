package com.miroir;

import android.app.Activity;

/** Miroir Light has no remote control: never opened, there only for what the shared code names. */
public class ControlSetupActivity extends Activity {
    static int label(com.miroir.core.RemoteControl.Wireless s, boolean testing) { return R.string.wireless_ready; }
}
