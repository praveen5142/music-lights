package home.musiclights;

import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.*;

/** Every bulb together. How each was set is kept in a file until every light has its own back. */
final class Show {
    // Seven that look different on a wall, far apart from one to the next: red, green, blue, orange, light blue, magenta, yellow.
    static final int[] HUES = {0, 130, 240, 30, 180, 315, 60};
    private static final String[] KEEP = {"22", "23", "24", "25", "21", "20"};       // put back in this order: the switch last
    private static final int TICK = 100, SILENT = 5000;
    private static final Pattern LINE = Pattern.compile("(.+) (\\S+) (\\S+) ([0-9a-f]+)");

    private final File config, saved;
    private final Map<String, Bulb> on = new ConcurrentHashMap<>();
    private final Map<String, Map<String, String>> was = new ConcurrentHashMap<>();
    private final Set<String> left = ConcurrentHashMap.newKeySet();         // switched off by hand during the show
    private Map<String, String[]> bulbs;                                   // name -> id, address, key
    private long start, next, retry;
    private double bright = 400;
    private int count;
    private Thread back;
    private long searched = System.nanoTime() / 1000000 - 600000;
    static List<String> nets;                                              // a test looks on its own machine only: "127.0.0."

    Show(File folder) {
        config = new File(folder, "bulbs");
        saved = new File(folder, "saved");
    }

    static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    static void log(String s) { System.out.println("MusicLights: " + s); }

