package io.github.jiemo9527.httpshare.mcp;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

import org.json.JSONObject;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class McpEndpointTest {

    private static final String KEY = "hm_0123456789abcdefghijklmnopqrstuvwxyzABCD";

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private McpEndpoint ep;

    @Before
    public void setUp() throws Exception {
        File root = tmp.newFolder("share");
        ep = new McpEndpoint(new McpProtocol("httpshare", "1", "i", McpTools.all(new FileTools(root, () -> null))));
    }

    private static McpEndpoint.Headers h(String... kv) {
        Map<String, String> m = new HashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put(kv[i], kv[i + 1]);
        }
        return m::get;
    }

    @Test
    public void disabledWithoutKey() {
        assertEquals(404, McpEndpoint.precheck("POST", h("authorization", "Bearer x"), null, 10).status);
        assertEquals(404, McpEndpoint.precheck("POST", h("authorization", "Bearer short"), "short", 10).status);
    }

    @Test
    public void requiresBearerOrApiKeyHeader() {
        McpEndpoint.Reply none = McpEndpoint.precheck("POST", h(), KEY, 10);
        assertEquals(401, none.status);
        assertTrue(none.extraHeaders.startsWith("WWW-Authenticate: Bearer"));
        assertEquals(401, McpEndpoint.precheck("POST", h("authorization", "Bearer " + KEY + "x"), KEY, 10).status);
        // the web access password's Basic auth is not accepted
        assertEquals(401, McpEndpoint.precheck("POST", h("authorization", "Basic eDpwYXNz"), KEY, 10).status);
        assertNull(McpEndpoint.precheck("POST", h("authorization", "Bearer " + KEY), KEY, 10));
        assertNull(McpEndpoint.precheck("POST", h("authorization", "bearer  " + KEY + " "), KEY, 10));
        assertNull(McpEndpoint.precheck("POST", h("x-api-key", KEY), KEY, 10));
    }

    @Test
    public void rejectsBrowserOriginAndWrongMethods() {
        assertEquals(403, McpEndpoint.precheck("POST",
                h("authorization", "Bearer " + KEY, "origin", "https://evil.example"), KEY, 10).status);
        McpEndpoint.Reply get = McpEndpoint.precheck("GET", h("authorization", "Bearer " + KEY), KEY, 0);
        assertEquals(405, get.status);
        assertTrue(get.extraHeaders.contains("POST, DELETE"));
        assertNull(McpEndpoint.precheck("DELETE", h("authorization", "Bearer " + KEY), KEY, 0));
        assertEquals(413, McpEndpoint.precheck("POST", h("authorization", "Bearer " + KEY), KEY,
                McpEndpoint.MAX_BODY + 1L).status);
    }

    @Test
    public void handlesJsonRpc() throws Exception {
        McpEndpoint.Reply r = ep.handle("POST", h(), "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}"
                .getBytes(StandardCharsets.UTF_8));
        assertEquals(200, r.status);
        assertEquals(8, new JSONObject(r.body).getJSONObject("result").getJSONArray("tools").length());
        McpEndpoint.Reply n = ep.handle("POST", h(), "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}"
                .getBytes(StandardCharsets.UTF_8));
        assertEquals(202, n.status);
        assertEquals("", n.body);
        assertEquals(400, ep.handle("POST", h("mcp-protocol-version", "1999-01-01"), "{}".getBytes(StandardCharsets.UTF_8)).status);
        assertEquals(200, ep.handle("DELETE", h(), new byte[0]).status);
    }
}
