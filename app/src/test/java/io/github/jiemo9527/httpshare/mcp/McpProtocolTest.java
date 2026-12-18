package io.github.jiemo9527.httpshare.mcp;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class McpProtocolTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private McpProtocol proto;

    @Before
    public void setUp() throws Exception {
        FileTools fs = new FileTools(tmp.newFolder("root"), () -> null);
        proto = new McpProtocol("httpshare", "0.6.0", "说明", McpTools.all(fs));
    }

    private JSONObject rpc(String json) throws Exception {
        McpProtocol.Result r = proto.handle(json, null);
        assertEquals(200, r.status);
        return new JSONObject(r.body);
    }

    @Test
    public void initializeNegotiatesVersion() throws Exception {
        JSONObject r = rpc("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{\"protocolVersion\":\"2025-06-18\","
                + "\"capabilities\":{},\"clientInfo\":{\"name\":\"t\",\"version\":\"1\"}}}");
        assertEquals(1, r.getInt("id"));
        JSONObject res = r.getJSONObject("result");
        assertEquals("2025-06-18", res.getString("protocolVersion"));
        assertTrue(res.getJSONObject("capabilities").has("tools"));
        assertEquals("httpshare", res.getJSONObject("serverInfo").getString("name"));
        assertEquals("说明", res.getString("instructions"));

        JSONObject unknown = rpc("{\"jsonrpc\":\"2.0\",\"id\":\"x\",\"method\":\"initialize\",\"params\":{\"protocolVersion\":\"1999-01-01\"}}");
        assertEquals(McpProtocol.LATEST, unknown.getJSONObject("result").getString("protocolVersion"));
        assertEquals("x", unknown.getString("id"));
    }

    @Test
    public void notificationsAreAcceptedWithoutBody() {
        McpProtocol.Result r = proto.handle("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}", null);
        assertEquals(202, r.status);
        assertNull(r.body);
    }

    @Test
    public void listsAllTools() throws Exception {
        JSONArray tools = rpc("{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\"}").getJSONObject("result").getJSONArray("tools");
        List<String> names = new ArrayList<>();
        for (int i = 0; i < tools.length(); i++) {
            JSONObject t = tools.getJSONObject(i);
            names.add(t.getString("name"));
            assertEquals("object", t.getJSONObject("inputSchema").getString("type"));
            assertFalse(t.getString("description").isEmpty());
        }
        assertEquals(List.of("fs_list", "fs_read", "fs_write", "fs_mkdir", "fs_find", "fs_stat", "fs_move", "fs_delete"), names);
    }

    @Test
    public void callsFileToolsEndToEnd() throws Exception {
        JSONObject w = rpc("{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"tools/call\",\"params\":{\"name\":\"fs_write\","
                + "\"arguments\":{\"path\":\"a.txt\",\"content\":\"hi\"}}}").getJSONObject("result");
        assertFalse(w.optBoolean("isError"));
        JSONObject r = rpc("{\"jsonrpc\":\"2.0\",\"id\":4,\"method\":\"tools/call\",\"params\":{\"name\":\"fs_read\","
                + "\"arguments\":{\"path\":\"a.txt\"}}}").getJSONObject("result");
        assertEquals("hi", r.getJSONObject("structuredContent").getString("content"));
        assertEquals("text", r.getJSONArray("content").getJSONObject(0).getString("type"));
    }

    @Test
    public void toolFailuresAreResultsNotProtocolErrors() throws Exception {
        JSONObject r = rpc("{\"jsonrpc\":\"2.0\",\"id\":5,\"method\":\"tools/call\",\"params\":{\"name\":\"fs_read\","
                + "\"arguments\":{\"path\":\"../etc/passwd\"}}}");
        assertTrue(r.getJSONObject("result").getBoolean("isError"));
    }

    @Test
    public void protocolErrors() throws Exception {
        assertEquals(-32700, rpc("{nope").getJSONObject("error").getInt("code"));
        assertEquals(-32601, rpc("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"server/discover\"}").getJSONObject("error").getInt("code"));
        assertEquals(-32602, rpc("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"rm_rf\"}}")
                .getJSONObject("error").getInt("code"));
        assertEquals(-32600, rpc("{\"jsonrpc\":\"2.0\",\"id\":1}").getJSONObject("error").getInt("code"));
        JSONObject ping = rpc("{\"jsonrpc\":\"2.0\",\"id\":11,\"method\":\"ping\"}");
        assertEquals(0, ping.getJSONObject("result").length());
    }

    @Test
    public void unsupportedProtocolHeaderIs400() {
        assertEquals(400, proto.handle("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}", "1999-01-01").status);
        assertEquals(200, proto.handle("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}", "2025-06-18").status);
    }

    @Test
    public void batchesAreHandled() throws Exception {
        McpProtocol.Result r = proto.handle("[{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"},"
                + "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}]", null);
        assertEquals(200, r.status);
        assertEquals(1, new JSONArray(r.body).length());
    }

    @Test
    public void storageFailureSurfacesAsToolError() throws Exception {
        McpProtocol p = new McpProtocol("s", "1", "i", McpTools.all(new FileTools(new File("/nonexistent"), () -> "没有权限")));
        JSONObject r = new JSONObject(p.handle("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"fs_list\"}}", null).body);
        assertTrue(r.getJSONObject("result").getBoolean("isError"));
        JSONArray tools = new JSONObject(p.handle("{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\"}", null).body)
                .getJSONObject("result").getJSONArray("tools");
        assertEquals(8, tools.length());
    }
}
