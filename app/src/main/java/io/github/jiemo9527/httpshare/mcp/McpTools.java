package io.github.jiemo9527.httpshare.mcp;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** HttpShare 通过 /mcp 提供给任意 MCP 客户端（Claude、Codex、Gemini、Hermes…）的文件工具定义与参数校验。 */
public final class McpTools {

    public interface Handler {
        JSONObject call(JSONObject args);
    }

    public static final class Tool {
        public final String name;
        public final String title;
        public final String description;
        public final JSONObject schema;
        public final boolean readOnly;
        public final Handler handler;

        Tool(String name, String title, String description, JSONObject schema, boolean readOnly, Handler handler) {
            this.name = name;
            this.title = title;
            this.description = description;
            this.schema = schema;
            this.readOnly = readOnly;
            this.handler = handler;
        }
    }

    private McpTools() {
    }

    private static JSONObject prop(String type, String desc) {
        return Json.obj("type", type, "description", desc);
    }

    private static JSONObject schema(JSONObject props, String... required) {
        JSONArray req = new JSONArray();
        for (String r : required) {
            req.put(r);
        }
        return Json.obj("type", "object", "properties", props, "required", req, "additionalProperties", false);
    }

    private static JSONObject props(Object... kv) {
        return Json.obj(kv);
    }

    public static List<Tool> all(FileTools fs) {
        List<Tool> t = new ArrayList<>();
        t.add(new Tool("fs_list", "列目录",
                "列出共享目录中某个目录的内容（目录在前）。路径相对共享根目录，空或 / 表示根目录。",
                schema(props("path", prop("string", "相对授权根目录的目录路径，默认根目录"))), true,
                a -> fs.list(a.optString("path", ""))));
        t.add(new Tool("fs_read", "读文件",
                "读取文件内容。UTF-8 文本原样返回，二进制返回 base64。大文件按 offset/length 分段读（单次最多 256 KB），"
                        + "用返回的 next_offset 继续，直到 eof=true。",
                schema(props(
                        "path", prop("string", "文件路径（相对授权根目录）"),
                        "offset", prop("integer", "起始字节，默认 0"),
                        "length", prop("integer", "最多读取字节数，默认且最大 262144"),
                        "encoding", Json.obj("type", "string", "enum", new JSONArray().put("auto").put("text").put("base64"),
                                "description", "auto（默认）自动判断；text 强制文本；base64 强制二进制")), "path"), true,
                a -> fs.read(str(a, "path"), a.optLong("offset", 0), a.optInt("length", 0), a.optString("encoding", "auto"))));
        t.add(new Tool("fs_write", "写文件",
                "写入文件。mode=create（默认，已存在则报错）、overwrite（覆盖）、append（追加）。"
                        + "文本直接传 content；二进制传 base64 并设 encoding=base64。单次最多 8 MB，大文件请分段 append。",
                schema(props(
                        "path", prop("string", "文件路径（相对授权根目录）"),
                        "content", prop("string", "要写入的内容"),
                        "encoding", Json.obj("type", "string", "enum", new JSONArray().put("text").put("base64"),
                                "description", "content 的编码，默认 text"),
                        "mode", Json.obj("type", "string", "enum", new JSONArray().put("create").put("overwrite").put("append"),
                                "description", "默认 create"),
                        "mkdirs", prop("boolean", "父目录不存在时自动创建，默认 true")), "path", "content"), false,
                a -> fs.write(str(a, "path"), str(a, "content"), a.optString("encoding", "text"),
                        a.optString("mode", "create"), a.optBoolean("mkdirs", true))));
        t.add(new Tool("fs_mkdir", "建目录", "在授权目录内创建目录（含多级），已存在则直接返回。",
                schema(props("path", prop("string", "目录路径（相对授权根目录）")), "path"), false,
                a -> fs.mkdir(str(a, "path"))));
        t.add(new Tool("fs_find", "找文件", "按文件名通配符递归查找（* 和 ?，不区分大小写），例如 *.md、report*。",
                schema(props(
                        "pattern", prop("string", "文件名通配符"),
                        "path", prop("string", "从哪个目录开始，默认根目录"),
                        "limit", prop("integer", "最多返回多少条，默认 200")), "pattern"), true,
                a -> fs.find(str(a, "pattern"), a.optString("path", ""), a.optInt("limit", 200))));
        t.add(new Tool("fs_stat", "文件信息", "查看路径是否存在、是文件还是目录、大小和修改时间。",
                schema(props("path", prop("string", "路径（相对授权根目录）")), "path"), true,
                a -> fs.stat(str(a, "path"))));
        t.add(new Tool("fs_move", "移动/改名", "移动或重命名文件、目录。目标已存在时需 overwrite=true（只覆盖文件，不覆盖目录）。",
                schema(props(
                        "from", prop("string", "原路径"),
                        "to", prop("string", "新路径"),
                        "overwrite", prop("boolean", "目标文件已存在时是否覆盖，默认 false")), "from", "to"), false,
                a -> fs.move(str(a, "from"), str(a, "to"), a.optBoolean("overwrite", false))));
        t.add(new Tool("fs_delete", "删除",
                "删除文件或目录（不经回收站，不可恢复）。非空目录需 recursive=true。不能删除存储根目录。删除前请确认路径。",
                schema(props(
                        "path", prop("string", "要删除的路径"),
                        "recursive", prop("boolean", "删除非空目录及其全部内容，默认 false")), "path"), false,
                a -> fs.delete(str(a, "path"), a.optBoolean("recursive", false))));
        return t;
    }

    static String str(JSONObject a, String k) {
        if (!a.has(k) || a.isNull(k)) {
            throw new ToolError("缺少参数 " + k);
        }
        Object v = a.opt(k);
        if (!(v instanceof String)) {
            throw new ToolError("参数 " + k + " 需要是字符串");
        }
        return (String) v;
    }
}
