import com.kashmoni.convo.EdgeToken;
public class TokenCheck {
  public static void main(String[] a) {
    for (String s : a) System.out.println(s + " " + EdgeToken.tokenV2(Long.parseLong(s)));
  }
}
