package home.musiclights;

import android.app.*;
import android.content.*;
import android.media.*;
import android.media.audiofx.Visualizer;
import android.net.wifi.WifiManager;
import android.os.*;
import java.util.List;
import java.util.concurrent.*;

/** Sleeps until the TV plays something, listens for a steady beat, and only then takes the lights; gives them back when it ends.
 *  The sound is the TV's own output, a slice at a time, and is never kept. */
public class Lights extends Service {
    // The app hears a beat before the room does: 165 ms on the TV it was measured on (Xiaomi, Android 10). Noticing it takes about
    // 45 ms and the bulbs about 20. So the lights wait 85 ms after the beat is due; another TV may need another number.
    static final double LEAD = -0.085;
    // Between two songs, and while somebody talks, the last colour stays. ms without music before the lights go back: stopped, or still
    // playing something, such as a film. When the TV is switched off they go back at once.
    static final int OVER = 60000, CHANGE = 180000;
    private volatile boolean on, playing;
    private volatile long musicAt;
    private final Semaphore wake = new Semaphore(0), beats = new Semaphore(0);
    private AudioManager audio;
    private PowerManager power;
    private AudioManager.AudioPlaybackCallback watch;
    /** Runs while the app is on, and after that until every light has been given back. */
    static volatile Thread show;
    private volatile Beats now;
    private volatile Show lights;

    static boolean wanted(Context c) { return c.getSharedPreferences("music", 0).getBoolean("on", false); }

    static void want(Context c, boolean on) {
        c.getSharedPreferences("music", 0).edit().putBoolean("on", on).commit();
        c.startForegroundService(new Intent(c, Lights.class));
    }

    @Override public IBinder onBind(Intent i) { return null; }

    /** adb shell dumpsys activity service home.musiclights/.Lights */
    @Override protected void dump(java.io.FileDescriptor f, java.io.PrintWriter w, String[] a) {
        Beats b = now;
        Show s = lights;
        w.println("on " + on + ", playing " + playing + (b == null ? "" : ", music " + b.music() + ", steadiness " + b.steady));
        if (s != null) w.println("bulbs " + s.size() + ", to give back " + s.unfinished());
    }

