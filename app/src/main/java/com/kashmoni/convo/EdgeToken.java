package com.kashmoni.convo;

/**
 * Port of edge-tts 7.3.1 drm.py (the Sec-MS-GEC v2 token).
 * Pure Java, no Android imports -> the same file is compiled and tested on a desktop JVM
 * (see jvmtest/TokenCheck.java) so the phone build does exactly what was verified.
 */
public final class EdgeToken {
    public static final String TRUSTED_CLIENT_TOKEN = "6A5AA1D4EAFF4E9FB37E23D68491D6F4";
    public static final String SEC_MS_GEC_VERSION = "2-143.0.3650.75";

    private static final long MASK = 0xFFFFFFFFL;
    private static final long WIN_EPOCH = 11644473600L;

    private static final long[] SHA256_INITIAL = {
            0x6A09E667L, 0xBB67AE85L, 0x3C6EF372L, 0xA54FF53AL,
            0x510E527FL, 0x9B05688CL, 0x1F83D9ABL, 0x5BE0CD19L};
    private static final long[] SHA256_STATE = {
            0xFD9FBEA2L, 0x91243CE7L, 0xBE499094L, 0xCD2E1E0AL,
            0x6C006F49L, 0x04BD35ABL, 0xFEB0A7E4L, 0x03EFFBD2L};
    private static final long[] SHA256_SCHEDULE = {
            0xEB24BF9EL, 0x1558691FL, 0xA0C09EE2L, 0x0CFA32BAL,
            0xA622EE8CL, 0xD1DD9491L, 0xC0DD25A0L, 0xF9E70AB6L,
            0xF0C31573L, 0x7058CE4EL, 0x7188E606L, 0x00E5AB33L,
            0xD258B060L, 0x72766564L};
    private static final long[] SHA256_ROUND = {
            0x428A2F98L, 0x71374491L, 0xB5C0FBCFL, 0xE9B5DBA5L, 0x3956C25BL, 0x59F111F1L,
            0x923F82A4L, 0xAB1C5ED5L, 0xD807AA98L, 0x12835B01L, 0x243185BEL, 0x550C7DC3L,
            0x72BE5D74L, 0x80DEB1FEL, 0x9BDC06A7L, 0xC19BF174L, 0xE49B69C1L, 0xEFBE4786L,
            0x0FC19DC6L, 0x240CA1CCL, 0x2DE92C6FL, 0x4A7484AAL, 0x5CB0A9DCL, 0x76F988DAL,
            0x983E5152L, 0xA831C66DL, 0xB00327C8L, 0xBF597FC7L, 0xC6E00BF3L, 0xD5A79147L,
            0x06CA6351L, 0x14292967L, 0x27B70A85L, 0x2E1B2138L, 0x4D2C6DFCL, 0x53380D13L,
            0x650A7354L, 0x766A0ABBL, 0x81C2C92EL, 0x92722C85L, 0xA2BFE8A1L, 0xA81A664BL,
            0xC24B8B70L, 0xC76C51A3L, 0xD192E819L, 0xD6990624L, 0xF40E3585L, 0x106AA070L,
            0x19A4C116L, 0x1E376C08L, 0x2748774CL, 0x34B0BCB5L, 0x391C0CB3L, 0x4ED8AA4AL,
            0x5B9CCA4FL, 0x682E6FF3L, 0x748F82EEL, 0x78A5636FL, 0x84C87814L, 0x8CC70208L,
            0x90BEFFFAL, 0xA4506CEBL, 0xBEF9A3F7L, 0xC67178F2L};
    private static final long SHA256_ADJUSTMENT = 0xC9DC06A7L;
    private static final long[] SHA256_BLOCK = new long[64];

    static {
        System.arraycopy(SHA256_ROUND, 0, SHA256_BLOCK, 0, 64);
        SHA256_BLOCK[14] = SHA256_ADJUSTMENT;
    }

