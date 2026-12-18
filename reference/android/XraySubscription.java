package org.telegram.utils.proxy;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * VPN subscriptions: an http(s):// link that returns a list of servers (as VPN services hand out for Happ,
 * v2rayNG, Hiddify). Understood formats:
 *  - plain text, one key per line (vless://, vmess://, trojan://, ss://)
 *  - the same text in base64
 *  - Xray JSON: one full config or an array of them (Marzban / Remnawave "v2ray-json"); the main outbound
 *    of each config is stored as an xrayjson: key
 * Servers this app cannot use (hysteria2, tuic, wireguard...) are skipped and counted. For bodies that are
 * not a subscription at all (a web page, Happ-encrypted links, Clash, sing-box) {@link Result#hint} says why.
 */
public final class XraySubscription {

    public static final String HINT_HTML = "html";
    public static final String HINT_HAPP = "happ";
    public static final String HINT_CLASH = "clash";
    public static final String HINT_SINGBOX = "singbox";

    private static final int MAX_BODY = 4 * 1024 * 1024;
    private static final int MAX_REDIRECTS = 5;
    // panels pick the response format by User-Agent; v2rayNG gets either the key list or Xray JSON, both handled
    private static final String USER_AGENT = "v2rayNG/1.10.0";

    public static final class Result {
        public final List<String> keys;
        public final int skipped;
        /** Why nothing was found, if the body is a known non-subscription format; otherwise null. */
        public final String hint;

        Result(List<String> keys, int skipped, String hint) {
            this.keys = keys;
            this.skipped = skipped;
            this.hint = hint;
        }
    }

    private XraySubscription() {
    }

    public static boolean isSubscriptionUrl(String s) {
        if (s == null) {
            return false;
        }
        s = s.trim();
        String lower = s.toLowerCase(Locale.US);
        if (!lower.startsWith("https://") && !lower.startsWith("http://")) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            if (Character.isWhitespace(s.charAt(i))) {
                return false;
            }
        }
        try {
            String host = new URL(s).getHost();
            return host != null && host.contains(".");
        } catch (Exception e) {
            return false;
        }
    }

    /** Blocking: call off the main thread. */
    public static Result fetch(String url) throws IOException {
        URL current = new URL(url.trim());
        for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
            HttpURLConnection c = (HttpURLConnection) current.openConnection();
            try {
                c.setConnectTimeout(15000);
                c.setReadTimeout(20000);
                // followed by hand: HttpURLConnection does not follow http <-> https redirects
                c.setInstanceFollowRedirects(false);
                c.setRequestProperty("User-Agent", USER_AGENT);
                c.setRequestProperty("Accept", "*/*");
                int code = c.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String location = c.getHeaderField("Location");
                    if (location == null) {
                        throw new IOException("HTTP " + code + " without Location");
                    }
                    current = new URL(current, location);
                    continue;
                }
                if (code != 200) {
                    throw new IOException("HTTP " + code);
                }
                try (InputStream in = c.getInputStream()) {
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        out.write(buf, 0, n);
                        if (out.size() > MAX_BODY) {
                            throw new IOException("subscription is too large");
                        }
                    }
                    return parse(new String(out.toByteArray(), StandardCharsets.UTF_8));
                }
            } finally {
                c.disconnect();
            }
        }
        throw new IOException("too many redirects");
    }

    public static Result parse(String body) {
        String text = body == null ? "" : body.trim();
        if (text.startsWith("﻿")) {
            text = text.substring(1).trim();
        }
        if (!text.contains("://") && !looksLikeJson(text) && !looksLikeHtml(text)) {
            try {
                String decoded = new String(XrayLinks.base64Decode(text), StandardCharsets.UTF_8).trim();
                if (decoded.contains("://") || looksLikeJson(decoded)) {
                    text = decoded;
                }
            } catch (Exception ignore) {
                // not base64 either
            }
        }
        if (looksLikeJson(text)) {
            return parseJson(text);
        }
        Set<String> keys = new LinkedHashSet<>();
        int skipped = 0;
        boolean happ = false;
        for (String line : text.split("[\\r\\n]+")) {
            line = line.trim();
            if (line.isEmpty() || !line.contains("://")) {
                continue;
            }
            if (line.toLowerCase(Locale.US).startsWith("happ://")) {
                happ = true;
            }
            if (XrayLinks.tryParse(line) != null) {
                keys.add(line);
            } else {
                skipped++;
            }
        }
        String hint = null;
        if (keys.isEmpty()) {
            if (looksLikeHtml(text)) {
                hint = HINT_HTML;
            } else if (happ || text.contains("happ://crypt")) {
                hint = HINT_HAPP;
            } else if (text.startsWith("proxies:") || text.contains("\nproxies:")) {
                hint = HINT_CLASH;
            }
        }
        return new Result(new ArrayList<>(keys), skipped, hint);
    }

    @SuppressWarnings("unchecked")
    private static Result parseJson(String text) {
        Object root;
        try {
            root = XrayLinks.MiniJson.parseAny(text);
        } catch (Exception e) {
            return new Result(new ArrayList<>(), 0, null);
        }
        List<Object> configs = new ArrayList<>();
        if (root instanceof List) {
            configs.addAll((List<Object>) root);
        } else {
            configs.add(root);
        }
        Set<String> keys = new LinkedHashSet<>();
        int skipped = 0;
        boolean singbox = false;
        for (Object cfgObj : configs) {
            if (!(cfgObj instanceof Map)) {
                continue;
            }
            Map<String, Object> cfg = (Map<String, Object>) cfgObj;
            Object outbounds = cfg.get("outbounds");
            if (!(outbounds instanceof List)) {
                continue;
            }
            Map<String, Object> main = null;
            for (Object o : (List<Object>) outbounds) {
                if (!(o instanceof Map)) {
                    continue;
                }
                Map<String, Object> ob = (Map<String, Object>) o;
                if (ob.containsKey("type") && !ob.containsKey("protocol")) {
                    singbox = true;
                }
                if (XrayLinks.isSupportedOutbound(ob) && (main == null || "proxy".equals(ob.get("tag")))) {
                    main = ob;
                }
            }
            if (main == null) {
                skipped++;
                continue;
            }
            Object remarks = cfg.get("remarks");
            String key = XrayLinks.jsonKey(remarks instanceof String ? (String) remarks : null, main);
            if (XrayLinks.tryParse(key) != null) {
                keys.add(key);
            } else {
                skipped++;
            }
        }
        String hint = keys.isEmpty() && singbox ? HINT_SINGBOX : null;
        return new Result(new ArrayList<>(keys), skipped, hint);
    }

    private static boolean looksLikeJson(String s) {
        return s.startsWith("{") || s.startsWith("[");
    }

    private static boolean looksLikeHtml(String s) {
        String head = s.length() > 512 ? s.substring(0, 512) : s;
        head = head.toLowerCase(Locale.US);
        return head.startsWith("<") && (head.contains("<html") || head.contains("<!doctype"));
    }
}
