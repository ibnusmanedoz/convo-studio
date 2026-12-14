package com.kashmoni.convo;

import android.media.AudioFormat;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;

/**
 * Edge's MP3 clip -> 24 kHz mono float PCM, using the phone's own decoder (no ffmpeg, no
 * dependency). MediaExtractor reads the MP3 from a temp file (simplest way to give it a
 * seekable source), MediaCodec does the decode, and the output is resampled to 24 kHz by
 * MediaCodec itself when the device supports it, otherwise linearly here.
 */
public final class Mp3Decoder {

    public static final int TARGET_SR = ConvoEngine.SR;

    private Mp3Decoder() {}

    public static float[] decode(byte[] mp3) throws IOException {
        if (mp3 == null || mp3.length < 4) throw new IOException("empty MP3");
        java.io.File tmp = java.io.File.createTempFile("convo", ".mp3");
        try {
            java.io.FileOutputStream os = new java.io.FileOutputStream(tmp);
            try { os.write(mp3); } finally { os.close(); }
            return decodeFile(tmp.getAbsolutePath());
        } catch (Exception e) {
            if (e instanceof IOException) throw (IOException) e;
            throw new IOException("MP3 decode failed: " + e, e);
        } finally {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
        }
    }

    private static float[] decodeFile(String path) throws IOException {
        MediaExtractor ex = new MediaExtractor();
        MediaCodec codec = null;
        try {
            ex.setDataSource(path);
            int track = -1;
            MediaFormat fmt = null;
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat f = ex.getTrackFormat(i);
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) { track = i; fmt = f; break; }
            }
            if (track < 0 || fmt == null) throw new IOException("no audio track in MP3");
            ex.selectTrack(track);
            int srcSr = fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE) ? fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) : 24000;

            String mime = fmt.getString(MediaFormat.KEY_MIME);
            codec = MediaCodec.createDecoderByType(mime);
            codec.configure(fmt, null, null, 0);
            codec.start();

            FloatList out = new FloatList(1 << 16);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean inputDone = false, outputDone = false;
            long guard = 0;
            while (!outputDone) {
                if (++guard > 2_000_000L) throw new IOException("decode stalled");
                if (!inputDone) {
                    int inIdx = codec.dequeueInputBuffer(10_000);
                    if (inIdx >= 0) {
                        ByteBuffer inBuf = codec.getInputBuffer(inIdx);
                        int sz = ex.readSampleData(inBuf, 0);
                        if (sz < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inputDone = true;
                        } else {
                            codec.queueInputBuffer(inIdx, 0, sz, ex.getSampleTime(), 0);
                            ex.advance();
                        }
                    }
                }
                int outIdx = codec.dequeueOutputBuffer(info, 10_000);
                if (outIdx >= 0) {
                    if (info.size > 0) {
                        ByteBuffer ob = codec.getOutputBuffer(outIdx);
                        if (ob != null) {
                            ob.position(info.offset);
                            ob.limit(info.offset + info.size);
                            MediaFormat of = codec.getOutputFormat();
                            int ch = of.containsKey(MediaFormat.KEY_CHANNEL_COUNT) ? of.getInteger(MediaFormat.KEY_CHANNEL_COUNT) : 1;
                            int enc = of.containsKey(MediaFormat.KEY_PCM_ENCODING)
                                    ? of.getInteger(MediaFormat.KEY_PCM_ENCODING) : AudioFormat.ENCODING_PCM_16BIT;
                            ShortBuffer sb = ob.order(ByteOrder.nativeOrder()).asShortBuffer();
                            if (enc == AudioFormat.ENCODING_PCM_FLOAT) {
                                java.nio.FloatBuffer fb = ob.order(ByteOrder.nativeOrder()).asFloatBuffer();
                                appendFloat(fb, ch, out);
                            } else {
                                appendShort(sb, ch, out);
                            }
                        }
                    }
                    codec.releaseOutputBuffer(outIdx, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outputDone = true;
                }
            }

            float[] pcm = out.toArray();
            if (pcm.length == 0) throw new IOException("decoder produced no samples");
            if (srcSr != TARGET_SR) pcm = resample(pcm, srcSr, TARGET_SR);
            return pcm;
        } finally {
            if (codec != null) { try { codec.stop(); } catch (Exception ignore) { } try { codec.release(); } catch (Exception ignore) { } }
            try { ex.release(); } catch (Exception ignore) { }
        }
    }

    private static void appendShort(ShortBuffer sb, int ch, FloatList out) {
        int frames = sb.remaining() / ch;
        for (int i = 0; i < frames; i++) {
            float s = 0;
            for (int c = 0; c < ch; c++) s += sb.get(i * ch + c) / 32768f;
            out.add(s / ch);
        }
    }

    private static void appendFloat(java.nio.FloatBuffer fb, int ch, FloatList out) {
        int frames = fb.remaining() / ch;
        for (int i = 0; i < frames; i++) {
            float s = 0;
            for (int c = 0; c < ch; c++) s += fb.get(i * ch + c);
            out.add(s / ch);
        }
    }

    /** Linear interpolation resampler (only used if a device ignores the requested 24 kHz). */
    static float[] resample(float[] x, int from, int to) {
        if (from == to) return x;
        int n = (int) Math.round(x.length * (double) to / from);
        float[] y = new float[n];
        double step = (double) from / to;
        for (int i = 0; i < n; i++) {
            double p = i * step;
            int i0 = (int) p;
            int i1 = Math.min(i0 + 1, x.length - 1);
            float f = (float) (p - i0);
            y[i] = x[Math.min(i0, x.length - 1)] * (1 - f) + x[i1] * f;
        }
        return y;
    }

    /** Tiny growable float array (avoids boxing a whole clip through ArrayList). */
    private static final class FloatList {
        float[] a; int n;
        FloatList(int cap) { a = new float[cap]; }
        void add(float v) {
            if (n == a.length) { float[] b = new float[a.length + (a.length >> 1) + 16]; System.arraycopy(a, 0, b, 0, n); a = b; }
            a[n++] = v;
        }
        float[] toArray() { float[] r = new float[n]; System.arraycopy(a, 0, r, 0, n); return r; }
    }
}