    private static final long SIGMA0_ADJ = 0x059C0B80L;
    private static final long SIGMA1_ADJ = 0x000B92C0L;

    private static final long[][] CS64_COEFF = {
            {0xE82E91B1L, 0xB32700D0L}, {0x44DE24C6L, 0x88DFF51DL}, {0x3BEB65BCL, 0x29514038L},
            {0xC89C5933L, 0xB328CBDFL}, {0x8D1EC211L, 0xD405B4D5L}, {0x314EF5D5L, 0x26E55F3CL},
            {0xE92491B1L, 0x607801C6L}, {0xF0A5B9D5L, 0x82B2C1FBL}, {0x06064CF3L, 0xFA51A3DAL},
            {0xDA79FA60L, 0x207CC464L}, {0xBED20560L, 0x3C3C74F3L}, {0x89F9C9F8L, 0xD2D14B61L},
            {0x35FA38C6L, 0xBB04A2C1L}, {0xCB49E3C6L, 0xC5626167L}};
    private static final long CS64_FACTOR = 0x82893933L;
    private static final long CS64_ADJ0 = 0xF2F90B1AL;
    private static final long CS64_ADJ1 = 0x0B1A0000L;

    private EdgeToken() {}

    private static long rol16(long v) {
        v &= MASK;
        return ((v << 16) | (v >>> 16)) & MASK;
    }

    private static long sigma0(long v) {
        v &= MASK;
        return ((v >>> 7) ^ (v << 25) ^ (v >>> 18) ^ (v << 14) ^ (v >>> 3)) & MASK;
    }

    private static long sigma1(long v) {
        v &= MASK;
        return ((v >>> 17) ^ (v << 15) ^ (v >>> 19) ^ (v << 13) ^ (v >>> 10)) & MASK;
    }

    private static void expandSchedule(long[] w, int first) {
        for (int i = first; i < 64; i++) {
            long x = w[i - 2], y = w[i - 15];
            long s1 = (x >>> 17) ^ (x << 15) ^ (x >>> 19) ^ (x << 13) ^ (x >>> 10);
            long s0 = (y >>> 7) ^ (y << 25) ^ (y >>> 18) ^ (y << 14) ^ (y >>> 3);
            w[i] = (s1 + w[i - 7] + s0 + w[i - 16]) & MASK;
        }
    }

