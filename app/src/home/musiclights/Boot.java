package home.musiclights;

import android.content.*;

/** Carries on after the TV restarts or the app is updated. */
public class Boot extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent i) {
        if (Lights.wanted(c) || new Show(c.getFilesDir()).unfinished()) c.startForegroundService(new Intent(c, Lights.class));
    }
}
