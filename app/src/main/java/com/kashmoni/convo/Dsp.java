package com.kashmoni.convo;

/**
 * The audio clean-up + mastering chain from convo-tts/convogen.py, ported to pure Java so the
 * phone needs no ffmpeg. Same numbers as the Python: trim dead air at -45 dB (keep 25 ms),
 * level to RMS 0.075 (peak 0.94), then a linear EQ chain per speaker ("warm" by default).
 * Every filter is a plain causal biquad: output length == input length, so stems stay
 * sample-aligned and a silent speaker stays digital silence.
 */
public final class Dsp {

    private Dsp() {}

    // ------------------------------------------------------------------ trim / level

    /** Cut the dead air edge-tts pads around a clip. */
    public static float[] trimSilence(float[] x, int sr) {
        return trimSilence(x, sr, -45f, 25f);
    }

    public static float[] trimSilence(float[] x, int sr, float threshDb, float keepMs) {
        if (x == null || x.length == 0) return x;
        float thresh = (float) Math.pow(10.0, threshDb / 20.0);
        int first = -1, last = -1;
        for (int i = 0; i < x.length; i++) {
            float a = Math.abs(x[i]);
            if (a > thresh) {
                if (first < 0) first = i;
                last = i;
            }
        }
        if (first < 0) return x;
        int keep = (int) (sr * keepMs / 1000.0);
        int a = Math.max(0, first - keep);
        int b = Math.min(x.length, last + 1 + keep);
        float[] y = new float[b - a];
        System.arraycopy(x, a, y, 0, y.length);
        return y;
    }

    public static float[] level(float[] x) {
        return level(x, 0.075f, 0.94f);
    }

    /**
     * Loudness for one line. With natural timing on, the short reactions (one or two words:
     * "Yeah.", "Mm-hm.", "Oh no.") are levelled a little softer, the way a real back-channel sits
     * under the voice it reacts to. Long lines are levelled exactly as before.
     */
    public static float[] levelLine(float[] x, boolean natural, int words) {
        if (natural && words >= 1 && words <= 2) return level(x, 0.050f, 0.80f);
        return level(x);
    }

    public static float[] level(float[] x, float targetRms, float peak) {
        if (x == null || x.length == 0) return x;
        double sum = 0;
        for (float v : x) sum += (double) v * v;
        float rms = (float) Math.sqrt(sum / x.length);
        if (rms < 1e-5f) return x;
        float g = targetRms / rms;
        float max = 0;
        for (float v : x) max = Math.max(max, Math.abs(v * g));
        if (max > peak) g *= peak / max;
        float[] y = new float[x.length];
        for (int i = 0; i < x.length; i++) y[i] = x[i] * g;
        return y;
    }

    // ------------------------------------------------------------------ biquad EQ

    /** One RBJ-cookbook biquad, direct form II transposed, processed in place. */
    private static final class Biquad {
        double b0, b1, b2, a1, a2, z1, z2;

        void scale(double a0) {
            b0 /= a0; b1 /= a0; b2 /= a0; a1 /= a0; a2 /= a0;
        }

        void run(float[] x) {
            for (int i = 0; i < x.length; i++) {
                double in = x[i];
                double out = b0 * in + z1;
                z1 = b1 * in - a1 * out + z2;
                z2 = b2 * in - a2 * out;
                x[i] = (float) out;
            }
        }
    }

    private static Biquad highpass(double f, double q, int sr) {
        double w = 2 * Math.PI * f / sr, c = Math.cos(w), s = Math.sin(w);
        double alpha = s / (2 * q);
        Biquad b = new Biquad();
        b.b0 = (1 + c) / 2; b.b1 = -(1 + c); b.b2 = (1 + c) / 2;
        b.a1 = -2 * c; b.a2 = 1 - alpha;
        b.scale(1 + alpha);
        return b;
    }

