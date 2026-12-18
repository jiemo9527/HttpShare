package io.github.jiemo9527.httpshare.mcp;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

public class ClientConfigsTest {

    private static final String KEY = "hm_abcdefghijklmnopqrstuvwxyz0123456789ABCDEFG";

    @Test
    public void normalizesHostname() {
        assertEquals("phone.example.com", ClientConfigs.normalizeHost(" https://Phone.Example.com/mcp/ "));
        assertEquals("", ClientConfigs.normalizeHost(null));
        assertNull(ClientConfigs.validHost("bad host"));
        assertNull(ClientConfigs.validHost("localhost"));
        assertEquals("a.b.c", ClientConfigs.validHost("a.b.c"));
    }

    @Test
    public void urlUsesPlaceholderWithoutHost() {
        assertEquals("https://p.example.com/mcp", ClientConfigs.url("p.example.com"));
        assertEquals("https://<你的域名>/mcp", ClientConfigs.url(""));
    }

    @Test
    public void claudeCode() {
        assertEquals("claude mcp add --transport http --scope user httpshare https://p.example.com/mcp"
                        + " --header \"Authorization: Bearer " + KEY + "\"",
                ClientConfigs.render(ClientConfigs.Client.CLAUDE_CODE, "p.example.com", KEY));
    }

    @Test
    public void codexKeepsKeyInEnvOnly() {
        String s = ClientConfigs.render(ClientConfigs.Client.CODEX, "p.example.com", KEY);
        assertTrue(s.contains("bearer_token_env_var = \"HTTPSHARE_MCP_KEY\""));
        assertEquals(s.indexOf(KEY), s.lastIndexOf(KEY));
    }

    @Test
    public void geminiIsValidJson() throws Exception {
        JSONObject srv = new JSONObject(ClientConfigs.render(ClientConfigs.Client.GEMINI, "p.example.com", KEY))
                .getJSONObject("mcpServers").getJSONObject("httpshare");
        assertEquals("https://p.example.com/mcp", srv.getString("httpUrl"));
        assertEquals("Bearer " + KEY, srv.getJSONObject("headers").getString("Authorization"));
    }

    @Test
    public void hermesYaml() {
        String s = ClientConfigs.render(ClientConfigs.Client.HERMES, "p.example.com", KEY);
        assertTrue(s.startsWith("mcp_servers:\n  httpshare:\n    url: https://p.example.com/mcp\n"));
        assertTrue(s.contains("      Authorization: Bearer " + KEY));
    }

    @Test
    public void keyNeverInUrl() {
        for (ClientConfigs.Client c : ClientConfigs.Client.values()) {
            String s = ClientConfigs.render(c, "p.example.com", KEY);
            assertFalse(c.name(), s.contains("mcp?"));
            assertFalse(c.name(), s.contains("/mcp/" + KEY));
        }
    }
}
