package home.musiclights;

import java.io.*;
import java.nio.file.*;
import java.util.*;

/** The app's own code on a computer, without a TV: see test_app.py. */
public class Try {
    public static void main(String[] a) throws Exception {
        switch (a[0]) {
            case "beats":                                              // FILE LEAD: slices of 1024 big-endian floats -> when the lights change
                Beats b = new Beats(Double.parseDouble(a[2]));
                try (DataInputStream in = new DataInputStream(new BufferedInputStream(Files.newInputStream(Paths.get(a[1])), 1 << 20))) {
                    float[] x = new float[Beats.SLICE];
                    while (in.available() >= 4 * x.length) {
                        for (int i = 0; i < x.length; i++) x[i] = in.readFloat();
                        if (b.step(x)) System.out.printf("%.2f%n", b.t);
                    }
                }
                break;
            case "qr":                                                 // a line of text in, a line of modules out
                for (Scanner s = new Scanner(System.in); s.hasNextLine(); ) {
                    StringBuilder out = new StringBuilder();
                    for (boolean[] row : Qr.of(s.nextLine())) for (boolean m : row) out.append(m ? 1 : 0);
                    System.out.println(out);
                }
                break;
            case "setup":                                              // FOLDER GATE USERCODE NET: the whole setup, as Screen does it
                Cloud.gate = a[2];
                Show.nets = Collections.singletonList(a[4]);
                Cloud c = new Cloud(a[3]);
                try {
                    for (boolean old = true, in = false; !in; ) {
                        if (old) System.out.println("qr " + c.code());
                        old = false;
                        Show.sleep(50);
                        try { in = c.scanned(); } catch (Cloud.Refused e) { if (!(old = e.code.equals(Cloud.OLD))) throw e; }
                    }
                } catch (Cloud.Refused e) { System.out.println("refused " + e.code); return; }
                List<String> lights = c.lights();
                c.leave();
                Show s = new Show(new File(a[1]));
                Set<String> here = s.learn(lights), lost = new TreeSet<>(s.names());
                lost.removeAll(here);
                System.out.println("here " + String.join(",", here));
                System.out.println("lost " + String.join(",", lost));
                break;
            case "show":                                               // FOLDER SECONDS NET CALM: the lights at 120 beats a minute; a breakdown after CALM seconds
                Show.nets = Collections.singletonList(a[3]);
                Show w = new Show(new File(a[1]));
                System.out.println("joined " + w.enter());
                System.out.println("beats from " + System.currentTimeMillis());
                long t0 = System.currentTimeMillis(), beat = 0;
                while (System.currentTimeMillis() < t0 + 1000 * Integer.parseInt(a[2])) {
                    boolean now = (System.currentTimeMillis() - t0) / 500 > beat;
                    if (now) beat++;
                    w.tick(now, System.currentTimeMillis() < t0 + 1000 * Integer.parseInt(a[4]) ? 0 : -1);
                    Show.sleep(5);
                }
                System.out.println("restored " + w.leave());
        }
        System.exit(0);
    }
}