    private static Biquad lowpass(double f, double q, int sr) {
        double w = 2 * Math.PI * f / sr, c = Math.cos(w), s = Math.sin(w);
        double alpha = s / (2 * q);
        Biquad b = new Biquad();
        b.b0 = (1 - c) / 2; b.b1 = 1 - c; b.b2 = (1 - c) / 2;
        b.a1 = -2 * c; b.a2 = 1 - alpha;
        b.scale(1 + alpha);
        return b;
    }

    private static Biquad peaking(double f, double q, double gainDb, int sr) {
        double w = 2 * Math.PI * f / sr, c = Math.cos(w), s = Math.sin(w);
        double A = Math.pow(10, gainDb / 40), alpha = s / (2 * q);
        Biquad b = new Biquad();
        b.b0 = 1 + alpha * A; b.b1 = -2 * c; b.b2 = 1 - alpha * A;
        b.a1 = -2 * c; b.a2 = 1 - alpha / A;
        b.scale(1 + alpha / A);
        return b;
    }

    /** Low shelf; S = shelf slope (ffmpeg's lowshelf default width q=0.5 is about S=0.5). */
    private static Biquad lowshelf(double f, double gainDb, double s, int sr) {
        double w = 2 * Math.PI * f / sr, c = Math.cos(w), sn = Math.sin(w);
        double A = Math.pow(10, gainDb / 40);
        double alpha = sn / 2 * Math.sqrt((A + 1 / A) * (1 / s - 1) + 2);
        double sq = 2 * Math.sqrt(A) * alpha;
        Biquad b = new Biquad();
        b.b0 = A * ((A + 1) - (A - 1) * c + sq);
        b.b1 = 2 * A * ((A - 1) - (A + 1) * c);
        b.b2 = A * ((A + 1) - (A - 1) * c - sq);
        b.a1 = -2 * ((A - 1) + (A + 1) * c);
        b.a2 = (A + 1) + (A - 1) * c - sq;
        b.scale((A + 1) + (A - 1) * c + sq);
        return b;
    }

    public static final String[] MASTERS = {"warm", "phone", "none"};

    /**
     * Linear EQ chain, same as convo-tts MASTERS:
     * warm  = highpass 75, lowshelf 210 +2.5 dB, 2900 Hz Q1.4 -2 dB, 6800 Hz Q1.2 -1.5 dB, lowpass 10500
     * phone = highpass 300, lowpass 3400 (call band)
     */
    public static float[] master(float[] x, int sr, String mode) {
        if (x == null || x.length == 0 || mode == null || "none".equals(mode)) return x;
        Biquad[] chain = chainFor(sr, mode);
        if (chain == null) return x;
        float[] y = x.clone();
        for (Biquad b : chain) b.run(y);
        return y;
    }

    private static Biquad[] chainFor(int sr, String mode) {
        if (mode == null || "none".equals(mode)) return null;
        if ("phone".equals(mode)) {
            return new Biquad[]{
                    highpass(300, 0.7071, sr),
                    lowpass(3400, 0.7071, sr)};
        }
        if ("warm".equals(mode)) {
            return new Biquad[]{
                    highpass(75, 0.7071, sr),
                    lowshelf(210, 2.5, 0.5, sr),
                    peaking(2900, 1.4, -2.0, sr),
                    peaking(6800, 1.2, -1.5, sr),
                    lowpass(10500, 0.7071, sr)};
        }
        return null;
    }

    /** The master EQ as a stream: feed successive chunks, filter state carries over -> same as one big master(). */
    public static final class Masterer {
        private final Biquad[] chain;
        private Masterer(Biquad[] chain) { this.chain = chain; }
        public void run(float[] chunk) {
            if (chain == null || chunk == null) return;
            for (Biquad b : chain) b.run(chunk);
        }
    }

    public static Masterer masterer(int sr, String mode) {
        return new Masterer(chainFor(sr, mode));
    }
}