    private static long[] rounds(long[] state, long[] w, int firstRound) {
        long a = state[0], b = state[1], c = state[2], d = state[3],
                e = state[4], f = state[5], g = state[6], h = state[7];
        long[] k = firstRound == 14 ? SHA256_BLOCK : SHA256_ROUND;
        int aligned = Math.min(64, ((firstRound + 7) / 8) * 8);
        for (int i = firstRound; i < aligned; i++) {
            long rotE = e * 0x100000001L, rotA = a * 0x100000001L;
            long t1 = h
                    + ((rotE >>> 6) ^ (rotE >>> 11) ^ (rotE >>> 25))
                    + (g ^ (e & (f ^ g))) + k[i] + w[i];
            long t2 = ((rotA >>> 2) ^ (rotA >>> 13) ^ (rotA >>> 22)) + ((a & b) | (c & (a | b)));
            long na = (t1 + t2) & MASK;
            long nd = (d + t1) & MASK;
            h = g; g = f; f = e; e = nd; d = c; c = b; b = a; a = na;
        }
        for (int i = aligned; i < 64; i += 8) {
            long rotE = e * 0x100000001L, rotA = a * 0x100000001L;
            long t1 = h + ((rotE >>> 6) ^ (rotE >>> 11) ^ (rotE >>> 25))
                    + (g ^ (e & (f ^ g))) + k[i] + w[i];
            d = (d + t1) & MASK;
            h = (t1 + ((rotA >>> 2) ^ (rotA >>> 13) ^ (rotA >>> 22)) + ((a & b) | (c & (a | b)))) & MASK;

            rotE = d * 0x100000001L;
            rotA = h * 0x100000001L;
            t1 = g + ((rotE >>> 6) ^ (rotE >>> 11) ^ (rotE >>> 25))
                    + (f ^ (d & (e ^ f))) + k[i + 1] + w[i + 1];
            c = (c + t1) & MASK;
            g = (t1 + ((rotA >>> 2) ^ (rotA >>> 13) ^ (rotA >>> 22)) + ((h & a) | (b & (h | a)))) & MASK;

            rotE = c * 0x100000001L;
            rotA = g * 0x100000001L;
            t1 = f + ((rotE >>> 6) ^ (rotE >>> 11) ^ (rotE >>> 25))
                    + (e ^ (c & (d ^ e))) + k[i + 2] + w[i + 2];
            b = (b + t1) & MASK;
            f = (t1 + ((rotA >>> 2) ^ (rotA >>> 13) ^ (rotA >>> 22)) + ((g & h) | (a & (g | h)))) & MASK;

            rotE = b * 0x100000001L;
            rotA = f * 0x100000001L;
            t1 = e + ((rotE >>> 6) ^ (rotE >>> 11) ^ (rotE >>> 25))
                    + (d ^ (b & (c ^ d))) + k[i + 3] + w[i + 3];
            a = (a + t1) & MASK;
            e = (t1 + ((rotA >>> 2) ^ (rotA >>> 13) ^ (rotA >>> 22)) + ((f & g) | (h & (f | g)))) & MASK;

            rotE = a * 0x100000001L;
            rotA = e * 0x100000001L;
            t1 = d + ((rotE >>> 6) ^ (rotE >>> 11) ^ (rotE >>> 25))
                    + (c ^ (a & (b ^ c))) + k[i + 4] + w[i + 4];
            h = (h + t1) & MASK;
            d = (t1 + ((rotA >>> 2) ^ (rotA >>> 13) ^ (rotA >>> 22)) + ((e & f) | (g & (e | f)))) & MASK;

            rotE = h * 0x100000001L;
            rotA = d * 0x100000001L;
            t1 = c + ((rotE >>> 6) ^ (rotE >>> 11) ^ (rotE >>> 25))
                    + (b ^ (h & (a ^ b))) + k[i + 5] + w[i + 5];
            g = (g + t1) & MASK;
            c = (t1 + ((rotA >>> 2) ^ (rotA >>> 13) ^ (rotA >>> 22)) + ((d & e) | (f & (d | e)))) & MASK;

            rotE = g * 0x100000001L;
            rotA = c * 0x100000001L;
            t1 = b + ((rotE >>> 6) ^ (rotE >>> 11) ^ (rotE >>> 25))
                    + (a ^ (g & (h ^ a))) + k[i + 6] + w[i + 6];
            f = (f + t1) & MASK;
            b = (t1 + ((rotA >>> 2) ^ (rotA >>> 13) ^ (rotA >>> 22)) + ((c & d) | (e & (c | d)))) & MASK;

            rotE = f * 0x100000001L;
            rotA = b * 0x100000001L;
            t1 = a + ((rotE >>> 6) ^ (rotE >>> 11) ^ (rotE >>> 25))
                    + (h ^ (f & (g ^ h))) + k[i + 7] + w[i + 7];
            e = (e + t1) & MASK;
            a = (t1 + ((rotA >>> 2) ^ (rotA >>> 13) ^ (rotA >>> 22)) + ((b & c) | (d & (b | c)))) & MASK;
        }
        return new long[]{a, b, c, d, e, f, g, h};
    }

