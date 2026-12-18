package io.github.jiemo9527.httpshare.server;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.ServerSocket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import io.github.jiemo9527.httpshare.mcp.FileTools;
import io.github.jiemo9527.httpshare.mcp.McpEndpoint;
import io.github.jiemo9527.httpshare.mcp.McpProtocol;
import io.github.jiemo9527.httpshare.mcp.McpTools;

/** 真实 socket 走一遍 HttpServer 的 /mcp：鉴权、读请求体、工具调用、封锁。 */
public class HttpServerMcpTest {

    private static final String KEY = "hm_0123456789abcdefghijklmnopqrstuvwxyzABCD";

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private HttpServer server;
    private int port;
    private File root;
    private volatile String key = KEY;
    private final List<String> logs = new ArrayList<>();

    @Before
    public void setUp() throws Exception {
        root = tmp.newFolder("share");
        Files.write(new File(root, "hello.txt").toPath(), "你好".getBytes(StandardCharsets.UTF_8));
        McpEndpoint ep = new McpEndpoint(new McpProtocol("httpshare", "t", "i", McpTools.all(new FileTools(root, () -> null))));
        try (ServerSocket s = new ServerSocket(0)) {
            port = s.getLocalPort();
        }
        server = new HttpServer(new HttpServer.Config() {
            @Override
            public List<HttpServer.Share> shares() {
                List<HttpServer.Share> l = new ArrayList<>();
                l.add(new HttpServer.Share("s", root.getPath(), false));
                return l;
            }

            @Override
            public boolean allowUpload() {
                return true;
            }

            @Override
            public boolean allowModify() {
                return true;
            }

            @Override
            public boolean hasPassword() {
                return true;
            }

            @Override
            public boolean checkPassword(String pw) {
                return false;
            }

            @Override
            public byte[] webPage() {
                return new byte[0];
            }

            @Override
            public byte[] showmePage() {
                return new byte[0];
            }

            @Override
            public boolean webdav() {
                return false;
            }

            @Override
            public byte[] mountBat() {
                return new byte[0];
            }

            @Override
            public byte[] caCert() {
                return null;
            }

            @Override
            public String mcpKey() {
                return key;
            }

            @Override
            public McpEndpoint mcp() {
                return ep;
            }
        }, port, null, logs::add);
        server.start();
    }

    @After
    public void tearDown() {
        server.stop();
    }

    private String[] post(String auth, String body) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL("http://127.0.0.1:" + port + "/mcp").openConnection();
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/json");
        if (auth != null) {
            c.setRequestProperty("Authorization", auth);
        }
        try (OutputStream o = c.getOutputStream()) {
            o.write(body.getBytes(StandardCharsets.UTF_8));
        }
        int code = c.getResponseCode();
        InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
        String resp = in == null ? "" : new String(in.readAllBytes(), StandardCharsets.UTF_8);
        String www = c.getHeaderField("WWW-Authenticate");
        c.disconnect();
        return new String[]{String.valueOf(code), resp, www};
    }

    @Test
    public void toolsWorkOverRealSocket() throws Exception {
        String[] r = post("Bearer " + KEY, "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":"
                + "{\"name\":\"fs_read\",\"arguments\":{\"path\":\"hello.txt\"}}}");
        assertEquals("200", r[0]);
        assertEquals("你好", new JSONObject(r[1]).getJSONObject("result").getJSONObject("structuredContent").getString("content"));
        String[] w = post("Bearer " + KEY, "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/call\",\"params\":"
                + "{\"name\":\"fs_write\",\"arguments\":{\"path\":\"sub/new.txt\",\"content\":\"abc\"}}}");
        assertEquals("200", w[0]);
        assertEquals("abc", new String(Files.readAllBytes(new File(root, "sub/new.txt").toPath()), StandardCharsets.UTF_8));
        String[] n = post("Bearer " + KEY, "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}");
        assertEquals("202", n[0]);
    }

    @Test
    public void wrongKeyIsRejectedAndLocksOut() throws Exception {
        String[] none = post(null, "{}");
        assertEquals("401", none[0]);
        assertTrue(none[2].startsWith("Bearer"));
        for (int i = 0; i < HttpServer.MAX_FAILS; i++) {
            assertEquals("401", post("Bearer wrong-key-" + i + "-xxxxxxxxxxxxxxxxxxxxxxxx", "{}")[0]);
        }
        // locked now, even with the right key
        assertEquals("429", post("Bearer " + KEY, "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}")[0]);
        server.unlockAll();
        assertEquals("200", post("Bearer " + KEY, "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}")[0]);
    }

    @Test
    public void disabledWhenNoKey() throws Exception {
        key = null;
        assertEquals("404", post("Bearer " + KEY, "{}")[0]);
    }

    @Test
    public void keepAliveAfterMcpRequest() throws Exception {
        // two calls on the same JVM connection pool must both succeed (body fully consumed)
        for (int i = 0; i < 3; i++) {
            assertEquals("200", post("Bearer " + KEY, "{\"jsonrpc\":\"2.0\",\"id\":" + i + ",\"method\":\"ping\"}")[0]);
        }
    }
}