    private static <T> void each(Collection<T> xs, java.util.function.Consumer<T> work) {
        ExecutorService pool = Executors.newFixedThreadPool(64);
        for (T x : xs) pool.execute(() -> work.accept(x));
        pool.shutdown();
        try { pool.awaitTermination(3, TimeUnit.MINUTES); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    private Bulb connect(String name) throws IOException { return connect(name, bulbs.get(name)[1]); }

    private Bulb connect(String name, String ip) throws IOException {
        String[] b = bulbs.get(name);
        byte[] key = new byte[b[2].length() / 2];                          // hex: a key may hold any character
        for (int i = 0; i < key.length; i++) key[i] = (byte) Integer.parseInt(b[2].substring(2 * i, 2 * i + 2), 16);
        return new Bulb(name, b[0], ip, key);
    }

    private Map<String, String> ask(String name, String ip, int tries) {
        for (int i = 0; i < tries; i++) {
            try (Bulb b = connect(name, ip)) {
                Map<String, String> got = b.read();
                if (got != null) return got;
            } catch (IOException | RuntimeException ignored) { }
            if (i < tries - 1) sleep(500);
        }
        return null;
    }

    /** The lights this app knows. A line of the file: name (may hold spaces), id, address, key. */
    Set<String> names() throws IOException {
        Map<String, String[]> all = new TreeMap<>();
        for (String line : read(config)) {
            Matcher m = LINE.matcher(line.trim());
            if (m.matches()) all.put(m.group(1), new String[]{m.group(2), m.group(3), m.group(4)});
        }
        bulbs = all;
        return all.keySet();
    }

    /** Takes these lights instead of the ones known so far, and looks for them. -> those that answered */
    Set<String> learn(Collection<String> lines) throws IOException {
        take(String.join("\n", lines));
        searched -= 600000;
        return new TreeSet<>(locate().keySet());
    }

    /** The start of every home address this TV has, such as "192.168.1." */
    private static Set<String> nets() throws IOException {
        Set<String> out = new TreeSet<>();
        if (nets != null) out.addAll(nets);
        else for (NetworkInterface n : Collections.list(NetworkInterface.getNetworkInterfaces()))
            if (n.isUp() && !n.isPointToPoint()) for (InetAddress a : Collections.list(n.getInetAddresses()))
                if (a instanceof Inet4Address && a.isSiteLocalAddress()) out.add(a.getHostAddress().replaceAll("\\d+$", ""));
        return out;
    }

    /** Where every bulb is now, and how it is set. The router moves them: a silent one is looked for by its own key, at most
     *  every ten minutes, because a bulb that is off at the wall would otherwise hold up every song. */
    private Map<String, Map<String, String>> locate() throws IOException {
        names();
        Map<String, Map<String, String>> state = new ConcurrentHashMap<>();
        each(bulbs.keySet(), n -> { Map<String, String> got = ask(n, bulbs.get(n)[1], 3); if (got != null) state.put(n, got); });
        List<String> lost = new ArrayList<>(bulbs.keySet());
        lost.removeAll(state.keySet());
        long now = System.nanoTime() / 1000000;
        if (lost.isEmpty() || now - searched < 600000) return state;
        searched = now;
        Set<String> taken = new HashSet<>();
        for (String n : state.keySet()) taken.add(bulbs.get(n)[1]);
        List<String> all = new ArrayList<>();
        for (String net : nets()) for (int i = 1; i < 255; i++) if (!taken.contains(net + i)) all.add(net + i);
        each(all, ip -> {
            for (int i = 0; i < 2; i++) try (Socket s = new Socket()) {
                s.connect(new InetSocketAddress(ip, 6668), 1500);
                break;
            } catch (IOException e) { if (i == 1) return; }
            for (String n : lost) if (!state.containsKey(n)) {             // a wrong key is refused at once
                Map<String, String> got = ask(n, ip, 1);
                if (got == null) continue;
                bulbs.get(n)[1] = ip;
                state.put(n, got);
                return;
            }
        });
        for (String n : lost) log(n + (state.containsKey(n) ? " found" : " does not answer"));
        StringBuilder s = new StringBuilder();
        bulbs.forEach((n, b) -> s.append(n).append(' ').append(String.join(" ", b)).append('\n'));
        write(config, s.toString());
        return state;
    }

    private static List<String> read(File f) throws IOException {
        List<String> out = new ArrayList<>();
        if (f.exists()) try (Scanner s = new Scanner(f)) { while (s.hasNextLine()) out.add(s.nextLine()); }
        return out;
    }

    /** All or nothing: a power cut leaves the old file. */
    private static void write(File to, String s) throws IOException {
        File t = new File(to + ".new");
        try (FileOutputStream o = new FileOutputStream(t)) { o.write(s.getBytes()); o.getFD().sync(); }
        if (!t.renameTo(to)) throw new IOException("cannot write " + to);
    }

    /** Lights from who has the keys already: a line for each, as names() reads them. */
    void take(String lines) throws IOException { write(config, lines); }

    private synchronized void save() throws IOException {
        if (was.isEmpty()) { saved.delete(); return; }
        StringBuilder s = new StringBuilder();
        was.forEach((n, m) -> { s.append(n); m.forEach((k, v) -> s.append('\t').append(k).append('=').append(v)); s.append('\n'); });
        write(saved, s.toString());
    }

    private void load() throws IOException {
        was.clear();
        for (String line : read(saved)) {
            String[] w = line.split("\t");
            Map<String, String> m = new TreeMap<>();
            for (int i = 1; i < w.length; i++) m.put(w[i].split("=", 2)[0], w[i].split("=", 2)[1]);
            if (w.length > 1) was.put(w[0], m);
        }
    }

    boolean unfinished() { return saved.exists(); }

    private void join(String n) {
        try {
            Bulb b = connect(n);
            b.set("\"20\":true,\"21\":\"music\"");
            sleep(600);
            b.forget();
            if (b.gone) throw new IOException("closed");
            on.put(n, b);
        } catch (IOException | RuntimeException e) {
            log(n + " cannot join: " + e.getMessage());
        }
    }

    /** Notes how every light is set, then takes them all. -> how many joined; 0 too when another show, such as the Mac's, has them */
    int enter() throws IOException {
        load();                                     // a state an earlier run could not put back wins over show colours
        Map<String, Map<String, String>> state = locate();
        int busy = 0;
        for (String n : state.keySet()) if ("\"music\"".equals(state.get(n).get("21")) && !was.containsKey(n)) busy++;
        if (2 * busy > bulbs.size()) {
            log("another show has the lights");
            return 0;
        }
        state.forEach((n, s) -> { s.keySet().retainAll(Arrays.asList(KEEP)); was.putIfAbsent(n, s); });
        save();
        on.clear();
        left.clear();
        each(state.keySet(), this::join);
        start = next = System.nanoTime() / 1000000;
        retry = start + 30000;
        count = 0;
        return on.size();
    }

    private static String hex(int x) { return Integer.toHexString(0x10000 | x).substring(1); }

    /** One colour for every bulb. DP 28: jump, then hue, saturation, brightness, and no white light. */
    private void send(int hue, double v) {
        String dp = "\"28\":\"0" + hex(hue) + hex(1000) + hex((int) v) + "00000000\"";
        long now = System.nanoTime();
        for (Bulb b : on.values()) {
            String why = null;
            if ("false".equals(b.dps.get("20")) && now / 1000000 - start > 2500) {
                why = "was switched off by hand";
                left.add(b.name);
                was.get(b.name).put("20", "false");
                try { save(); } catch (IOException ignored) { }
            } else if (b.gone || (now - b.heardAt) / 1000000 > SILENT) why = "is silent";
            else try { b.set(dp); } catch (IOException e) { why = "is gone"; }
            if (why != null) {
                log(b.name + " " + why);
                on.remove(b.name);
                b.close();
            }
        }
    }

    /** Fades in while the bulbs wake up: their first answers come late. Then call tick() often. */
    void warm() {
        boolean slow = true;
        for (int i = 0; i < 200 && (slow || i < 40); i++) {
            send(HUES[0], Math.min(1000, 150 + 850 * i / 60.0));
            next = start + (i + 1) * TICK;
            sleep(Math.max(1, next - System.nanoTime() / 1000000));
            slow = false;
            for (Bulb b : on.values()) slow |= !b.awake();
        }
        log(on.size() + (slow ? " lights, slow" : " lights awake"));
    }

    /** A beat gives every bulb the next colour; between beats it eases down. Never stops sending: idle bulbs doze off. */
    void tick(boolean beat) {
        long now = System.nanoTime() / 1000000;
        if (!beat && now < next) return;
        if (beat) count++;
        bright = beat ? 1000 : Math.max(250, bright * 0.86);
        next = now + TICK;
        send(HUES[count % HUES.length], bright);
        if (now > retry && (back == null || !back.isAlive())) {            // bulbs that dropped out may come back
            retry = now + 30000;
            List<String> missing = new ArrayList<>(was.keySet());
            missing.removeAll(on.keySet());
            missing.removeAll(left);
            if (!missing.isEmpty()) (back = new Thread(() -> each(missing, this::join))).start();
        }
    }

    int size() { return on.size(); }

    /** Every light back to how it was, checked by reading it. What fails stays in the file for next time. */
    boolean leave() throws IOException {
        if (back != null) try { back.join(5000); } catch (InterruptedException ignored) { }
        for (Bulb b : on.values()) b.close();
        on.clear();
        sleep(300);
        if (was.isEmpty()) load();
        if (was.isEmpty()) return true;
        if (bulbs == null) locate();
        each(new ArrayList<>(was.keySet()), n -> { if (bulbs.containsKey(n) && putBack(n, was.get(n))) was.remove(n); });
        save();
        log(was.isEmpty() ? "all lights are back" : "NOT back yet: " + was.keySet());
        return was.isEmpty();
    }

    private boolean putBack(String n, Map<String, String> old) {
        for (int i = 0; i < 3; i++) {
            try (Bulb b = connect(n)) {
                StringBuilder first = new StringBuilder();
                for (String k : KEEP) if (old.containsKey(k)) {
                    if (k.equals("21") || k.equals("20")) {
                        if (first.length() > 0) b.set(first.toString());
                        sleep(250);
                        first.setLength(0);
                    }
                    first.append(first.length() > 0 ? "," : "").append('"').append(k).append("\":").append(old.get(k));
                }
                b.set(first.toString());
                sleep(650);
                Map<String, String> now = b.read();
                if (now != null && now.entrySet().containsAll(old.entrySet())) return true;
            } catch (IOException | RuntimeException ignored) { }
            sleep(1000);
        }
        return false;
    }
}
