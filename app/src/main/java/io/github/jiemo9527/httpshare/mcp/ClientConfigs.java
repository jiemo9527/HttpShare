package io.github.jiemo9527.httpshare.mcp;

import java.util.Locale;

/**
 * 给各 MCP 客户端生成可直接粘贴的配置片段，以及服务端 instructions。
 * 密钥只放在请求头（Authorization: Bearer），从不拼进网址。
 */
public final class ClientConfigs {

    public static final String NAME = "httpshare";
    public static final String ENV = "HTTPSHARE_MCP_KEY";

    public static final String INSTRUCTIONS = "HttpShare 是用户自己手机上的文件服务。fs_* 工具读写该手机的共享目录"
            + "（路径相对共享根目录）。fs_delete 不可恢复，删除或覆盖用户文件前先确认路径。"
            + "大文件用 fs_read 的 offset/length 分段读，写入用 mode=append 分段写。";

    public enum Client {
        CLAUDE_CODE("Claude Code"),
        CLAUDE_APP("Claude 网页/手机"),
        CODEX("Codex"),
        GEMINI("Gemini CLI"),
        HERMES("Hermes");

        public final String label;

        Client(String label) {
            this.label = label;
        }
    }

    private ClientConfigs() {
    }

    /** 去掉协议、路径、空白，转小写 */
    public static String normalizeHost(String s) {
        if (s == null) {
            return "";
        }
        String h = s.trim().toLowerCase(Locale.ROOT).replaceFirst("^[a-z]+://", "");
        int slash = h.indexOf('/');
        return slash >= 0 ? h.substring(0, slash) : h;
    }

    /** 合法的公网域名返回规范形式，否则 null */
    public static String validHost(String s) {
        String h = normalizeHost(s);
        return h.matches("[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+") ? h : null;
    }

    public static String url(String host) {
        String h = normalizeHost(host);
        return "https://" + (h.isEmpty() ? "<你的域名>" : h) + "/mcp";
    }

    public static String render(Client c, String host, String key) {
        String u = url(host);
        switch (c) {
            case CLAUDE_CODE:
                return "claude mcp add --transport http --scope user " + NAME + " " + u
                        + " --header \"Authorization: Bearer " + key + "\"";
            case CLAUDE_APP:
                return "设置 → 连接器 → 添加自定义连接器\n"
                        + "名称：HttpShare\n"
                        + "远程 MCP 服务器 URL：" + u + "\n"
                        + "认证：不登录（No sign-in）\n"
                        + "请求头：authorization = Bearer " + key;
            case CODEX:
                return "# ~/.codex/config.toml\n"
                        + "[mcp_servers." + NAME + "]\n"
                        + "url = \"" + u + "\"\n"
                        + "bearer_token_env_var = \"" + ENV + "\"\n"
                        + "\n"
                        + "# 密钥放环境变量（写进 ~/.bashrc / ~/.zshrc，Windows 用系统环境变量）：\n"
                        + "export " + ENV + "=" + key;
            case GEMINI:
                return "{\n"
                        + "  \"mcpServers\": {\n"
                        + "    \"" + NAME + "\": {\n"
                        + "      \"httpUrl\": \"" + u + "\",\n"
                        + "      \"headers\": {\n"
                        + "        \"Authorization\": \"Bearer " + key + "\"\n"
                        + "      }\n"
                        + "    }\n"
                        + "  }\n"
                        + "}";
            case HERMES:
                return "mcp_servers:\n"
                        + "  " + NAME + ":\n"
                        + "    url: " + u + "\n"
                        + "    headers:\n"
                        + "      Authorization: Bearer " + key + "\n"
                        + "    timeout: 120\n";
            default:
                throw new IllegalArgumentException(c.name());
        }
    }
}
