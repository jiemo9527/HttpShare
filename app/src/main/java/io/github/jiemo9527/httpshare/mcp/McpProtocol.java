package io.github.jiemo9527.httpshare.mcp;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * MCP（JSON-RPC 2.0，Streamable HTTP 的无状态 JSON 响应模式）。支持 initialize、ping、tools/list、tools/call，
 * 以及客户端通知。只回 application/json，不开 SSE 流，也不发服务端主动请求。
 */
public final class McpProtocol {

    public static final String LATEST = "2025-11-25";
    static final String[] SUPPORTED = {"2025-11-25", "2025-06-18", "2025-03-26", "2024-11-05"};

    public static final class Result {
        /** 200 有 JSON body；202 表示只收到通知，无 body；400 协议版本不支持 */
        public final int status;
        public final String body;

        Result(int status, String body) {
            this.status = status;
            this.body = body;
        }
    }

    private final String name;
    private final String version;
    private final String instructions;
    private final Map<String, McpTools.Tool> tools = new LinkedHashMap<>();

    public McpProtocol(String name, String version, String instructions, List<McpTools.Tool> list) {
        this.name = name;
        this.version = version;
        this.instructions = instructions;
        for (McpTools.Tool t : list) {
            tools.put(t.name, t);
        }
    }

    static boolean supported(String v) {
        for (String s : SUPPORTED) {
            if (s.equals(v)) {
                return true;
            }
        }
        return false;
    }

    /** @param protocolHeader 请求头 MCP-Protocol-Version，可为 null */
    public Result handle(String body, String protocolHeader) {
        if (protocolHeader != null && !protocolHeader.isEmpty() && !supported(protocolHeader)) {
            return new Result(400, error(null, -32600, "Unsupported MCP-Protocol-Version: " + protocolHeader).toString());
        }
        Object parsed;
        try {
            String b = body == null ? "" : body.trim();
            parsed = b.startsWith("[") ? new JSONArray(b) : new JSONObject(b);
        } catch (Exception e) {
            return new Result(200, error(null, -32700, "Parse error").toString());
        }
        if (parsed instanceof JSONArray) {
            JSONArray in = (JSONArray) parsed;
            JSONArray out = new JSONArray();
            for (int i = 0; i < in.length(); i++) {
                JSONObject m = in.optJSONObject(i);
                JSONObject r = m == null ? error(null, -32600, "Invalid Request") : one(m);
                if (r != null) {
                    out.put(r);
                }
            }
            return out.length() == 0 ? new Result(202, null) : new Result(200, out.toString());
        }
        JSONObject r = one((JSONObject) parsed);
        return r == null ? new Result(202, null) : new Result(200, r.toString());
    }

    /** 处理单条消息；通知或响应返回 null */
    private JSONObject one(JSONObject m) {
        Object id = m.opt("id");
        String method = m.optString("method", null);
        if (method == null) {
            // 客户端发来的 response（我们不发请求）或者非法消息
            if (id != null && (m.has("result") || m.has("error"))) {
                return null;
            }
            return error(id, -32600, "Invalid Request");
        }
        if (id == null || id == JSONObject.NULL) {
            return null;   // 通知：notifications/initialized、cancelled 等
        }
        JSONObject params = m.optJSONObject("params");
        if (params == null) {
            params = new JSONObject();
        }
        switch (method) {
            case "initialize":
                return ok(id, initialize(params));
            case "ping":
                return ok(id, new JSONObject());
            case "tools/list":
                return ok(id, listTools());
            case "tools/call":
                return callTool(id, params);
            case "resources/list":
                return ok(id, Json.obj("resources", new JSONArray()));
            case "prompts/list":
                return ok(id, Json.obj("prompts", new JSONArray()));
            default:
                return error(id, -32601, "Method not found: " + method);
        }
    }

    private JSONObject initialize(JSONObject params) {
        String want = params.optString("protocolVersion", LATEST);
        String v = supported(want) ? want : LATEST;
        JSONObject r = Json.obj(
                "protocolVersion", v,
                "capabilities", Json.obj("tools", Json.obj("listChanged", false)),
                "serverInfo", Json.obj("name", name, "version", version));
        if (instructions != null) {
            try {
                r.put("instructions", instructions);
            } catch (org.json.JSONException e) {
                throw new IllegalStateException(e);
            }
        }
        return r;
    }

    private JSONObject listTools() {
        JSONArray a = new JSONArray();
        for (McpTools.Tool t : tools.values()) {
            a.put(Json.obj("name", t.name, "title", t.title, "description", t.description, "inputSchema", t.schema,
                    "annotations", Json.obj("title", t.title, "readOnlyHint", t.readOnly,
                            "destructiveHint", false, "openWorldHint", false)));
        }
        return Json.obj("tools", a);
    }

    private JSONObject callTool(Object id, JSONObject params) {
        String n = params.optString("name", "");
        McpTools.Tool t = tools.get(n);
        if (t == null) {
            return error(id, -32602, "Unknown tool: " + n);
        }
        JSONObject args = params.optJSONObject("arguments");
        if (args == null) {
            args = new JSONObject();
        }
        try {
            JSONObject out = t.handler.call(args);
            return ok(id, Json.obj(
                    "content", new JSONArray().put(Json.obj("type", "text", "text", out.toString())),
                    "structuredContent", out,
                    "isError", false));
        } catch (ToolError e) {
            return ok(id, toolError(e.getMessage()));
        } catch (RuntimeException e) {
            return ok(id, toolError("内部错误：" + e.getClass().getSimpleName()));
        }
    }

    private static JSONObject toolError(String msg) {
        return Json.obj("content", new JSONArray().put(Json.obj("type", "text", "text", msg)), "isError", true);
    }

    private static JSONObject ok(Object id, JSONObject result) {
        return Json.obj("jsonrpc", "2.0", "id", id, "result", result);
    }

    private static JSONObject error(Object id, int code, String msg) {
        return Json.obj("jsonrpc", "2.0", "id", id == null ? JSONObject.NULL : id,
                "error", Json.obj("code", code, "message", msg));
    }
}
