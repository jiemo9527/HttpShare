package io.github.jiemo9527.httpshare;

/** 识别 cloudflared 输出中与固定隧道状态有关的行，并在写日志前脱敏。 */
public final class CloudflaredLog {

    public enum Event {
        CONNECTED, AUTH_FAILED, LOST, CONFIG
    }

    private CloudflaredLog() {
    }

    public static Event classify(String line) {
        if (line == null) {
            return null;
        }
        if (line.contains("Registered tunnel connection")) {
            return Event.CONNECTED;
        }
        if (line.contains("Provided Tunnel token is not valid") || line.contains("Unauthorized")) {
            return Event.AUTH_FAILED;
        }
        if (line.contains("Lost connection with the edge") || line.contains("Retrying connection")
                || line.contains("Connection terminated")) {
            return Event.LOST;
        }
        if (line.contains("Updated to new configuration")) {
            return Event.CONFIG;
        }
        return null;
    }

    /** 去掉 Token 明文并截断到 200 字符（超出加 "…" 共 203） */
    public static String redact(String line, String secret) {
        String s = line;
        if (secret != null && secret.length() >= 16) {
            s = s.replace(secret, "[token]");
        }
        return s.length() > 200 ? s.substring(0, 200) + "..." : s;
    }
}