    @Override public void onCreate() {
        audio = getSystemService(AudioManager.class);
        power = getSystemService(PowerManager.class);
        NotificationManager n = getSystemService(NotificationManager.class);
        n.createNotificationChannel(new NotificationChannel("on", "Music Lights", NotificationManager.IMPORTANCE_LOW));
        startForeground(1, new Notification.Builder(this, "on").setSmallIcon(android.R.drawable.ic_media_play).setContentTitle("Music Lights is on").build());
    }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        try {
            if (i != null && i.hasExtra("bulbs")) {                 // over adb, by who has the keys already: name id address key-in-hex, with ; between lights
                new Show(getFilesDir()).take(i.getStringExtra("bulbs").replace(';', '\n'));
            }
        } catch (java.io.IOException e) { Show.log("bulbs not kept: " + e); }
        if (i != null && i.hasExtra("on")) getSharedPreferences("music", 0).edit().putBoolean("on", i.getBooleanExtra("on", false)).commit();
        on = wanted(this);
        // Waking from standby, a TV may end every app to get memory, and Android does not bring this one back: it counts as idle. An
        // alarm does, once a minute; one that fell due during standby goes off as soon as the TV wakes.
        AlarmManager clock = getSystemService(AlarmManager.class);
        PendingIntent again = PendingIntent.getForegroundService(this, 0, new Intent(this, Lights.class), 0);
        if (on) clock.setRepeating(AlarmManager.ELAPSED_REALTIME, SystemClock.elapsedRealtime() + 60000, 60000, again); else clock.cancel(again);
        if (show == null) {
            watch = new AudioManager.AudioPlaybackCallback() {
                @Override public void onPlaybackConfigChanged(List<AudioPlaybackConfiguration> all) { heed(all); }
            };
            audio.registerAudioPlaybackCallback(watch, new Handler(Looper.getMainLooper()));
            heed(audio.getActivePlaybackConfigurations());
            new Thread(this::listen).start();
            (show = new Thread(this::play)).start();
        }
        wake.release();
        return START_STICKY;
    }

    /** Is a film, video or song playing, rather than the remote's clicks? */
    private void heed(List<AudioPlaybackConfiguration> all) {
        boolean now = false;
        for (AudioPlaybackConfiguration c : all) {
            int u = c.getAudioAttributes().getUsage();
            now |= u == AudioAttributes.USAGE_MEDIA || u == AudioAttributes.USAGE_UNKNOWN;
        }
        playing = now;
        if (now) wake.release();
    }

    private void listen() {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO);
        while (on) {
            if (!playing) {
                try { wake.acquire(); wake.drainPermits(); } catch (InterruptedException e) { return; }
                continue;
            }
            Visualizer v = null;
            try {
                v = new Visualizer(0);                             // 0: everything the TV plays, whichever app plays it
                if (!v.getEnabled()) {
                    v.setCaptureSize(Beats.SLICE);
                    v.setScalingMode(Visualizer.SCALING_MODE_AS_PLAYED);
                    v.setEnabled(true);
                }
                hear(v);
            } catch (RuntimeException e) {
                Show.log("cannot hear: " + e);
                Show.sleep(5000);
            } finally {
                if (v != null) v.release();
            }
        }
        wake.release();
    }

    /** Until nothing has played for 3 s, or another app has shut this ear: then it is opened again. */
    private void hear(Visualizer v) {
        Beats b = now = new Beats(LEAD);
        byte[] raw = new byte[v.getCaptureSize()];
        float[] x = new float[Beats.SLICE];
        long next = System.nanoTime();
        int quiet = 0, idle = 0;
        while (on && raw.length == Beats.SLICE) {
            boolean ok = v.getWaveForm(raw) == Visualizer.SUCCESS, sound = false;
            for (int i = 0; i < x.length; i++) {
                x[i] = ok ? ((raw[i] & 255) - 128) / 128f : 0;
                sound |= x[i] != 0;
            }
            boolean beat = b.step(x);
            if (b.music()) musicAt = SystemClock.elapsedRealtime();
            if (beat && sound) beats.release();
            quiet = sound ? 0 : quiet + 1;
            idle = playing ? 0 : idle + 1;
            if (idle > 150 || playing && quiet > 250) return;
            next += (long) (Beats.STEP * 1e9);
            long left = (next - System.nanoTime()) / 1000000;
            if (left > 0) Show.sleep(left);
            else if (left < -500) next = System.nanoTime();
        }
    }

    /** Switched off, a TV sleeps in 10 s: then the lights go back at once. */
    private boolean music() {
        return on && musicAt > 0 && SystemClock.elapsedRealtime() - musicAt < (playing ? CHANGE : OVER) && power.isInteractive();
    }

    private static void restore(Show s) { try { s.leave(); } catch (Exception e) { Show.log("" + e); } }

    private void play() {
        Show s = lights = new Show(getFilesDir());
        restore(s);
        int tried = 0;                                                 // a light out of reach: every 30 s, after 10 minutes every 10
        while (on) {
            if (!music()) {
                if (s.unfinished() && ++tried % (tried < 1000 ? 50 : 1000) == 0) restore(s);
                Show.sleep(600);
                continue;
            }
            PowerManager.WakeLock awake = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "music:lights");
            WifiManager.WifiLock wifi = getSystemService(WifiManager.class).createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "music:lights");
            awake.acquire(6 * 3600 * 1000L);                       // the lights must be given back even if the TV is switched off
            wifi.acquire();
            try {
                tried = 0;
                Show.log("music");
                if (s.enter() > 0) {
                    beats.drainPermits();
                    while (music()) {                              // even if every bulb is out of reach for a while
                        boolean beat = beats.tryAcquire(50, TimeUnit.MILLISECONDS);
                        Beats b = now;
                        s.tick(beat, b == null ? 0 : b.mood);
                    }
                }
            } catch (Exception e) {
                Show.log("" + e);
            } finally {
                restore(s);
                if (music()) Show.sleep(10000);
                wifi.release();
                awake.release();
            }
        }
        audio.unregisterAudioPlaybackCallback(watch);
        new Handler(Looper.getMainLooper()).post(() -> {
            show = null;
            if (wanted(this)) startForegroundService(new Intent(this, Lights.class));      // switched on again meanwhile
            else { stopForeground(true); stopSelf(); }
        });
    }
}
