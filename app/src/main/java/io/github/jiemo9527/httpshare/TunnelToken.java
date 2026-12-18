package io.github.jiemo9527.httpshare;

import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.regex.Pattern;

/**
 * Cloudflare 命名隧道的连接 Token（控制台「cloudflared tunnel run --token …」里那一串）。
 * 只做格式校验和脱敏展示；Token 本身仍是敏感凭证，持有者可以运行该隧道的连接器。
 */
public final class TunnelToken {

    private static final Pattern ACCOUNT = Pattern.compile("[0-9a-f]{32}");
    private static final Pattern UUID = Pattern.compile(
            "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");

    public final String raw;
    public final String accountTag;
    public final String tunnelId;

    private TunnelToken(String raw, String accountTag, String tunnelId) {
        this.raw = raw;
        this.accountTag = accountTag;
        this.tunnelId = tunnelId;
    }

    /** 接受纯 Token，或整条安装/运行命令（取其中最长的一段）；格式不对返回 null。 */
    public static TunnelToken parse(String input) {
        if (input == null) {
            return null;
        }
        String best = "";
        for (String part : input.trim().split("\\s+")) {
            if (part.length() > best.length()) {
                best = part;
            }
        }
        if (best.length() < 40 || best.length() > 4096) {
            return null;
        }
        byte[] json = decode(best);
        if (json == null) {
            return null;
        }
        try {
            JSONObject o = new JSONObject(new String(json, StandardCharsets.UTF_8));
            String a = o.optString("a", "");
            String t = o.optString("t", "");
            String s = o.optString("s", "");
            if (!ACCOUNT.matcher(a).matches() || !UUID.matcher(t).matches() || s.isEmpty()) {
                return null;
            }
            return new TunnelToken(best, a, t);
        } catch (Exception e) {
            return null;
        }
    }

    private static byte[] decode(String s) {
        try {
            return Base64.getDecoder().decode(s);
        } catch (IllegalArgumentException e) {
            try {
                return Base64.getUrlDecoder().decode(s);
            } catch (IllegalArgumentException e2) {
                return null;
            }
        }
    }

    /** 16 位十六进制指纹：用于界面核对是否同一个 Token，不可反推出 Token。 */
    public String fingerprint() {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 8; i++) {
                sb.append(String.format("%02x", d[i] & 0xFF));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    public String toString() {
        return "TunnelToken{tunnel=" + tunnelId + ", fp=" + fingerprint() + "}";
    }
}
