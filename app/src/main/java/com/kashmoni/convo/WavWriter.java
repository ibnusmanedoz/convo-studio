package com.kashmoni.convo;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;

/** 16-bit PCM WAV writing / reading (mono and stereo), no dependencies. */
public final class WavWriter {

    private WavWriter() {}

    public static byte[] toWavBytes(float[] mono, int sr, int channels) {
        int frames = mono.length / channels;
        int dataLen = frames * channels * 2;
        byte[] out = new byte[44 + dataLen];
        putAscii(out, 0, "RIFF");
        putIntLE(out, 4, 36 + dataLen);
        putAscii(out, 8, "WAVE");
        putAscii(out, 12, "fmt ");
        putIntLE(out, 16, 16);
        putShortLE(out, 20, 1);                 // PCM
        putShortLE(out, 22, channels);
        putIntLE(out, 24, sr);
        putIntLE(out, 28, sr * channels * 2);   // byte rate
        putShortLE(out, 32, channels * 2);      // block align
        putShortLE(out, 34, 16);                // bits
        putAscii(out, 36, "data");
        putIntLE(out, 40, dataLen);
        int o = 44;
        for (int i = 0; i < frames * channels; i++) {
            float v = mono[i];
            if (v > 1f) v = 1f; else if (v < -1f) v = -1f;
            int s = Math.round(v * 32767f);
            out[o++] = (byte) (s & 0xff);
            out[o++] = (byte) ((s >> 8) & 0xff);
        }
        return out;
    }

    public static void writeMono(File f, float[] mono, int sr) throws IOException {
        writeBytes(f, toWavBytes(mono, sr, 1));
    }

    /** Stem A in the left channel, stem B in the right (the "stereo" file from convogen). */
    public static void writeStereo(File f, float[] a, float[] b, int sr) throws IOException {
        int n = Math.min(a.length, b.length);
        float[] lr = new float[n * 2];
        for (int i = 0; i < n; i++) { lr[2 * i] = a[i]; lr[2 * i + 1] = b[i]; }
        writeBytes(f, toWavBytes(lr, sr, 2));
    }

    public static void writeBytes(File f, byte[] data) throws IOException {
        File parent = f.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
        try (OutputStream os = new BufferedOutputStream(new FileOutputStream(f))) {
            os.write(data);
        }
    }

    /** Streams a mono 16-bit WAV to disk chunk by chunk: no full-length float[] or byte[] in memory. */
    public static final class Stream implements java.io.Closeable {
        private final File file;
        private final java.io.RandomAccessFile raf;
        private final OutputStream out;
        private final int sr;
        private long dataLen = 0;

        public Stream(File f, int sr) throws IOException {
            this.file = f;
            this.sr = sr;
            File parent = f.getParentFile();
            if (parent != null && !parent.exists()) parent.mkdirs();
            raf = new java.io.RandomAccessFile(f, "rw");
            raf.setLength(0);
            byte[] h = header(sr, 0);
            raf.write(h);
            out = new BufferedOutputStream(new java.io.FileOutputStream(raf.getFD()), 1 << 16);
        }

        /** Writes mono[off .. off+count) as 16-bit PCM; same rounding + clipping as toWavBytes. */
        public void write(float[] mono, int off, int count) throws IOException {
            byte[] b = new byte[count * 2];
            int o = 0;
            for (int i = 0; i < count; i++) {
                float v = mono[off + i];
                if (v > 1f) v = 1f; else if (v < -1f) v = -1f;
                int s = Math.round(v * 32767f);
                b[o++] = (byte) (s & 0xff);
                b[o++] = (byte) ((s >> 8) & 0xff);
            }
            out.write(b);
            dataLen += (long) count * 2;
        }

        @Override public void close() throws IOException {
            try {
                out.flush();
                long end = raf.getFilePointer();
                if (end < 44 + dataLen) end = 44 + dataLen;
                // the buffered stream may still hold bytes; patch sizes after everything is flushed
                raf.seek(4); writeInt(raf, (int) (36 + dataLen));
                raf.seek(40); writeInt(raf, (int) dataLen);
                raf.setLength(44 + dataLen);
            } finally {
                try { out.close(); } catch (IOException ignore) { }
                raf.close();
            }
        }

        private static void writeInt(java.io.RandomAccessFile r, int v) throws IOException {
            r.write(v & 0xff); r.write((v >> 8) & 0xff); r.write((v >> 16) & 0xff); r.write((v >> 24) & 0xff);
        }

        private static byte[] header(int sr, int dataLen) {
            byte[] out = new byte[44];
            putAscii(out, 0, "RIFF");
            putIntLE(out, 4, 36 + dataLen);
            putAscii(out, 8, "WAVE");
            putAscii(out, 12, "fmt ");
            putIntLE(out, 16, 16);
            putShortLE(out, 20, 1);
            putShortLE(out, 22, 1);
            putIntLE(out, 24, sr);
            putIntLE(out, 28, sr * 2);
            putShortLE(out, 32, 2);
            putShortLE(out, 34, 16);
            putAscii(out, 36, "data");
            putIntLE(out, 40, dataLen);
            return out;
        }
    }

    public static void putAscii(byte[] b, int o, String s) {
        for (int i = 0; i < s.length(); i++) b[o + i] = (byte) s.charAt(i);
    }

    public static void putIntLE(byte[] b, int o, int v) {
        b[o] = (byte) v; b[o + 1] = (byte) (v >> 8); b[o + 2] = (byte) (v >> 16); b[o + 3] = (byte) (v >> 24);
    }

    public static void putShortLE(byte[] b, int o, int v) {
        b[o] = (byte) v; b[o + 1] = (byte) (v >> 8);
    }
}
