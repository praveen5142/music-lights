package home.musiclights;

/** A QR code writer with only what a sign-in needs: up to 106 bytes (Tuya's text has 81), error correction M, always mask 0.
 *  Follows ISO 18004 as Project Nayuki's QR Code generator lays it out. */
final class Qr {
    private static final int[] CHECK = {0, 10, 16, 26, 18, 24, 16}, BLOCKS = {0, 1, 1, 1, 2, 2, 4};        // by version

    private final int n;
    private final boolean[][] dark, fixed;                             // [y][x]; fixed: not for data

    /** -> rows of modules, true where dark, without the white border (4 modules) it needs around it */
    static boolean[][] of(String text) {
        byte[] in = text.getBytes();
        for (int v = 1; v < 7; v++) if (in.length + 2 <= words(v) - CHECK[v] * BLOCKS[v]) return new Qr(v, in).dark;
        throw new IllegalArgumentException("QR");
    }

    /** How many bytes fit beside the fixed patterns. */
    private static int words(int v) {
        return ((16 * v + 128) * v + (v < 2 ? 64 : 39)) / 8;
    }

    private Qr(int v, byte[] in) {
        n = 17 + 4 * v;
        dark = new boolean[n][n];
        fixed = new boolean[n][n];
        for (int i = 0; i < n; i++) { set(6, i, i % 2 == 0); set(i, 6, i % 2 == 0); }
        square(3, 3, 4);
        square(n - 4, 3, 4);
        square(3, n - 4, 4);
        if (v > 1) square(n - 7, n - 7, 2);
        for (int i = 0; i < 15; i++) {                                 // twice: "error correction M, mask 0" is always 0x5412
            boolean b = (0x5412 >> i & 1) == 1;
            set(i < 8 ? 8 : i == 8 ? 7 : 14 - i, i < 6 ? i : i < 8 ? i + 1 : 8, b);
            set(i < 8 ? n - 1 - i : 8, i < 8 ? 8 : n - 15 + i, b);
        }
        set(8, n - 8, true);
        byte[] all = words(v, in);
        int i = 0;
        for (int right = n - 1; right > 0; right -= 2) {               // two columns at a time, up and down, from the right
            if (right == 6) right = 5;
            for (int k = 0; k < 2 * n; k++) {
                int x = right - k % 2, y = (right + 1 & 2) == 0 ? n - 1 - k / 2 : k / 2;
                if (fixed[y][x]) continue;
                dark[y][x] = (i < 8 * all.length && (all[i / 8] >> 7 - i % 8 & 1) == 1) ^ (x + y) % 2 == 0;
                i++;
            }
        }
    }

    private void set(int x, int y, boolean b) { dark[y][x] = b; fixed[y][x] = true; }

    /** A corner square (reach 4, its white rim included) or a small one (reach 2). */
    private void square(int cx, int cy, int reach) {
        for (int y = Math.max(0, cy - reach); y <= Math.min(n - 1, cy + reach); y++) for (int x = Math.max(0, cx - reach); x <= Math.min(n - 1, cx + reach); x++) {
            int far = Math.max(Math.abs(x - cx), Math.abs(y - cy));
            set(x, y, reach == 4 ? far != 2 && far != 4 : far != 1);
        }
    }

    /** The text in blocks, each with its check bytes, interleaved. */
    private static byte[] words(int v, byte[] in) {
        int total = words(v), blocks = BLOCKS[v], check = CHECK[v], size = total - check * blocks;
        byte[] data = new byte[size], out = new byte[total];
        data[0] = (byte) (0x40 | in.length >> 4);                      // "bytes", how many, then the text, half a byte late
        data[1] = (byte) (in.length << 4);
        for (int i = 0; i < in.length; i++) {
            data[i + 1] |= (in[i] & 255) >> 4;
            data[i + 2] = (byte) (in[i] << 4);
        }
        for (int i = in.length + 2; i < size; i++) data[i] = (byte) ((i - in.length) % 2 == 0 ? 0xEC : 0x11);
        int[] by = new int[check];                                     // what to divide by: (x-1)(x-2)(x-4)...
        by[check - 1] = 1;
        for (int i = 0, root = 1; i < check; i++, root = times(root, 2))
            for (int j = 0; j < check; j++) by[j] = times(by[j], root) ^ (j + 1 < check ? by[j + 1] : 0);
        int small = size / blocks, late = blocks - size % blocks, from = 0;      // blocks from `late` on hold one byte more
        for (int b = 0; b < blocks; b++) {
            int len = small + (b < late ? 0 : 1);
            int[] rest = new int[check];
            for (int i = 0; i < len; i++) {
                int x = data[from + i] & 255, f = x ^ rest[0];
                out[i < small ? i * blocks + b : small * blocks + b - late] = (byte) x;
                for (int j = 0; j < check; j++) rest[j] = (j + 1 < check ? rest[j + 1] : 0) ^ times(by[j], f);
            }
            for (int j = 0; j < check; j++) out[size + j * blocks + b] = (byte) rest[j];
            from += len;
        }
        return out;
    }

    private static int times(int a, int b) {
        int r = 0;
        for (int i = 7; i >= 0; i--) r = r << 1 ^ (r >> 7) * 0x11D ^ (b >> i & 1) * a;
        return r;
    }
}
