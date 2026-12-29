package home.musiclights;

/** Hears the beat and says when the next one is due, from the slices Android's Visualizer gives: 1024 samples, one every 20 ms.
 *  The method is that of BTrack (Stark, Davies, Plumbley 2009): how much louder each band got, the tempo at which that repeats,
 *  and a running score that carries the beat through quiet moments. */
final class Beats {
    static final int RATE = 48000, HOP = 960, SLICE = 1024, WIN = 2 * SLICE;     // two slices end to end: one alone blurs the bass
    static final double STEP = (double) HOP / RATE, MIN_GAP = 0.34, SLOWEST = 0.9, STEADY = 0.12, STILL = 0.08;
    static final int SURE = 800;                                 // 2 s more of steady beat than of none: that is music; 16 s without: no more
    static final double PART = 1.0;                              // this much louder or quieter than the last 12 s: another part of the song

    private final double lead;
    private final int[] from, to;                                // each band's first and last+1 frequency
    private final double[] weight, usual, shape = new double[WIN], re = new double[WIN], im = new double[WIN];
    private double[] before1, before2;
    private double[] hits = new double[260], score = new double[260];
    private float[] prev = new float[SLICE];
    private long n;
    private double gap = 0.5, due = Double.NaN, last = -9, said = -9;
    private final double[] gaps = new double[10];                // the tempo over the last 4 s
    private int sure;
    private boolean music;
    private double loud, usually;
    double t, steady;
    /** The part of the song: 1 it has just got fuller (a drop, a chorus), -1 it has just thinned out (a breakdown), 0 it goes on. */
    volatile int mood;

    /** lead: seconds to speak up before a beat is due; negative when the sound is heard ahead of the room. */
    Beats(double lead) {
        this.lead = lead;
        int[] a = new int[21], b = new int[21];
        int k = 0;
        double hz = (double) RATE / WIN;
        for (int i = 0; i < 21; i++) {
            double lo = 40 * Math.pow(200, i / 21.0), hi = 40 * Math.pow(200, (i + 1) / 21.0);
            int p = (int) Math.ceil(lo / hz - 1e-9), q = (int) Math.ceil(hi / hz - 1e-9);
            if (q > p) { a[k] = p; b[k++] = q; }
        }
        from = java.util.Arrays.copyOf(a, k);
        to = java.util.Arrays.copyOf(b, k);
        weight = new double[k];
        usual = new double[k];
        double sum = 0;
        for (int i = 0; i < k; i++) {
            double mid = (from[i] + to[i] - 1) / 2.0 * hz;
            sum += weight[i] = mid < 200 ? 3 : mid < 4000 ? 0.3 : 1;                // between drums and cymbals are the voices
        }
        for (int i = 0; i < k; i++) weight[i] /= sum;
        for (int i = 0; i < WIN; i++) shape[i] = 0.5 - 0.5 * Math.cos(2 * Math.PI * i / (WIN - 1));
    }

    /** Surely music? Speech can sound steady for a moment, but only music also keeps its tempo: together 1-4% of the time in
     *  three audiobooks, 58-100% in ten songs (2026-12-28). Once it is music, a quiet verse may be less steady,
     *  and neither talk over it nor a change of tempo, which looks unsteady for 4 s, must stop the lights. */
    boolean music() { return music; }

    private boolean isSteady() {
        double lo = 9, hi = 0;
        for (double g : gaps) { lo = Math.min(lo, g); hi = Math.max(hi, g); }
        return steady >= (music ? STILL : STEADY) && hi < 1.06 * lo;
    }

    /** x: the newest slice, -1..1 -> change the lights now? */
    boolean step(float[] x) {
        for (int i = 0; i < SLICE; i++) {
            re[i] = prev[i] * shape[i];
            re[i + SLICE] = x[i] * shape[i + SLICE];
        }
        java.util.Arrays.fill(im, 0);
        System.arraycopy(x, 0, prev, 0, SLICE);
        fft(re, im);
        n++;
        t = n * STEP;
        double[] now = new double[from.length];
        double hit = 0, all = 0;
        for (int i = 0; i < now.length; i++) {
            double p = 0;
            for (int k = from[i]; k < to[i]; k++) p += re[k] * re[k] + im[k] * im[k];
            p = p / (to[i] - from[i]) + 1e-7;
            all += weight[i] * Math.log(p);
            usual[i] = n == 1 ? p : 0.99 * usual[i] + 0.01 * p;
            now[i] = Math.log1p(p / usual[i]);
            if (before2 != null) hit += weight[i] * Math.max(now[i] - before2[i], 0);
        }
        before2 = before1;
        before1 = now;
        push(hits, hit);
        loud = n == 1 ? all : loud + 0.01 * (all - loud);
        usually = n == 1 ? all : usually + 0.0017 * (all - usually);
        double more = loud - usually;
        if (Math.abs(more) > PART) mood = more > 0 ? 1 : -1;
        else if (Math.abs(more) < PART / 2) mood = 0;
        if (n % 20 == 0) { tempo(); push(gaps, gap); }
        sure = Math.max(0, Math.min(SURE, sure + (isSteady() ? 8 : music ? -1 : -8)));
        music = sure == SURE || music && sure > 0;
        double g = gap / STEP;
        push(score, 0.1 * hit + 0.9 * best(score, score.length, g));
        if (Double.isNaN(due) || t >= due + gap / 2) predict(g);
        if (last < due - gap / 2 && t >= due - lead) {
            if (t - said < MIN_GAP - 1e-6) return false;
            last = due;
            if (music) {
                said = t;
                return true;
            }
        }
        return false;
    }

