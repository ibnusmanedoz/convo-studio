import com.kashmoni.convo.*;
public class RawDebug {
  public static void main(String[] a) throws Exception {
    String connId = EdgeToken.connectionId();
    String url = "wss://speech.platform.bing.com/consumer/speech/synthesize/readaloud/edge/v1?TrustedClientToken=" + EdgeToken.TRUSTED_CLIENT_TOKEN
        + "&ConnectionId=" + connId + "&Sec-MS-GEC=" + EdgeToken.tokenNow() + "&Sec-MS-GEC-Version=" + EdgeToken.SEC_MS_GEC_VERSION;
    okhttp3.Request req = new okhttp3.Request.Builder().url(url)
      .header("Pragma","no-cache").header("Cache-Control","no-cache")
      .header("Origin","chrome-extension://jdiccldimpdaibmpdkjnbmckianbfold")
      .header("User-Agent","Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/143.0.0.0 Safari/537.36 Edg/143.0.0.0")
      .header("Accept-Language","en-US,en;q=0.9").header("Cookie","muid="+EdgeToken.muid()+";").build();
    okhttp3.OkHttpClient c = new okhttp3.OkHttpClient.Builder().pingInterval(15, java.util.concurrent.TimeUnit.SECONDS).build();
    final int[] n = {0};
    okhttp3.WebSocket ws = c.newWebSocket(req, new okhttp3.WebSocketListener() {
      public void onOpen(okhttp3.WebSocket w, okhttp3.Response r) {
        System.out.println("OPEN proto=" + r.headers());
        java.text.SimpleDateFormat fmt = new java.text.SimpleDateFormat("EEE MMM dd yyyy HH:mm:ss", java.util.Locale.US);
        fmt.setTimeZone(java.util.TimeZone.getTimeZone("GMT"));
        String ts = fmt.format(new java.util.Date()) + " GMT+0000 (Coordinated Universal Time)";
        w.send("X-Timestamp:" + ts + "\r\nContent-Type:application/json; charset=utf-8\r\nPath:speech.config\r\n\r\n"
          + "{\"context\":{\"synthesis\":{\"audio\":{\"metadataoptions\":{\"sentenceBoundaryEnabled\":\"false\",\"wordBoundaryEnabled\":\"false\"},\"outputFormat\":\"audio-24khz-48kbitrate-mono-mp3\"}}}}\r\n");
        w.send("X-RequestId:" + EdgeToken.connectionId() + "\r\nContent-Type:application/ssml+xml\r\nX-Timestamp:" + ts + "Z\r\nPath:ssml\r\n\r\n"
          + EdgeTts.ssml("Hello there, testing.", "en-US-RogerNeural", "-2%", "+0Hz"));
      }
      public void onMessage(okhttp3.WebSocket w, String t) { System.out.println("TEXT<" + t.length() + "> " + t.replace("\r\n"," | ")); if (t.contains("turn.end")) System.exit(0); }
      public void onMessage(okhttp3.WebSocket w, okio.ByteString b) { n[0]++; if (n[0] < 3) System.out.println("BIN " + b.size()); }
      public void onFailure(okhttp3.WebSocket w, Throwable t, okhttp3.Response r) { System.out.println("FAIL " + t + " " + (r!=null? r.code():"")); }
      public void onClosed(okhttp3.WebSocket w, int code, String reason) { System.out.println("CLOSED " + code + " " + reason + " bins=" + n[0]); }
      public void onClosing(okhttp3.WebSocket w, int code, String reason) { System.out.println("CLOSING " + code + " " + reason); }
    });
    Thread.sleep(25000);
    System.out.println("TIMEOUT bins=" + n[0]);
    ws.cancel();
    System.exit(0);
  }
}