    private static long[] sha256Init(byte[] data7) {
        long[] w = new long[64];
        w[14] = ((data7[0] & 0xFFL) << 16) | ((data7[1] & 0xFFL) << 8) | (data7[2] & 0xFFL);
        w[15] = ((data7[3] & 0xFFL) << 24) | ((data7[4] & 0xFFL) << 16)
                | ((data7[5] & 0xFFL) << 8) | (data7[6] & 0xFFL);
        for (int i = 16; i < 30; i++) {
            long v = SHA256_SCHEDULE[i - 16];
            if (i - 2 >= 14) v += (i == 16) ? (sigma1(w[i - 2]) ^ SIGMA1_ADJ) : sigma1(w[i - 2]);
            if (i - 7 >= 14) v += w[i - 7];
            if (i - 15 >= 14) v += (i == 29) ? (sigma0(w[i - 15]) ^ SIGMA0_ADJ) : sigma0(w[i - 15]);
            w[i] = v & MASK;
        }
        w[30] = (sigma1(w[28]) + w[23] + sigma0(w[15]) + w[14] + SHA256_ADJUSTMENT - SHA256_ROUND[14]) & MASK;
        expandSchedule(w, 31);
        long[] working = rounds(SHA256_STATE, w, 14);
        long[] out = new long[8];
        for (int i = 0; i < 8; i++) out[i] = (SHA256_INITIAL[i] + working[i]) & MASK;
        return out;
    }

    public static byte[] sha256Digest(byte[] data) {
        int length = 57 + data.length;
        int padZeros = (55 - length) % 64;
        if (padZeros < 0) padZeros += 64;
        int tail = data.length - 7;
        byte[] padded = new byte[tail + 1 + padZeros + 8];
        System.arraycopy(data, 7, padded, 0, tail);
        padded[tail] = (byte) 0x80;
        long bits = (long) length * 8;
        for (int i = 0; i < 8; i++) padded[padded.length - 1 - i] = (byte) (bits >>> (8 * i));
        byte[] head = new byte[7];
        System.arraycopy(data, 0, head, 0, 7);
        long[] state = sha256Init(head);
        long[] w = new long[64];
        for (int off = 0; off < padded.length; off += 64) {
            for (int i = 0; i < 16; i++) {
                int p = off + i * 4;
                w[i] = ((padded[p] & 0xFFL) << 24) | ((padded[p + 1] & 0xFFL) << 16)
                        | ((padded[p + 2] & 0xFFL) << 8) | (padded[p + 3] & 0xFFL);
            }
            expandSchedule(w, 16);
            long[] working = rounds(state, w, 0);
            for (int i = 0; i < 8; i++) state[i] = (state[i] + working[i]) & MASK;
        }
        byte[] out = new byte[32];
        for (int i = 0; i < 8; i++) {
            out[i * 4] = (byte) (state[i] >>> 24);
            out[i * 4 + 1] = (byte) (state[i] >>> 16);
            out[i * 4 + 2] = (byte) (state[i] >>> 8);
            out[i * 4 + 3] = (byte) state[i];
        }
        return out;
    }

    private static long[] wordsLe4Even(byte[] data) {
        int n = data.length;
        int words = (n + 3) / 4;
        if (words % 2 != 0) words++;
        long[] out = new long[words];
        for (int i = 0; i < words; i++) {
            long v = 0;
            for (int b = 0; b < 4; b++) {
                int idx = i * 4 + b;
                if (idx < n) v |= (data[idx] & 0xFFL) << (8 * b);
            }
            out[i] = v;
        }
        return out;
    }

