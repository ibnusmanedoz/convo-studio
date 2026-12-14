import com.kashmoni.convo.ConvoEngine;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

/** Desktop stand-in for the phone's MediaCodec MP3 decoder (same job: MP3 bytes -> 24 kHz mono float). */
public class FfmpegDecoder implements ConvoEngine.Decoder {
    @Override public float[] decodeMp3(byte[] mp3) throws Exception {
        Process p = new ProcessBuilder("ffmpeg", "-v", "error", "-i", "pipe:0",
                "-f", "s16le", "-acodec", "pcm_s16le", "-ac", "1", "-ar", "24000", "pipe:1").start();
        Thread writer = new Thread(() -> {
            try (OutputStream os = p.getOutputStream()) { os.write(mp3); } catch (Exception ignore) { }
        });
        writer.start();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (InputStream is = p.getInputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) > 0) out.write(buf, 0, n);
        }
        writer.join();
        int rc = p.waitFor();
        byte[] raw = out.toByteArray();
        if (rc != 0 || raw.length == 0) throw new java.io.IOException("ffmpeg decode failed rc=" + rc);
        float[] pcm = new float[raw.length / 2];
        for (int i = 0; i < pcm.length; i++) {
            short s = (short) ((raw[2 * i] & 0xff) | (raw[2 * i + 1] << 8));
            pcm[i] = s / 32768f;
        }
        return pcm;
    }
}
