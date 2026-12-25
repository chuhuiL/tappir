package dev.phoneagent.standin;

import android.content.*;

/** The debug door, with the same broadcasts and answers as the real app. See bench/README.md. */
public class Door extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent i) {
        Agent.get(c.getApplicationContext()).command(i.getExtras() == null ? new android.os.Bundle() : i.getExtras());
    }
}
