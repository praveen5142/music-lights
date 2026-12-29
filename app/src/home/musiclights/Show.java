package home.musiclights;

import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.*;

/** Every bulb together. How each was set is kept in a file until every light has its own back. */
final class Show {
    // Six that look different on a wall, far apart from one to the next: red, green, magenta, light blue, orange, blue. No yellow: these
    // bulbs make it from red and green light, and on a wall that is white.
    static final int[] HUES = {0, 130, 315, 180, 30, 240};
    private static final String[] KEEP = {"22", "23", "24", "25", "21", "20"};       // put back in this order: the switch last
    // As clubs do it: brightness follows the beat, the colour stays for a phrase of four bars, or until the song drops or breaks down.
    private static final int TICK = 150, SILENT = 5000, PHRASE = 16, AGAIN = 3000;
    private static final Pattern LINE = Pattern.compile("(.+) (\\S+) (\\S+) ([0-9a-f]+)");

    private final File config, saved;
    private final Map<String, Bulb> on = new ConcurrentHashMap<>();
    private final Map<String, Map<String, String>> was = new ConcurrentHashMap<>();
    private final Set<String> left = ConcurrentHashMap.newKeySet();         // switched off by hand during the show
    private Map<String, String[]> bulbs;                                   // name -> id, address, key
    private long start, next, retry;
    private double bright = 400;
    private int count, since, part, rounds;
    private boolean turn;
    private volatile boolean over;
    private long beatAt;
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
        Set<String> lost = new TreeSet<>(bulbs.keySet());
        lost.removeAll(state.keySet());
        find(lost, state);
        return state;
    }

    /** Looks for lost bulbs, and adds those it finds to state. */
    private void find(Set<String> lost, Map<String, Map<String, String>> state) throws IOException {
        long now = System.nanoTime() / 1000000;
        if (lost.isEmpty() || now - searched < 600000) return;
        searched = now;
        Set<String> taken = new HashSet<>();
        bulbs.forEach((n, b) -> { if (!lost.contains(n)) taken.add(b[1]); });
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
        Bulb b = null;
        try {
            b = connect(n);
            if (!was.containsKey(n)) {                                    // it was out of reach when the show began
                Map<String, String> s = b.read();
                if (s == null) throw new IOException("no answer");
                s.keySet().retainAll(Arrays.asList(KEEP));
                was.put(n, s);
                save();
            }
            if (over) throw new IOException("given back");
            b.set("\"20\":true,\"21\":\"music\"");
            b.set(colour());                                               // at once: never white in between
            sleep(600);
            if (b.gone) throw new IOException("closed");
            on.put(n, b);
            log(n + " joined");
        } catch (IOException | RuntimeException e) {
            if (b != null) b.close();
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
        over = false;
        each(state.keySet(), this::join);
        start = next = System.nanoTime() / 1000000;
        retry = start + AGAIN;
        since = rounds = 0;
        return on.size();
    }

    private static String hex(int x) { return Integer.toHexString(0x10000 | x).substring(1); }

    /** DP 28: jump, then hue, saturation, brightness, and no white light. */
    private String colour() { return "\"28\":\"0" + hex(HUES[count % HUES.length]) + hex(1000) + hex((int) bright) + "00000000\""; }

    /** One colour for every bulb. */
    private void send() {
        String dp = colour();
        long now = System.nanoTime();
        for (Bulb b : on.values()) {
            String why = null;
            if ("false".equals(b.dps.get("20")) && now / 1000000 - start > 2500) {
                why = "was switched off by hand";
                left.add(b.name);
                was.get(b.name).put("20", "false");
                try { save(); } catch (IOException ignored) { }
            } else if (b.gone || (now - b.heardAt) / 1000000 > SILENT) why = "is silent";
            else if (!b.stuck()) try { b.set(dp); } catch (IOException e) { why = "is gone"; }
            if (why != null) {
                log(b.name + " " + why);
                on.remove(b.name);
                b.close();
            }
        }
    }

    /** beat: flash, then ease down until the next one. mood: as Beats has it; a new part of the song brings a new colour early.
     *  Without beats the last colour stays, steady; so do the first 6 s, because bulbs answer late until they are awake.
     *  Never stops sending: idle bulbs doze off. */
    void tick(boolean beat, int mood) {
        long now = System.nanoTime() / 1000000;
        if (!beat && now < next) return;
        next = now + TICK;
        beat &= now - start > 6000;
        turn |= mood != 0 && mood != part;
        part = mood;
        if (beat) {
            if (++since >= (turn ? PHRASE / 4 : mood > 0 ? PHRASE / 2 : PHRASE)) {
                count++;
                since = 0;
                turn = false;
            }
            bright = mood < 0 ? 650 : 1000;                                // calm in a breakdown
            beatAt = now;
        } else if (now - beatAt > 1500) {
            bright = 600;
            next = now + 500;
        } else bright = Math.max(mood < 0 ? 400 : 250, bright * 0.7);
        send();
        if (now > retry && (back == null || !back.isAlive())) {            // the Wi-Fi may lose every bulb for some seconds: keep asking
            retry = now + AGAIN;
            Set<String> missing = new TreeSet<>(bulbs.keySet());
            missing.removeAll(on.keySet());
            missing.removeAll(left);
            rounds = missing.isEmpty() ? 0 : rounds + 1;
            if (!missing.isEmpty()) (back = new Thread(() -> {
                each(missing, this::join);
                if (rounds < 20) return;                                   // a minute or more: the router may have moved it
                missing.removeAll(on.keySet());
                try { find(missing, new ConcurrentHashMap<>()); } catch (IOException e) { log("" + e); }
            })).start();
        }
    }

    int size() { return on.size(); }

    /** Every light back to how it was, checked by reading it. What fails stays in the file for next time. */
    boolean leave() throws IOException {
        over = true;
        if (back != null) try { back.join(10000); } catch (InterruptedException ignored) { }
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
