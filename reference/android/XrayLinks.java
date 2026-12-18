package org.telegram.utils.proxy;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Parses VPN keys (vless://, vmess://, trojan://, ss://) and turns them into an Xray-core config
 * with a local SOCKS5 inbound. Plain Java with no Android dependencies so it can be unit-tested.
 */
public final class XrayLinks {

    private XrayLinks() {
    }

    public static final class Parsed {
        public final String protocol;
        public final String host;
        public final int port;
        public final String name;
        final Map<String, Object> outbound;

        Parsed(String protocol, String host, int port, String name, Map<String, Object> outbound) {
            this.protocol = protocol;
            this.host = host;
            this.port = port;
            this.name = name;
            this.outbound = outbound;
        }

        public String getDisplayName() {
            if (name != null && !name.trim().isEmpty()) {
                return name.trim();
            }
            return host + ":" + port;
        }
    }

    public static boolean isXrayLink(String link) {
        if (link == null) {
            return false;
        }
        String s = link.trim().toLowerCase(Locale.US);
        return s.startsWith("vless://") || s.startsWith("vmess://") || s.startsWith("trojan://") || s.startsWith("ss://")
                || s.startsWith(JSON_PREFIX);
    }

    /** Returns null instead of throwing. */
    public static Parsed tryParse(String link) {
        try {
            return parse(link);
        } catch (Exception e) {
            return null;
        }
    }

    public static String displayName(String link) {
        Parsed p = tryParse(link);
        return p != null ? p.getDisplayName() : link;
    }

    public static Parsed parse(String link) {
        if (link == null) {
            throw new IllegalArgumentException("empty key");
        }
        link = link.trim();
        String lower = link.toLowerCase(Locale.US);
        if (lower.startsWith("vless://")) {
            return parseVlessOrTrojan(link, "vless");
        } else if (lower.startsWith("trojan://")) {
            return parseVlessOrTrojan(link, "trojan");
        } else if (lower.startsWith("vmess://")) {
            return parseVmess(link);
        } else if (lower.startsWith("ss://")) {
            return parseShadowsocks(link);
        } else if (lower.startsWith(JSON_PREFIX)) {
            return parseJsonKey(link);
        }
        throw new IllegalArgumentException("unsupported key type");
    }

    // ---------------------------------------------------------------- vless / trojan

    private static Parsed parseVlessOrTrojan(String link, String protocol) {
        URI uri = URI.create(link);
        String host = stripBrackets(uri.getHost());
        int port = uri.getPort();
        String user = decode(uri.getRawUserInfo());
        if (isEmpty(host) || port <= 0 || port > 65535 || isEmpty(user)) {
            throw new IllegalArgumentException("bad " + protocol + " key");
        }
        Map<String, String> q = parseQuery(uri.getRawQuery());
        String name = decode(uri.getRawFragment());

        Map<String, Object> outbound = obj();
        outbound.put("tag", "proxy");
        outbound.put("protocol", protocol);
        Map<String, Object> settings = obj();
        if ("vless".equals(protocol)) {
            Map<String, Object> u = obj();
            u.put("id", user);
            u.put("encryption", nonEmpty(q.get("encryption"), "none"));
            String flow = q.get("flow");
            if (!isEmpty(flow)) {
                u.put("flow", flow);
            }
            Map<String, Object> server = obj();
            server.put("address", host);
            server.put("port", port);
            server.put("users", list(u));
            settings.put("vnext", list(server));
        } else {
            Map<String, Object> server = obj();
            server.put("address", host);
            server.put("port", port);
            server.put("password", user);
            settings.put("servers", list(server));
        }
        outbound.put("settings", settings);

        String defaultSecurity = "trojan".equals(protocol) ? "tls" : "none";
        String security = nonEmpty(q.get("security"), defaultSecurity).toLowerCase(Locale.US);
        if ("none".equals(security) && !isPrivateAddress(host)) {
            boolean vlessEncrypted = "vless".equals(protocol) && !"none".equals(nonEmpty(q.get("encryption"), "none"));
            if (!vlessEncrypted) {
                // Xray-core refuses plain vless/trojan to public servers; fail at import, not at connect
                throw new IllegalArgumentException(protocol + " key without TLS/REALITY is not supported");
            }
        }
        outbound.put("streamSettings", buildStream(
                nonEmpty(q.get("type"), "tcp"),
                security,
                q, host));
        return new Parsed(protocol, host, port, name, outbound);
    }

    /** Same rule as Xray-core: private, loopback and link-local IP literals and "localhost" may go without TLS. */
    static boolean isPrivateAddress(String host) {
        if (host == null) {
            return false;
        }
        String h = host.toLowerCase(Locale.US);
        if (h.endsWith(".")) {
            h = h.substring(0, h.length() - 1);
        }
        if ("localhost".equals(h) || h.endsWith(".localhost")) {
            return true;
        }
        if (!h.matches("[0-9.]+") && h.indexOf(':') < 0) {
            return false; // domain name: never resolve here
        }
        try {
            java.net.InetAddress a = java.net.InetAddress.getByName(h);
            if (a.isLoopbackAddress() || a.isLinkLocalAddress() || a.isSiteLocalAddress()) {
                return true;
            }
            byte[] b = a.getAddress();
            return b.length == 16 && (b[0] & 0xfe) == 0xfc; // fc00::/7
        } catch (Exception e) {
            return false;
        }
    }

    // ---------------------------------------------------------------- JSON keys (from JSON subscriptions)

    /** Prefix of keys taken from JSON subscriptions: xrayjson:BASE64URL({"remarks":..., "outbound":{...}}). */
    public static final String JSON_PREFIX = "xrayjson:";

    private static final String[] JSON_PROTOCOLS = {"vless", "vmess", "trojan", "shadowsocks"};

    static boolean isSupportedOutbound(Object o) {
        if (!(o instanceof Map)) {
            return false;
        }
        String protocol = str(((Map<?, ?>) o).get("protocol")).toLowerCase(Locale.US);
        for (String p : JSON_PROTOCOLS) {
            if (p.equals(protocol)) {
                return true;
            }
        }
        return false;
    }

    /** Builds a storable key from one outbound of a full Xray config. */
    static String jsonKey(String remarks, Map<String, Object> outbound) {
        Map<String, Object> m = obj();
        if (!isEmpty(remarks)) {
            m.put("remarks", remarks);
        }
        m.put("outbound", outbound);
        return JSON_PREFIX + base64UrlEncode(MiniJson.write(m).getBytes(StandardCharsets.UTF_8));
    }

    @SuppressWarnings("unchecked")
    private static Parsed parseJsonKey(String link) {
        Map<String, Object> root = MiniJson.parseObject(
                new String(base64Decode(link.trim().substring(JSON_PREFIX.length())), StandardCharsets.UTF_8));
        Object ob = root.get("outbound");
        if (!isSupportedOutbound(ob)) {
            throw new IllegalArgumentException("unsupported json outbound");
        }
        Map<String, Object> outbound = new LinkedHashMap<>((Map<String, Object>) ob);
        String protocol = str(outbound.get("protocol")).toLowerCase(Locale.US);
        Object settingsObj = outbound.get("settings");
        if (!(settingsObj instanceof Map)) {
            throw new IllegalArgumentException("json outbound without settings");
        }
        Map<String, Object> settings = (Map<String, Object>) settingsObj;
        // classic layout: settings.vnext[0] / settings.servers[0]; newer Xray also allows a flat settings object
        Map<String, Object> server = settings;
        Object listObj = settings.get("vless".equals(protocol) || "vmess".equals(protocol) ? "vnext" : "servers");
        if (listObj instanceof List && !((List<Object>) listObj).isEmpty() && ((List<Object>) listObj).get(0) instanceof Map) {
            server = (Map<String, Object>) ((List<Object>) listObj).get(0);
        }
        String host = stripBrackets(str(server.get("address")));
        int port = toInt(server.get("port"));
        if (isEmpty(host) || port <= 0 || port > 65535) {
            throw new IllegalArgumentException("bad json outbound address");
        }
        outbound.put("tag", "proxy");
        // chains to other outbounds of the original config cannot work here
        outbound.remove("proxySettings");
        Object streamObj = outbound.get("streamSettings");
        String security = "";
        if (streamObj instanceof Map) {
            Map<String, Object> stream = new LinkedHashMap<>((Map<String, Object>) streamObj);
            security = str(stream.get("security")).toLowerCase(Locale.US);
            Object sockopt = stream.get("sockopt");
            if (sockopt instanceof Map) {
                Map<String, Object> so = new LinkedHashMap<>((Map<String, Object>) sockopt);
                so.remove("dialerProxy");
                stream.put("sockopt", so);
            }
            outbound.put("streamSettings", stream);
        }
        if (("vless".equals(protocol) || "trojan".equals(protocol))
                && (security.isEmpty() || "none".equals(security)) && !isPrivateAddress(host)) {
            boolean vlessEncrypted = false;
            if ("vless".equals(protocol)) {
                Object users = server.get("users");
                Object user = users instanceof List && !((List<Object>) users).isEmpty() ? ((List<Object>) users).get(0) : server;
                String enc = user instanceof Map ? str(((Map<String, Object>) user).get("encryption")) : "";
                vlessEncrypted = !isEmpty(enc) && !"none".equals(enc);
            }
            if (!vlessEncrypted) {
                throw new IllegalArgumentException(protocol + " key without TLS/REALITY is not supported");
            }
        }
        return new Parsed(protocol, host, port, str(root.get("remarks")), outbound);
    }

    static String base64UrlEncode(byte[] data) {
        final String alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_";
        StringBuilder sb = new StringBuilder((data.length + 2) / 3 * 4);
        for (int i = 0; i < data.length; i += 3) {
            int b = (data[i] & 0xff) << 16;
            if (i + 1 < data.length) {
                b |= (data[i + 1] & 0xff) << 8;
            }
            if (i + 2 < data.length) {
                b |= data[i + 2] & 0xff;
            }
            sb.append(alphabet.charAt(b >> 18 & 63)).append(alphabet.charAt(b >> 12 & 63));
            if (i + 1 < data.length) {
                sb.append(alphabet.charAt(b >> 6 & 63));
            }
            if (i + 2 < data.length) {
                sb.append(alphabet.charAt(b & 63));
            }
        }
        return sb.toString();
    }

    // ---------------------------------------------------------------- vmess

    private static Parsed parseVmess(String link) {
        String body = link.substring("vmess://".length());
        int hash = body.indexOf('#');
        if (hash >= 0) {
            body = body.substring(0, hash);
        }
        String json = new String(base64Decode(body), StandardCharsets.UTF_8);
        Map<String, Object> v = MiniJson.parseObject(json);

        String host = str(v.get("add"));
        int port = toInt(v.get("port"));
        String id = str(v.get("id"));
        if (isEmpty(host) || port <= 0 || port > 65535 || isEmpty(id)) {
            throw new IllegalArgumentException("bad vmess key");
        }

        Map<String, String> q = new LinkedHashMap<>();
        q.put("type", str(v.get("net")));
        q.put("headerType", str(v.get("type")));
        q.put("host", str(v.get("host")));
        q.put("path", str(v.get("path")));
        q.put("sni", str(v.get("sni")));
        q.put("alpn", str(v.get("alpn")));
        q.put("fp", str(v.get("fp")));
        // in v2rayN vmess JSON "path" holds the gRPC service name
        q.put("serviceName", str(v.get("path")));
        q.put("authority", str(v.get("host")));
        q.put("mode", str(v.get("type")));

        Map<String, Object> user = obj();
        user.put("id", id);
        user.put("security", nonEmpty(str(v.get("scy")), "auto"));
        Map<String, Object> server = obj();
        server.put("address", host);
        server.put("port", port);
        server.put("users", list(user));
        Map<String, Object> settings = obj();
        settings.put("vnext", list(server));

        Map<String, Object> outbound = obj();
        outbound.put("tag", "proxy");
        outbound.put("protocol", "vmess");
        outbound.put("settings", settings);
        String tls = str(v.get("tls"));
        outbound.put("streamSettings", buildStream(
                nonEmpty(str(v.get("net")), "tcp"),
                isEmpty(tls) ? "none" : tls,
                q, host));
        return new Parsed("vmess", host, port, str(v.get("ps")), outbound);
    }

    // ---------------------------------------------------------------- shadowsocks

    private static Parsed parseShadowsocks(String link) {
        String body = link.substring("ss://".length());
        String name = null;
        int hash = body.indexOf('#');
        if (hash >= 0) {
            name = decode(body.substring(hash + 1));
            body = body.substring(0, hash);
        }
        int qm = body.indexOf('?');
        if (qm >= 0) {
            Map<String, String> q = parseQuery(body.substring(qm + 1));
            if (!isEmpty(q.get("plugin"))) {
                throw new IllegalArgumentException("ss plugins are not supported");
            }
            body = body.substring(0, qm);
        }
        if (body.endsWith("/")) {
            body = body.substring(0, body.length() - 1);
        }

        String userInfo;
        String hostPort;
        int at = body.lastIndexOf('@');
        if (at < 0) {
            // legacy: ss://BASE64(method:password@host:port)
            String decoded = new String(base64Decode(body), StandardCharsets.UTF_8);
            at = decoded.lastIndexOf('@');
            if (at < 0) {
                throw new IllegalArgumentException("bad ss key");
            }
            userInfo = decoded.substring(0, at);
            hostPort = decoded.substring(at + 1);
        } else {
            userInfo = body.substring(0, at);
            hostPort = body.substring(at + 1);
            if (userInfo.indexOf(':') < 0 && userInfo.indexOf('%') < 0) {
                userInfo = new String(base64Decode(userInfo), StandardCharsets.UTF_8);
            } else {
                userInfo = decode(userInfo);
            }
        }

        int colon = userInfo.indexOf(':');
        if (colon <= 0) {
            throw new IllegalArgumentException("bad ss key");
        }
        String method = userInfo.substring(0, colon).toLowerCase(Locale.US);
        String password = userInfo.substring(colon + 1);

        int portSep = hostPort.lastIndexOf(':');
        if (portSep <= 0) {
            throw new IllegalArgumentException("bad ss key");
        }
        String host = stripBrackets(hostPort.substring(0, portSep));
        int port;
        try {
            port = Integer.parseInt(hostPort.substring(portSep + 1));
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("bad ss port");
        }
        if (isEmpty(host) || port <= 0 || port > 65535) {
            throw new IllegalArgumentException("bad ss key");
        }

        Map<String, Object> server = obj();
        server.put("address", host);
        server.put("port", port);
        server.put("method", method);
        server.put("password", password);
        Map<String, Object> settings = obj();
        settings.put("servers", list(server));
        Map<String, Object> outbound = obj();
        outbound.put("tag", "proxy");
        outbound.put("protocol", "shadowsocks");
        outbound.put("settings", settings);
        return new Parsed("shadowsocks", host, port, name, outbound);
    }

    // ---------------------------------------------------------------- transport

    private static Map<String, Object> buildStream(String network, String security, Map<String, String> q, String serverHost) {
        network = network.toLowerCase(Locale.US);
        security = security.toLowerCase(Locale.US);
        if ("raw".equals(network)) {
            network = "tcp";
        }
        if ("splithttp".equals(network)) {
            network = "xhttp";
        }

        Map<String, Object> stream = obj();
        stream.put("network", "tcp".equals(network) ? "raw" : network);

        String hostHeader = q.get("host");
        String path = q.get("path");
        switch (network) {
            case "tcp": {
                if ("http".equalsIgnoreCase(q.get("headerType"))) {
                    Map<String, Object> request = obj();
                    request.put("path", list(nonEmpty(path, "/")));
                    if (!isEmpty(hostHeader)) {
                        Map<String, Object> headers = obj();
                        headers.put("Host", splitList(hostHeader));
                        request.put("headers", headers);
                    }
                    Map<String, Object> header = obj();
                    header.put("type", "http");
                    header.put("request", request);
                    Map<String, Object> raw = obj();
                    raw.put("header", header);
                    stream.put("rawSettings", raw);
                }
                break;
            }
            case "ws": {
                Map<String, Object> ws = obj();
                ws.put("path", nonEmpty(path, "/"));
                if (!isEmpty(hostHeader)) {
                    ws.put("host", hostHeader);
                }
                stream.put("wsSettings", ws);
                break;
            }
            case "httpupgrade": {
                Map<String, Object> hu = obj();
                hu.put("path", nonEmpty(path, "/"));
                if (!isEmpty(hostHeader)) {
                    hu.put("host", hostHeader);
                }
                stream.put("httpupgradeSettings", hu);
                break;
            }
            case "xhttp": {
                Map<String, Object> xh = obj();
                xh.put("path", nonEmpty(path, "/"));
                if (!isEmpty(hostHeader)) {
                    xh.put("host", hostHeader);
                }
                xh.put("mode", nonEmpty(q.get("mode"), "auto"));
                String extra = q.get("extra");
                if (!isEmpty(extra)) {
                    try {
                        xh.put("extra", MiniJson.parseObject(extra));
                    } catch (Exception ignore) {
                    }
                }
                stream.put("xhttpSettings", xh);
                break;
            }
            case "grpc": {
                Map<String, Object> grpc = obj();
                grpc.put("serviceName", nonEmpty(q.get("serviceName"), ""));
                if (!isEmpty(q.get("authority"))) {
                    grpc.put("authority", q.get("authority"));
                }
                grpc.put("multiMode", "multi".equalsIgnoreCase(q.get("mode")));
                stream.put("grpcSettings", grpc);
                break;
            }
            case "kcp":
            case "mkcp": {
                stream.put("network", "kcp");
                Map<String, Object> kcp = obj();
                String headerType = q.get("headerType");
                if (!isEmpty(headerType) && !"none".equalsIgnoreCase(headerType)) {
                    Map<String, Object> header = obj();
                    header.put("type", headerType);
                    kcp.put("header", header);
                }
                if (!isEmpty(q.get("seed"))) {
                    kcp.put("seed", q.get("seed"));
                }
                stream.put("kcpSettings", kcp);
                break;
            }
            default:
                throw new IllegalArgumentException("unsupported transport: " + network);
        }

        String sni = nonEmpty(q.get("sni"), nonEmpty(q.get("peer"), null));
        String fp = q.get("fp");
        if ("tls".equals(security)) {
            Map<String, Object> tls = obj();
            tls.put("serverName", nonEmpty(sni, nonEmpty(hostHeader, serverHost)));
            if (!isEmpty(fp)) {
                tls.put("fingerprint", fp);
            }
            if (!isEmpty(q.get("alpn"))) {
                tls.put("alpn", splitList(q.get("alpn")));
            }
            if ("1".equals(q.get("allowInsecure")) || "true".equalsIgnoreCase(q.get("allowInsecure"))
                    || "1".equals(q.get("insecure"))) {
                tls.put("allowInsecure", true);
            }
            stream.put("security", "tls");
            stream.put("tlsSettings", tls);
        } else if ("reality".equals(security)) {
            Map<String, Object> reality = obj();
            reality.put("serverName", nonEmpty(sni, ""));
            reality.put("fingerprint", nonEmpty(fp, "chrome"));
            String pbk = nonEmpty(q.get("pbk"), q.get("password"));
            if (isEmpty(pbk)) {
                throw new IllegalArgumentException("reality key without pbk");
            }
            reality.put("publicKey", pbk);
            reality.put("shortId", nonEmpty(q.get("sid"), ""));
            if (!isEmpty(q.get("spx"))) {
                reality.put("spiderX", q.get("spx"));
            }
            if (!isEmpty(q.get("pqv"))) {
                reality.put("mldsa65Verify", q.get("pqv"));
            }
            stream.put("security", "reality");
            stream.put("realitySettings", reality);
        } else if ("none".equals(security) || security.isEmpty()) {
            stream.put("security", "none");
        } else {
            throw new IllegalArgumentException("unsupported security: " + security);
        }
        return stream;
    }

    // ---------------------------------------------------------------- full config

    public static String buildConfig(Parsed parsed, int socksPort, String socksUser, String socksPass) {
        Map<String, Object> root = obj();

        Map<String, Object> log = obj();
        log.put("loglevel", "warning");
        root.put("log", log);

        Map<String, Object> account = obj();
        account.put("user", socksUser);
        account.put("pass", socksPass);
        Map<String, Object> inSettings = obj();
        inSettings.put("auth", "password");
        inSettings.put("accounts", list(account));
        // UDP lets "use proxy for calls" work through the key
        inSettings.put("udp", true);
        inSettings.put("ip", "127.0.0.1");
        Map<String, Object> inbound = obj();
        inbound.put("tag", "socks-in");
        inbound.put("listen", "127.0.0.1");
        inbound.put("port", socksPort);
        inbound.put("protocol", "socks");
        inbound.put("settings", inSettings);
        root.put("inbounds", list(inbound));

        Map<String, Object> direct = obj();
        direct.put("tag", "direct");
        direct.put("protocol", "freedom");
        root.put("outbounds", list(parsed.outbound, direct));
        return MiniJson.write(root);
    }

    // ---------------------------------------------------------------- helpers

    private static Map<String, Object> obj() {
        return new LinkedHashMap<>();
    }

    private static List<Object> list(Object... items) {
        List<Object> l = new ArrayList<>();
        for (Object o : items) {
            l.add(o);
        }
        return l;
    }

    private static List<Object> splitList(String value) {
        List<Object> l = new ArrayList<>();
        for (String s : value.split(",")) {
            s = s.trim();
            if (!s.isEmpty()) {
                l.add(s);
            }
        }
        return l;
    }

    static boolean isEmpty(String s) {
        return s == null || s.isEmpty();
    }

    private static String nonEmpty(String s, String fallback) {
        return isEmpty(s) ? fallback : s;
    }

    private static String str(Object o) {
        if (o == null) {
            return "";
        }
        if (o instanceof Double) {
            double d = (Double) o;
            if (d == Math.rint(d)) {
                return Long.toString((long) d);
            }
        }
        return String.valueOf(o);
    }

    private static int toInt(Object o) {
        try {
            return Integer.parseInt(str(o).trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static String stripBrackets(String host) {
        if (host != null && host.startsWith("[") && host.endsWith("]")) {
            return host.substring(1, host.length() - 1);
        }
        return host;
    }

    private static Map<String, String> parseQuery(String raw) {
        Map<String, String> q = new LinkedHashMap<>();
        if (isEmpty(raw)) {
            return q;
        }
        for (String part : raw.split("&")) {
            if (part.isEmpty()) {
                continue;
            }
            int eq = part.indexOf('=');
            String key = eq >= 0 ? part.substring(0, eq) : part;
            String value = eq >= 0 ? part.substring(eq + 1) : "";
            q.put(decode(key), decode(value));
        }
        return q;
    }

    /** Percent-decoding that, unlike URLDecoder, keeps '+' as is. */
    static String decode(String s) {
        if (s == null) {
            return null;
        }
        if (s.indexOf('%') < 0) {
            return s;
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '%' && i + 2 < s.length()) {
                int hi = Character.digit(s.charAt(i + 1), 16);
                int lo = Character.digit(s.charAt(i + 2), 16);
                if (hi >= 0 && lo >= 0) {
                    out.write((hi << 4) | lo);
                    i += 2;
                    continue;
                }
            }
            byte[] b = String.valueOf(c).getBytes(StandardCharsets.UTF_8);
            out.write(b, 0, b.length);
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    /** Lenient base64: standard or URL-safe alphabet, padding optional, whitespace ignored. */
    static byte[] base64Decode(String s) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int buffer = 0;
        int bits = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            int v;
            if (c >= 'A' && c <= 'Z') {
                v = c - 'A';
            } else if (c >= 'a' && c <= 'z') {
                v = c - 'a' + 26;
            } else if (c >= '0' && c <= '9') {
                v = c - '0' + 52;
            } else if (c == '+' || c == '-') {
                v = 62;
            } else if (c == '/' || c == '_') {
                v = 63;
            } else if (c == '=' || Character.isWhitespace(c)) {
                continue;
            } else {
                throw new IllegalArgumentException("bad base64");
            }
            buffer = (buffer << 6) | v;
            bits += 6;
            if (bits >= 8) {
                bits -= 8;
                out.write((buffer >> bits) & 0xff);
            }
        }
        return out.toByteArray();
    }

    // ---------------------------------------------------------------- tiny JSON

    static final class MiniJson {
        private final String s;
        private int pos;

        private MiniJson(String s) {
            this.s = s;
        }

        static Object parseAny(String text) {
            MiniJson p = new MiniJson(text.trim());
            return p.value();
        }

        @SuppressWarnings("unchecked")
        static Map<String, Object> parseObject(String text) {
            MiniJson p = new MiniJson(text.trim());
            Object v = p.value();
            if (!(v instanceof Map)) {
                throw new IllegalArgumentException("json object expected");
            }
            return (Map<String, Object>) v;
        }

        private void ws() {
            while (pos < s.length() && Character.isWhitespace(s.charAt(pos))) {
                pos++;
            }
        }

        private Object value() {
            ws();
            if (pos >= s.length()) {
                throw new IllegalArgumentException("unexpected end of json");
            }
            char c = s.charAt(pos);
            if (c == '{') {
                pos++;
                Map<String, Object> m = new LinkedHashMap<>();
                ws();
                if (peek('}')) {
                    pos++;
                    return m;
                }
                while (true) {
                    ws();
                    String key = string();
                    ws();
                    expect(':');
                    m.put(key, value());
                    ws();
                    if (peek(',')) {
                        pos++;
                        continue;
                    }
                    expect('}');
                    return m;
                }
            } else if (c == '[') {
                pos++;
                List<Object> l = new ArrayList<>();
                ws();
                if (peek(']')) {
                    pos++;
                    return l;
                }
                while (true) {
                    l.add(value());
                    ws();
                    if (peek(',')) {
                        pos++;
                        continue;
                    }
                    expect(']');
                    return l;
                }
            } else if (c == '"') {
                return string();
            } else if (s.startsWith("true", pos)) {
                pos += 4;
                return Boolean.TRUE;
            } else if (s.startsWith("false", pos)) {
                pos += 5;
                return Boolean.FALSE;
            } else if (s.startsWith("null", pos)) {
                pos += 4;
                return null;
            } else {
                int start = pos;
                while (pos < s.length() && "+-0123456789.eE".indexOf(s.charAt(pos)) >= 0) {
                    pos++;
                }
                if (start == pos) {
                    throw new IllegalArgumentException("bad json at " + pos);
                }
                return Double.parseDouble(s.substring(start, pos));
            }
        }

        private boolean peek(char c) {
            return pos < s.length() && s.charAt(pos) == c;
        }

        private void expect(char c) {
            if (!peek(c)) {
                throw new IllegalArgumentException("expected '" + c + "' at " + pos);
            }
            pos++;
        }

        private String string() {
            expect('"');
            StringBuilder sb = new StringBuilder();
            while (pos < s.length()) {
                char c = s.charAt(pos++);
                if (c == '"') {
                    return sb.toString();
                }
                if (c == '\\') {
                    char e = s.charAt(pos++);
                    switch (e) {
                        case 'n': sb.append('\n'); break;
                        case 't': sb.append('\t'); break;
                        case 'r': sb.append('\r'); break;
                        case 'b': sb.append('\b'); break;
                        case 'f': sb.append('\f'); break;
                        case 'u':
                            sb.append((char) Integer.parseInt(s.substring(pos, pos + 4), 16));
                            pos += 4;
                            break;
                        default: sb.append(e);
                    }
                } else {
                    sb.append(c);
                }
            }
            throw new IllegalArgumentException("unterminated json string");
        }

        static String write(Object v) {
            StringBuilder sb = new StringBuilder();
            write(sb, v);
            return sb.toString();
        }

        @SuppressWarnings("unchecked")
        private static void write(StringBuilder sb, Object v) {
            if (v == null) {
                sb.append("null");
            } else if (v instanceof Map) {
                sb.append('{');
                boolean first = true;
                for (Map.Entry<String, Object> e : ((Map<String, Object>) v).entrySet()) {
                    if (!first) {
                        sb.append(',');
                    }
                    first = false;
                    writeString(sb, e.getKey());
                    sb.append(':');
                    write(sb, e.getValue());
                }
                sb.append('}');
            } else if (v instanceof List) {
                sb.append('[');
                boolean first = true;
                for (Object o : (List<Object>) v) {
                    if (!first) {
                        sb.append(',');
                    }
                    first = false;
                    write(sb, o);
                }
                sb.append(']');
            } else if (v instanceof Boolean || v instanceof Integer || v instanceof Long) {
                sb.append(v);
            } else if (v instanceof Double) {
                double d = (Double) v;
                if (d == Math.rint(d) && Math.abs(d) < 1e15) {
                    sb.append((long) d);
                } else {
                    sb.append(d);
                }
            } else {
                writeString(sb, String.valueOf(v));
            }
        }

        private static void writeString(StringBuilder sb, String s) {
            sb.append('"');
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                switch (c) {
                    case '"': sb.append("\\\""); break;
                    case '\\': sb.append("\\\\"); break;
                    case '\n': sb.append("\\n"); break;
                    case '\r': sb.append("\\r"); break;
                    case '\t': sb.append("\\t"); break;
                    default:
                        if (c < 0x20) {
                            sb.append(String.format(Locale.US, "\\u%04x", (int) c));
                        } else {
                            sb.append(c);
                        }
                }
            }
            sb.append('"');
        }
    }
}