    private static long[] cs64Digest(byte[] data, byte[] digest) {
        long keyA = ((digest[0] & 0xFFL) | ((digest[1] & 0xFFL) << 8)
                | ((digest[2] & 0xFFL) << 16) | ((digest[3] & 0xFFL) << 24)) | 1L;
        long keyB = ((digest[4] & 0xFFL) | ((digest[5] & 0xFFL) << 8)
                | ((digest[6] & 0xFFL) << 16) | ((digest[7] & 0xFFL) << 24)) | 1L;
        long[] factors = {(keyA * CS64_FACTOR) & MASK, (keyB * CS64_FACTOR) & MASK};

        int nWords = wordsLe4Even(concat0(data)).length;
        int nTerms = CS64_COEFF.length + nWords;
        long[] terms = new long[nTerms];
        long[] offsets = new long[nTerms];
        for (int i = 0; i < CS64_COEFF.length; i++) {
            terms[i] = (CS64_COEFF[i][0] * factors[i % 2]) & MASK;
            offsets[i] = CS64_COEFF[i][1];
        }
        long[] words = wordsLe4Even(concat0(data));
        for (int i = 0; i < nWords; i++) {
            long word = words[i];
            long term = word * (i % 2 == 0 ? keyA : keyB);
            long offset = rol16(word) * (i % 2 == 0 ? 0xEF0569FBL : 0xC31713DBL);
            if (i == 0) {
                term += CS64_ADJ0 * factors[0];
                offset += CS64_ADJ1;
            }
            terms[CS64_COEFF.length + i] = term & MASK;
            offsets[CS64_COEFF.length + i] = offset & MASK;
        }

        long swapAcc = 0, swapLast = 0, state = 0, acc = 0;
        for (int i = 0; i < terms.length; i += 2) {
            long x = terms[i], y = terms[i + 1];
            long t = rol16((offsets[i] + x) & MASK);
            long q = (t * 0x76F50F34L) & MASK;
            swapAcc += (rol16(q) * 0xC3EFEA97L + q) & MASK;
            t = rol16((offsets[i + 1] + y) & MASK);
            q = (t * 0x1881CE3CL) & MASK;
            swapLast = (rol16(q) * 0x35BD1EC9L + q) & MASK;
            swapAcc = (swapAcc + swapLast) & MASK;

            state = (state * keyA + x) & MASK;
            state = (rol16(state) * 0xCF98B111L) & MASK;
            state = (rol16(state) * 0x87085B9FL) & MASK;
            state = (rol16(state) * 0x12CEB96DL) & MASK;
            state = (rol16(state) * 0x257E1D83L) & MASK;
            acc += state;
            t = (state * keyB + y) & MASK;
            t = (rol16(t) * 0xA27416F5L) & MASK;
            t = (rol16(t) * 0xD38396FFL) & MASK;
            state = (rol16((rol16(t) * 0x7C932B89L) & MASK) * 0xBFA49F69L) & MASK;
            acc = (acc + state) & MASK;
        }
        return new long[]{swapLast ^ state, swapAcc ^ acc};
    }

    private static byte[] concat0(byte[] data) {
        byte[] out = new byte[data.length + 1];
        System.arraycopy(data, 0, out, 1, data.length);
        return out;
    }

    /** Sec-MS-GEC token for a unix time in seconds: "<16 hex>-<64 hex>". */
    public static String tokenV2(long unixSeconds) {
        long ticks = unixSeconds + WIN_EPOCH;
        ticks -= ticks % 300;
        ticks *= 10000000L;
        byte[] data = (ticks + TRUSTED_CLIENT_TOKEN).getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        byte[] digest = sha256Digest(data);
        long[] cs = cs64Digest(data, digest);
        StringBuilder sb = new StringBuilder(81);
        for (long word : new long[]{cs[0], cs[1]}) {
            for (int b = 0; b < 4; b++) {
                sb.append(String.format("%02X", (word >>> (8 * b)) & 0xFF));
            }
        }
        sb.append('-');
        for (byte b : digest) sb.append(String.format("%02X", b & 0xFF));
        return sb.toString();
    }

    public static String tokenNow() {
        return tokenV2(System.currentTimeMillis() / 1000L);
    }

    public static String connectionId() {
        byte[] r = new byte[16];
        new java.security.SecureRandom().nextBytes(r);
        StringBuilder sb = new StringBuilder(32);
        for (byte b : r) sb.append(String.format("%02x", b & 0xFF));
        return sb.toString();
    }

    public static String muid() {
        byte[] r = new byte[16];
        new java.security.SecureRandom().nextBytes(r);
        StringBuilder sb = new StringBuilder(32);
        for (byte b : r) sb.append(String.format("%02X", b & 0xFF));
        return sb.toString();
    }
}
