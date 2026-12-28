package home.musiclights;

import java.io.*;
import java.net.*;
import java.nio.ByteBuffer;
import java.security.SecureRandom;
import java.util.*;
import java.util.regex.*;
import javax.crypto.*;
import javax.crypto.spec.*;

/** One Tuya bulb over one open connection: local protocol 3.5, as tinytuya's XenonDevice.py and message_helper.py speak it. */
final class Bulb implements Closeable {
    private static final Pattern DP = Pattern.compile("\"(\\d+)\":(\"(?:[^\"\\\\]|\\\\.)*\"|true|false|-?\\d+)");
    private static final int START = 3, FINISH = 5, STATUS = 8, CONTROL = 13, QUERY = 16;
    private static final byte[] VERSION = Arrays.copyOf("3.5".getBytes(), 15);

    final String name, id, ip;
    private final byte[] key;
    private final Socket s = new Socket();
    private final DataInputStream in;
    private final OutputStream out;
    private byte[] session;
    private int seq = 1, cmd;
    /** What the bulb last said: DP -> value, exactly as it wrote it. */
    final Map<String, String> dps = new java.util.concurrent.ConcurrentHashMap<>();
    volatile boolean gone;
    volatile long heardAt = System.nanoTime();
    private final ArrayDeque<Long> asked = new ArrayDeque<>();
    private final List<Integer> late = new ArrayList<>();       // ms it took to answer, for its last ten colours

    Bulb(String name, String id, String ip, byte[] key) throws IOException {
        this.name = name; this.id = id; this.ip = ip; this.key = key;
        try {
            s.setTcpNoDelay(true);
            s.connect(new InetSocketAddress(ip, 6668), 2000);
            s.setSoTimeout(2500);
            in = new DataInputStream(new BufferedInputStream(s.getInputStream()));
            out = s.getOutputStream();
            byte[] mine = new byte[16];
            new SecureRandom().nextBytes(mine);
            session = key;
            write(START, mine);
            byte[] got = readFrame();                        // return code, its nonce, proof that it knows the key
            if (got.length < 48) throw new IOException("answer");
            byte[] its = Arrays.copyOfRange(got, got.length - 48, got.length - 32), mix = new byte[16];
            if (!Arrays.equals(hmac(mine), Arrays.copyOfRange(got, got.length - 32, got.length))) throw new IOException("wrong key");
            write(FINISH, hmac(its));
            for (int i = 0; i < 16; i++) mix[i] = (byte) (mine[i] ^ its[i]);
            session = Arrays.copyOf(gcm(Cipher.ENCRYPT_MODE, key, Arrays.copyOf(mine, 12), null, mix, 0, 16), 16);
        } catch (IOException | RuntimeException e) {
            close();
            throw e;
        }
        new Thread(this::listen).start();
    }

    private void listen() {
        try {
            s.setSoTimeout(0);
            while (true) {
                String said = new String(readFrame());
                long now = System.nanoTime();
                heardAt = now;
                Matcher m = DP.matcher(said);
                while (m.find()) dps.put(m.group(1), m.group(2));
                if (cmd == CONTROL) synchronized (asked) {
                    Long at = asked.poll();
                    if (at != null) late.add((int) ((now - at) / 1000000));
                    if (late.size() > 10) late.remove(0);
                }
            }
        } catch (IOException | RuntimeException e) {
            gone = true;
            close();
        }
    }

    /** dps: such as "20":true,"21":"music" */
    void set(String dps) throws IOException {
        byte[] json = ("{\"protocol\":5,\"t\":" + System.currentTimeMillis() / 1000 + ",\"data\":{\"dps\":{" + dps + "}}}").getBytes();
        byte[] all = Arrays.copyOf(VERSION, VERSION.length + json.length);
        System.arraycopy(json, 0, all, VERSION.length, json.length);
        synchronized (asked) { asked.add(System.nanoTime()); }
        write(CONTROL, all);
    }

    /** Asks for the bulb's state and waits for it. -> null if it does not come */
    Map<String, String> read() throws IOException {
        dps.clear();
        write(QUERY, "{}".getBytes());
        for (int i = 0; i < 120 && !gone; i++) {
            Show.sleep(20);
            if (dps.containsKey("20") && dps.containsKey("21")) { Show.sleep(20); return new TreeMap<>(dps); }
        }
        return null;
    }

    /** Did it answer its last ten colours within 100 ms? */
    boolean awake() { synchronized (asked) { return late.size() == 10 && Collections.max(late) <= 100; } }

    void forget() { synchronized (asked) { late.clear(); } }

    @Override public void close() { try { s.close(); } catch (IOException ignored) { } }

    /** prefix, two zeros, number, command, length | nonce, sealed body, seal | suffix; all from the zeros to the length is signed too */
    private synchronized void write(int cmd, byte[] body) throws IOException {
        byte[] iv = new byte[12];
        new SecureRandom().nextBytes(iv);
        ByteBuffer b = ByteBuffer.allocate(18 + 12 + body.length + 16 + 4);
        b.putInt(0x6699).putShort((short) 0).putInt(seq++).putInt(cmd).putInt(12 + body.length + 16);
        byte[] sealed = gcm(Cipher.ENCRYPT_MODE, session, iv, Arrays.copyOfRange(b.array(), 4, 18), body, 0, body.length);
        b.put(iv).put(sealed).putInt(0x9966);
        out.write(b.array());
    }

    /** -> what it said; cmd is what about */
    private byte[] readFrame() throws IOException {
        byte[] head = new byte[18];
        in.readFully(head);
        ByteBuffer h = ByteBuffer.wrap(head);
        int len = h.getInt(14);
        if (h.getInt(0) != 0x6699 || len < 28 || len > 65536) throw new IOException("not 3.5");
        byte[] b = new byte[len + 4];
        in.readFully(b);
        cmd = h.getInt(10);
        return gcm(Cipher.DECRYPT_MODE, session, Arrays.copyOf(b, 12), Arrays.copyOfRange(head, 4, 18), b, 12, len - 12);
    }

    static byte[] gcm(int mode, byte[] key, byte[] iv, byte[] signed, byte[] data, int off, int len) throws IOException {
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(mode, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, iv));
            if (signed != null) c.updateAAD(signed);
            return c.doFinal(data, off, len);
        } catch (java.security.GeneralSecurityException e) {
            throw new IOException(e);
        }
    }

    private byte[] hmac(byte[] x) throws IOException { return hmac(key, x); }

    static byte[] hmac(byte[] key, byte[] x) throws IOException {
        try {
            Mac m = Mac.getInstance("HmacSHA256");
            m.init(new SecretKeySpec(key, "HmacSHA256"));
            return m.doFinal(x);
        } catch (java.security.GeneralSecurityException e) {
            throw new IOException(e);
        }
    }
}