    private static void push(double[] a, double v) {
        System.arraycopy(a, 1, a, 0, a.length - 1);
        a[a.length - 1] = v;
    }

    /** The strongest earlier score about one gap back, seen from position end. */
    private static double best(double[] s, int end, double g) {
        double m = 0;
        for (int b = Math.max(2, (int) (g / 2)); b <= (int) (2 * g); b++) {
            double l = 5 * Math.log(b / g);
            m = Math.max(m, Math.exp(-0.5 * l * l) * s[end - b]);
        }
        return m;
    }

    private void predict(double g) {
        int ahead = (int) Math.rint(g), k = 0;
        double[] s = java.util.Arrays.copyOf(score, score.length + ahead);
        double top = -1;
        for (int i = 0; i < ahead; i++) {
            s[score.length + i] = 0.9 * best(s, score.length + i, g);
            double z = (i + 1 - g / 2) / (g / 4), v = s[score.length + i] * Math.exp(-0.5 * z * z);
            if (v > top) { top = v; k = i + 1; }
        }
        due = t + k * STEP;
    }

    private void tempo() {
        int len = hits.length;
        double[] v = new double[len];
        double mean = 0, power = 0;
        for (int i = 0; i < len; i++) {
            double sum = 0;
            for (int j = Math.max(0, i - 16); j <= Math.min(len - 1, i + 16); j++) sum += hits[j];
            v[i] = Math.max(hits[i] - sum / 33, 0);
            mean += v[i] / len;
        }
        for (int i = 0; i < len; i++) { v[i] -= mean; power += v[i] * v[i]; }
        if (n < 90 || power < 1e-12) { steady = n < 90 ? steady : 0; return; }
        int lo = (int) Math.ceil(MIN_GAP / STEP - 1e-9), hi = (int) (SLOWEST / STEP + 1e-9), arg = lo;
        double[] same = new double[4 * hi + 2], comb = new double[hi + 1], c = new double[hi + 1];
        for (int l = lo; l < same.length; l++) {
            for (int i = l; i < len; i++) same[l] += v[i] * v[i - l];
            same[l] /= power;
        }
        for (int l = lo; l <= hi; l++) {
            comb[l] = same[l];
            for (int k = 2; k <= 4; k++) comb[l] += Math.max(same[k * l], Math.max(same[k * l - 1], same[k * l + 1])) / k;
            double sec = l * STEP, a = log2(sec / 0.52) / 0.7, b = log2(sec / gap) / 0.05;
            c[l] = comb[l] * Math.exp(-0.5 * a * a) * (1 + (music ? 1 : 0.35) * Math.exp(-0.5 * b * b));
            if (c[l] > c[arg]) arg = l;
        }
        double off = 0;
        if (arg > lo && arg < hi) {
            double d = c[arg - 1] - 2 * c[arg] + c[arg + 1];
            if (d < 0) off = 0.5 * (c[arg - 1] - c[arg + 1]) / d;
        }
        gap = (arg + off) * STEP;
        steady = comb[arg] / 2.08;
    }

    private static double log2(double x) { return Math.log(x) / Math.log(2); }

    private static final double[] COS = new double[WIN / 2], SIN = new double[WIN / 2];
    static {
        for (int i = 0; i < WIN / 2; i++) {
            COS[i] = Math.cos(2 * Math.PI * i / WIN);
            SIN[i] = -Math.sin(2 * Math.PI * i / WIN);
        }
    }

    private static void fft(double[] re, double[] im) {
        for (int i = 1, j = 0; i < WIN; i++) {
            int bit = WIN >> 1;
            for (; (j & bit) != 0; bit >>= 1) j ^= bit;
            j ^= bit;
            if (i < j) { double r = re[i]; re[i] = re[j]; re[j] = r; }        // im is all zero here
        }
        for (int len = 2; len <= WIN; len <<= 1)
            for (int i = 0; i < WIN; i += len)
                for (int k = 0; k < len / 2; k++) {
                    int p = i + k, q = p + len / 2, w = k * (WIN / len);
                    double r = re[q] * COS[w] - im[q] * SIN[w], m = re[q] * SIN[w] + im[q] * COS[w];
                    re[q] = re[p] - r; im[q] = im[p] - m;
                    re[p] += r; im[p] += m;
                }
    }
}
