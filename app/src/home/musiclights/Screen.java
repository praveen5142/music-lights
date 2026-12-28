package home.musiclights;

import android.app.Activity;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.os.Bundle;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;

/** The app's only screen: switches Music Lights on and off, and sets it up. The remote's arrows, OK and Back do everything. */
public class Screen extends Activity {
    private static final String HEAR = "android.permission.RECORD_AUDIO";
    private LinearLayout page;
    private int unit;
    private volatile int step;                                         // work begun for an earlier page finds this changed, and stops
    private boolean home;
    private String user = "";

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        unit = (int) (getResources().getDisplayMetrics().heightPixels / 54f);      // the layout is 54 units high on any TV
        if (count() > 0) home(); else code(null);
    }

    @Override protected void onDestroy() { step++; super.onDestroy(); }

    @Override public void onBackPressed() {
        if (home || count() == 0) super.onBackPressed(); else home();
    }

    private int count() {
        try { return new Show(getFilesDir()).names().size(); } catch (IOException e) { return 0; }
    }

    // ---- the pages

    private void home() {
        boolean on = Lights.wanted(this), hears = checkSelfPermission(HEAR) == PackageManager.PERMISSION_GRANTED;
        fresh(on ? "Music Lights is on" : "Music Lights is off");
        home = true;
        say(on && !hears ? "It cannot hear the TV until you allow it." : "Lights: " + count() + (on ? ". Play some music and they follow the beat. When it ends they go back to how they were." : ""));
        press(on && !hears ? "Allow" : on ? "Turn off" : "Turn on", () -> { if (on && hears) { Lights.want(this, false); home(); } else allow(); }).requestFocus();
        press("Set up the lights again", () -> code(null));
    }

    /** 1: which account. */
    private void code(String wrong) {
        fresh("1 of 3: your User Code");
        if (wrong != null) say(wrong).setTextColor(0xffffc23d);
        say("On your phone, open the app your lights are in: Smart Life or Tuya Smart. Tap Me, the gear at the top, then Account and Security. Type the User Code from the bottom of that page:");
        EditText e = new EditText(this);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        e.setSingleLine();
        e.setTextSize(0, 3 * unit);
        e.setText(user);
        page.addView(e, 30 * unit, -2);
        Runnable next = () -> { user = e.getText().toString().trim(); if (!user.isEmpty()) scan(); };
        e.setOnEditorActionListener((v, a, k) -> { if (k == null || k.getAction() == KeyEvent.ACTION_DOWN) next.run(); return true; });
        press("Next", next);
        say("The lights will change on every beat. Not for homes where someone is sensitive to flashing lights.");
        e.requestFocus();
    }

    /** 2: the phone says yes. */
    private void scan() {
        fresh("2 of 3: scan this with the same app");
        LinearLayout row = new LinearLayout(this);
        ImageView qr = new ImageView(this);
        row.addView(qr, 36 * unit, 36 * unit);
        TextView t = text("Tap + at the top of the app, then Scan, and then Confirm.\n\nYour phone may say Home Assistant: this app uses its sign-in.\n\nIt keeps your lights' names and keys on this TV, and signs out.");
        t.setPadding(3 * unit, 0, 0, 0);
        row.addView(t);
        page.addView(row);
        int mine = step;
        work(mine, () -> {
            Cloud c = new Cloud(user);
            boolean old = true;
            int failed = 0;
            while (mine == step) {
                try {
                    if (old) {
                        Bitmap b = draw(c.code());
                        ui(mine, () -> qr.setImageBitmap(b));
                        old = false;
                    }
                    Show.sleep(2000);
                    if (mine == step && c.scanned()) { ui(mine, () -> find(c)); return; }
                    failed = 0;
                } catch (Cloud.Refused e) {
                    if (!(old = e.code.equals(Cloud.OLD))) throw e;
                } catch (IOException e) {
                    if (++failed > 5) throw e;
                    Show.sleep(2000);
                }
            }
        });
    }

    /** 3: which lights answer here. */
    private void find(Cloud c) {
        fresh("3 of 3: finding your lights");
        TextView t = say("This can take a minute. Turn every wall switch on.");
        int mine = step;
        boolean was = Lights.wanted(this);
        if (was) Lights.want(this, false);                             // it gives the lights back first
        work(mine, () -> {
            List<String> lights = c.lights();
            try { c.leave(); } catch (Exception e) { Show.log("sign out: " + e); }
            if (lights.isEmpty()) { ui(mine, () -> code("That account has no colour lights.")); return; }
            for (int i = 0; i < 90 && was && Lights.show != null; i++) Show.sleep(1000);
            Show s = new Show(getFilesDir());
            Set<String> here = s.learn(lights), lost = new TreeSet<>(s.names());
            lost.removeAll(here);
            ui(mine, () -> {
                fresh(here.size() + " of " + lights.size() + " lights found");
                if (!here.isEmpty()) say(String.join(", ", here));
                if (!lost.isEmpty()) say("No answer from: " + String.join(", ", lost) + ". If it was off at the wall, it joins later by itself. If it is on another Wi-Fi or older than Tuya's version 3.5, it cannot.");
                say("The TV now asks if this app may record audio. That lets it hear what the TV plays. It uses no microphone and keeps no sound.");
                press("Turn on", this::allow).requestFocus();
            });
        });
    }

    private void allow() {
        if (checkSelfPermission(HEAR) == PackageManager.PERMISSION_GRANTED) { Lights.want(this, true); home(); }
        else requestPermissions(new String[]{HEAR}, 1);
    }

    @Override public void onRequestPermissionsResult(int id, String[] what, int[] said) {
        if (said.length > 0 && said[0] == PackageManager.PERMISSION_GRANTED) { allow(); return; }
        fresh("It cannot hear the TV");
        say("If the TV does not ask again, allow it under Settings, Apps, Music Lights, Permissions.");
        press("Ask again", this::allow).requestFocus();
    }

    // ---- the pieces

    private interface Work { void run() throws Exception; }

    /** Runs beside the screen; what goes wrong leads back to page 1, with the reason. */
    private void work(int mine, Work w) {
        new Thread(() -> {
            try { w.run(); } catch (Exception e) {
                Show.log("setup: " + e);
                ui(mine, () -> code(e instanceof Cloud.Refused && ((Cloud.Refused) e).code.equals(Cloud.UNKNOWN) ? "Tuya does not know that User Code. Capital and small letters matter."
                        : e instanceof Cloud.Refused ? "Tuya said: " + e.getMessage() : "Tuya could not be reached. Is the TV online?"));
            }
        }).start();
    }

    private void ui(int mine, Runnable r) { runOnUiThread(() -> { if (mine == step) r.run(); }); }

    private void fresh(String title) {
        step++;
        home = false;
        page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(5 * unit, 3 * unit, 5 * unit, 3 * unit);
        page.setBackgroundColor(0xff1b1035);
        ScrollView all = new ScrollView(this);
        all.setFillViewport(true);
        all.addView(page);
        setContentView(all);
        say(title).setTextSize(0, 3.4f * unit);
    }

    private TextView text(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextColor(-1);
        t.setTextSize(0, 2.2f * unit);
        t.setPadding(0, 0, 0, 2 * unit);
        return t;
    }

    private TextView say(String s) {
        TextView t = text(s);
        page.addView(t);
        return t;
    }

    private Button press(String s, Runnable r) {
        Button b = new Button(this);
        b.setText(s);
        b.setTextSize(0, 2.2f * unit);
        b.setOnClickListener(v -> r.run());
        page.addView(b, 30 * unit, -2);
        return b;
    }

    /** With its white border, in whole pixels, so that the edges stay sharp. */
    private Bitmap draw(String s) {
        boolean[][] q = Qr.of(s);
        int n = q.length + 8, k = 36 * unit / n;
        Bitmap b = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888);
        b.eraseColor(-1);
        for (int y = 0; y < q.length; y++) for (int x = 0; x < q.length; x++) if (q[y][x]) b.setPixel(x + 4, y + 4, 0xff000000);
        return Bitmap.createScaledBitmap(b, k * n, k * n, false);
    }
}
