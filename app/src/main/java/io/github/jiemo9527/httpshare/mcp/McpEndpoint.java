package io.github.jiemo9527.httpshare.mcp;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * /mcp 端点（MCP Streamable HTTP 的无状态 JSON 模式）：鉴权与方法分派，不碰 socket，便于 JVM 测试。
 * <ul>
 *   <li>只认独立的 MCP 密钥：请求头 {@code Authorization: Bearer <key>} 或 {@code X-API-Key}；
 *       不认访问密码、网页 Cookie，也不认网址里的密钥。</li>
 *   <li>鉴权只看请求头，在读取请求体之前完成（{@link #precheck}）。</li>
 *   <li>带 Origin 头的请求（浏览器跨站、DNS rebinding）一律拒绝；MCP 客户端不带 Origin。</li>
 * </ul>
 */
public final class McpEndpoint {

    /** 单个请求体上限：fs_write 单次 8 MB 经 base64 + JSON 膨胀约 1.4 倍 */
    public static final int MAX_BODY = 12 * 1024 * 1024;
    /** 密钥最短长度，太短的一律视为未配置 */
    static final int MIN_KEY = 24;

    public interface Headers {
        /** 小写名 */
        String get(String name);
    }

    public static final class Reply {
        public final int status;
        public final String body;
        /** 额外响应头（完整的 "Name: value\r\n" 行），可为 null */
        public final String extraHeaders;

        Reply(int status, String body, String extraHeaders) {
            this.status = status;
            this.body = body;
            this.extraHeaders = extraHeaders;
        }

        static Reply json(int status, String error) {
            return new Reply(status, Json.obj("error", error).toString(), null);
        }
    }

    private final McpProtocol protocol;

    public McpEndpoint(McpProtocol protocol) {
        this.protocol = protocol;
    }

    /**
     * 只看方法与请求头。通过返回 null，否则返回应立即发出的拒绝。
     * @param key 当前 MCP 密钥；null 或空表示 MCP 未开启
     */
    public static Reply precheck(String method, Headers h, String key, long contentLength) {
        if (key == null || key.length() < MIN_KEY) {
            return Reply.json(404, "MCP 未开启");
        }
        if (!authorized(h, key)) {
            return new Reply(401, Json.obj("error", "unauthorized").toString(),
                    "WWW-Authenticate: Bearer realm=\"httpshare-mcp\"\r\n");
        }
        String origin = h.get("origin");
        if (origin != null && !origin.isEmpty()) {
            return Reply.json(403, "origin not allowed");
        }
        if (method.equals("DELETE")) {
            return null;
        }
        if (!method.equals("POST")) {
            return new Reply(405, Json.obj("error", "method").toString(), "Allow: POST, DELETE\r\n");
        }
        if (contentLength > MAX_BODY) {
            return Reply.json(413, "request too large");
        }
        return null;
    }

    /** 已通过 precheck 的请求 */
    public Reply handle(String method, Headers h, byte[] body) {
        if (method.equals("DELETE")) {
            return new Reply(200, "", null);   // 无状态：没有会话要结束
        }
        McpProtocol.Result r = protocol.handle(new String(body, StandardCharsets.UTF_8), h.get("mcp-protocol-version"));
        return new Reply(r.status, r.body == null ? "" : r.body, null);
    }

    static boolean authorized(Headers h, String key) {
        String got = null;
        String a = h.get("authorization");
        if (a != null && a.regionMatches(true, 0, "Bearer ", 0, 7)) {
            got = a.substring(7).trim();
        } else if (h.get("x-api-key") != null) {
            got = h.get("x-api-key").trim();
        }
        return got != null && MessageDigest.isEqual(got.getBytes(StandardCharsets.UTF_8),
                key.getBytes(StandardCharsets.UTF_8));
    }
}
