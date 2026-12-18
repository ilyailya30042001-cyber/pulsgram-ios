import org.telegram.utils.proxy.XrayLinks;
import java.nio.file.*;
import java.util.Base64;
public class LinksTest {
  public static void main(String[] a) throws Exception {
    String vm = "{\"v\":\"2\",\"ps\":\"Мой vmess\",\"add\":\"vm.example.com\",\"port\":\"443\",\"id\":\"b831381d-6324-4d53-ad4f-8cda48b30811\",\"aid\":\"0\",\"scy\":\"auto\",\"net\":\"ws\",\"type\":\"none\",\"host\":\"vm.example.com\",\"path\":\"/ray\",\"tls\":\"tls\",\"sni\":\"vm.example.com\",\"alpn\":\"h2,http/1.1\",\"fp\":\"chrome\"}";
    String vmg = "{\"v\":\"2\",\"ps\":\"grpc\",\"add\":\"1.2.3.4\",\"port\":8443,\"id\":\"b831381d-6324-4d53-ad4f-8cda48b30811\",\"net\":\"grpc\",\"type\":\"multi\",\"path\":\"svc\",\"tls\":\"\"}";
    String[] links = {
      "vless://b831381d-6324-4d53-ad4f-8cda48b30811@nl.example.com:443?type=tcp&security=reality&pbk=Z84J2IelR9ch3k8VtlVhhs5ycBUlXA7wHBWcBrjqnAw&fp=chrome&sni=www.microsoft.com&sid=6ba85179e30d4fc2&spx=%2F&flow=xtls-rprx-vision#%D0%9D%D0%B8%D0%B4%D0%B5%D1%80%D0%BB%D0%B0%D0%BD%D0%B4%D1%8B",
      "vless://b831381d-6324-4d53-ad4f-8cda48b30811@ws.example.com:443?encryption=none&security=tls&type=ws&host=ws.example.com&path=%2Fvless%3Fed%3D2048&sni=ws.example.com#ws",
      "vless://b831381d-6324-4d53-ad4f-8cda48b30811@[2001:db8::1]:8443?type=grpc&serviceName=grpcsvc&security=tls&sni=g.example.com&mode=multi",
      "vless://b831381d-6324-4d53-ad4f-8cda48b30811@x.example.com:443?type=xhttp&path=%2Fxh&mode=packet-up&security=reality&pbk=Z84J2IelR9ch3k8VtlVhhs5ycBUlXA7wHBWcBrjqnAw&sni=x.example.com&sid=ab",
      "vless://b831381d-6324-4d53-ad4f-8cda48b30811@192.168.1.10:80?type=httpupgrade&path=%2Fup&host=hu.example.com",
      "vless://b831381d-6324-4d53-ad4f-8cda48b30811@10.0.0.5:80?type=tcp&headerType=http&host=a.com,b.com&path=%2F",
      "trojan://p%40ss+word@tr.example.com:443?sni=tr.example.com&type=ws&path=%2Ftr#trojan",
      "trojan://secret@tr2.example.com:443",
      "ss://" + Base64.getUrlEncoder().withoutPadding().encodeToString("chacha20-ietf-poly1305:pass123".getBytes()) + "@ss.example.com:8388#SS",
      "ss://2022-blake3-aes-128-gcm:yvvYpChz5%2FV8w4zOm8otrg%3D%3D@ss2.example.com:443#ss2022",
      "ss://" + Base64.getEncoder().encodeToString("aes-256-gcm:pw@1.1.1.1:1234".getBytes()) + "#legacy",
      "vmess://" + Base64.getEncoder().encodeToString(vm.getBytes("UTF-8")),
      "vmess://" + Base64.getEncoder().encodeToString(vmg.getBytes("UTF-8")),
    };
    Files.createDirectories(Paths.get("out"));
    int i = 0;
    for (String l : links) {
      XrayLinks.Parsed p = XrayLinks.parse(l);
      String cfg = XrayLinks.buildConfig(p, 10808, "u", "p\"q");
      Files.write(Paths.get("out/c" + (i++) + ".json"), cfg.getBytes("UTF-8"));
      System.out.println(p.protocol + " | " + p.getDisplayName() + " | " + cfg.length());
    }
    for (String bad : new String[]{"vless://@h:1", "ss://abc", "http://x", "vless://id@h:443?security=reality", "vless://id@h:443?type=quic", "vless://id@hu.example.com:80?type=httpupgrade&path=%2Fup", "trojan://pw@8.8.8.8:80?security=none"}) {
      System.out.println("bad -> " + (XrayLinks.tryParse(bad) == null ? "rejected" : "ACCEPTED?!"));
    }

    // subscriptions: base64 and plain bodies, unsupported protocols skipped, duplicates removed
    String plain = links[0] + "\r\n" + links[6] + "\nhysteria2://pw@h.example.com:443#hy\n\n" + links[0] + "\ntuic://x@y:1\n";
    String b64 = Base64.getEncoder().encodeToString(plain.getBytes("UTF-8"));
    for (String body : new String[]{plain, b64, b64.substring(0, 40) + "\n" + b64.substring(40)}) {
      org.telegram.utils.proxy.XraySubscription.Result r = org.telegram.utils.proxy.XraySubscription.parse(body);
      if (r.keys.size() != 2 || r.skipped != 2) throw new AssertionError("subscription parse: " + r.keys.size() + " keys, " + r.skipped + " skipped");
    }
    if (org.telegram.utils.proxy.XraySubscription.parse("<html>blocked</html>").keys.size() != 0) throw new AssertionError("html page accepted");
    for (String u : new String[]{"https://sub.example.com/abc", " https://sub.example.com/x?y=1 "})
      if (!org.telegram.utils.proxy.XraySubscription.isSubscriptionUrl(u)) throw new AssertionError("not a sub url: " + u);
    for (String u : new String[]{"https://", "https://localhost", "vless://a@b:1", "https://a.b/ c", "ftp://a.b"})
      if (org.telegram.utils.proxy.XraySubscription.isSubscriptionUrl(u)) throw new AssertionError("sub url accepted: " + u);
    // Xray JSON subscription (Marzban / Remnawave "v2ray-json"): array of full configs
    String jsonSub = "[{\"remarks\":\"\u0424\u0438\u043d\u043b\u044f\u043d\u0434\u0438\u044f\",\"outbounds\":["
      + "{\"tag\":\"proxy\",\"protocol\":\"vless\",\"settings\":{\"vnext\":[{\"address\":\"fi.example.com\",\"port\":443,\"users\":[{\"id\":\"b831381d-6324-4d53-ad4f-8cda48b30811\",\"encryption\":\"none\",\"flow\":\"xtls-rprx-vision\"}]}]},"
      + "\"streamSettings\":{\"network\":\"tcp\",\"security\":\"reality\",\"realitySettings\":{\"serverName\":\"www.microsoft.com\",\"fingerprint\":\"chrome\",\"publicKey\":\"Z84J2IelR9ch3k8VtlVhhs5ycBUlXA7wHBWcBrjqnAw\",\"shortId\":\"ab\"},\"sockopt\":{\"dialerProxy\":\"fragment\"}}},"
      + "{\"tag\":\"fragment\",\"protocol\":\"freedom\",\"settings\":{\"fragment\":{\"packets\":\"tlshello\"}}},{\"tag\":\"direct\",\"protocol\":\"freedom\"}],"
      + "\"routing\":{\"rules\":[]}},"
      + "{\"remarks\":\"DE trojan\",\"outbounds\":[{\"protocol\":\"trojan\",\"settings\":{\"servers\":[{\"address\":\"de.example.com\",\"port\":443,\"password\":\"pw\"}]},\"streamSettings\":{\"network\":\"ws\",\"security\":\"tls\",\"wsSettings\":{\"path\":\"/t\"},\"tlsSettings\":{\"serverName\":\"de.example.com\"}}}]},"
      + "{\"remarks\":\"hy2\",\"outbounds\":[{\"protocol\":\"hysteria\",\"settings\":{}}]}]";
    for (String body : new String[]{jsonSub, Base64.getEncoder().encodeToString(jsonSub.getBytes("UTF-8"))}) {
      org.telegram.utils.proxy.XraySubscription.Result r = org.telegram.utils.proxy.XraySubscription.parse(body);
      if (r.keys.size() != 2 || r.skipped != 1) throw new AssertionError("json subscription: " + r.keys.size() + " keys, " + r.skipped + " skipped");
      XrayLinks.Parsed p0 = XrayLinks.parse(r.keys.get(0));
      if (!"\u0424\u0438\u043d\u043b\u044f\u043d\u0434\u0438\u044f".equals(p0.getDisplayName()) || !"fi.example.com".equals(p0.host) || p0.port != 443)
        throw new AssertionError("json key: " + p0.getDisplayName() + " " + p0.host + ":" + p0.port);
      String cfg = XrayLinks.buildConfig(p0, 10808, "u", "p");
      if (cfg.contains("dialerProxy")) throw new AssertionError("dialerProxy left in config");
    }
    org.telegram.utils.proxy.XraySubscription.Result jr = org.telegram.utils.proxy.XraySubscription.parse(jsonSub);
    for (int k = 0; k < jr.keys.size(); k++)
      Files.write(Paths.get("out/json" + k + ".json"), XrayLinks.buildConfig(XrayLinks.parse(jr.keys.get(k)), 10808, "u", "p").getBytes("UTF-8"));
    // plain vless without TLS to a public host inside JSON is rejected like the link form
    String plainJson = "{\"outbounds\":[{\"protocol\":\"vless\",\"settings\":{\"vnext\":[{\"address\":\"x.example.com\",\"port\":80,\"users\":[{\"id\":\"b831381d-6324-4d53-ad4f-8cda48b30811\",\"encryption\":\"none\"}]}]}}]}";
    if (org.telegram.utils.proxy.XraySubscription.parse(plainJson).keys.size() != 0) throw new AssertionError("plain json vless accepted");
    // things that are not subscriptions get a hint
    String[][] hints = {{"<!DOCTYPE html><html><body>Login</body></html>", "html"}, {"happ://crypt3/AbCdEf", "happ"},
      {"proxies:\n  - name: a\n    type: vless", "clash"}, {"{\"outbounds\":[{\"type\":\"vless\",\"server\":\"a.b\",\"server_port\":443}]}", "singbox"}};
    for (String[] h : hints) {
      org.telegram.utils.proxy.XraySubscription.Result r = org.telegram.utils.proxy.XraySubscription.parse(h[0]);
      if (!r.keys.isEmpty() || !h[1].equals(r.hint)) throw new AssertionError("hint for " + h[1] + ": " + r.hint);
    }
    System.out.println("subscriptions ok");
    
  }
}
