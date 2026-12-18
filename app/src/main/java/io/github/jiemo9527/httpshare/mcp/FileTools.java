package io.github.jiemo9527.httpshare.mcp;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * MCP 文件工具：只在共享根目录内操作。路径相对根目录，拒绝 ".."、NUL 和经符号链接逃出根目录。
 * 写入用同目录临时文件 + rename；删除和移动不允许作用于根目录本身。
 */
public final class FileTools {

    public static final int MAX_READ = 256 * 1024;
    public static final int MAX_WRITE = 8 * 1024 * 1024;
    static final int MAX_LIST = 1000;
    static final int MAX_FIND_VISITS = 20000;

    private final File root;
    private final Supplier<String> unavailable;
    private final BooleanSupplier canCreate;
    private final BooleanSupplier canModify;

    /** @param unavailable 返回 null 表示存储可用；否则返回给调用方看的原因（如未授权） */
    public FileTools(File root, Supplier<String> unavailable) {
        this(root, unavailable, () -> true, () -> true);
    }

    /**
     * @param canCreate 上传 / 新建：新文件、新目录、追加到不存在的文件
     * @param canModify 改名 / 删除 / 覆盖：覆盖或追加已有文件、移动、删除
     */
    public FileTools(File root, Supplier<String> unavailable, BooleanSupplier canCreate, BooleanSupplier canModify) {
        this.root = root;
        this.unavailable = unavailable;
        this.canCreate = canCreate;
        this.canModify = canModify;
    }

    private void requireCreate() {
        if (!canCreate.getAsBoolean()) {
            throw new ToolError("HttpShare 未开启「上传 / 新建」权限");
        }
    }

    private void requireModify() {
        if (!canModify.getAsBoolean()) {
            throw new ToolError("HttpShare 未开启「改名 / 删除」权限");
        }
    }

    public File root() {
        return root;
    }

    // ================================================================== 路径

    private File canonicalRoot() {
        String why = unavailable.get();
        if (why != null) {
            throw new ToolError(why);
        }
        if (!root.isDirectory() && !root.mkdirs()) {
            throw new ToolError("授权目录不存在且无法创建：" + root.getPath());
        }
        try {
            return root.toPath().toRealPath().toFile();
        } catch (IOException e) {
            throw new ToolError("授权目录不可用");
        }
    }

    /** 相对路径 → 根目录内的规范文件；越界抛 ToolError */
    File resolve(String path) {
        File base = canonicalRoot();
        String p = path == null ? "" : path;
        if (p.indexOf('\0') >= 0) {
            throw new ToolError("路径含非法字符");
        }
        File f = base;
        for (String seg : p.replace('\\', '/').split("/")) {
            if (seg.isEmpty() || seg.equals(".")) {
                continue;
            }
            if (seg.equals("..")) {
                throw new ToolError("不允许使用 .. 访问授权目录之外");
            }
            f = new File(f, seg);
        }
        File c = real(f);
        if (!c.equals(base) && !c.getPath().startsWith(base.getPath() + File.separator)) {
            throw new ToolError("路径超出授权目录");
        }
        return c;
    }

    /** 解析所有符号链接：对已存在的最近祖先取真实路径，再拼上尚不存在的部分 */
    private static File real(File f) {
        java.util.Deque<String> tail = new ArrayDeque<>();
        File cur = f.getAbsoluteFile();
        while (cur != null && !cur.exists() && !java.nio.file.Files.isSymbolicLink(cur.toPath())) {
            tail.push(cur.getName());
            cur = cur.getParentFile();
        }
        if (cur == null) {
            throw new ToolError("路径无效");
        }
        File out;
        try {
            out = cur.toPath().toRealPath().toFile();
        } catch (IOException e) {
            throw new ToolError("路径无效（可能是失效的链接）");
        }
        while (!tail.isEmpty()) {
            out = new File(out, tail.pop());
        }
        return out;
    }

    private String rel(File f) {
        File base = canonicalRoot();
        if (f.equals(base)) {
            return "/";
        }
        return "/" + f.getPath().substring(base.getPath().length() + 1).replace(File.separatorChar, '/');
    }

    // ================================================================== 工具

    public JSONObject list(String path) {
        File d = resolve(path);
        if (!d.isDirectory()) {
            throw new ToolError(d.exists() ? "不是目录：" + rel(d) : "目录不存在：" + display(path));
        }
        File[] kids = d.listFiles();
        if (kids == null) {
            throw new ToolError("无法读取目录：" + rel(d));
        }
        Arrays.sort(kids, Comparator.comparing((File f) -> !f.isDirectory())
                .thenComparing(f -> f.getName().toLowerCase(Locale.ROOT)));
        JSONArray out = new JSONArray();
        for (int i = 0; i < kids.length && i < MAX_LIST; i++) {
            File k = kids[i];
            out.put(k.isDirectory()
                    ? Json.obj("name", k.getName(), "type", "dir", "modified", k.lastModified())
                    : Json.obj("name", k.getName(), "type", "file", "size", k.length(), "modified", k.lastModified()));
        }
        return Json.obj("path", rel(d), "entries", out, "truncated", kids.length > MAX_LIST, "total", kids.length);
    }

    public JSONObject read(String path, long offset, int length, String encoding) {
        File f = resolve(path);
        if (!f.isFile()) {
            throw new ToolError(f.isDirectory() ? "这是目录，请用 fs_list：" + rel(f) : "文件不存在：" + display(path));
        }
        if (offset < 0) {
            throw new ToolError("offset 不能为负");
        }
        String enc = encoding == null ? "auto" : encoding;
        if (!enc.equals("auto") && !enc.equals("text") && !enc.equals("base64")) {
            throw new ToolError("encoding 只能是 auto、text 或 base64");
        }
        int want = Math.max(1, Math.min(length <= 0 ? MAX_READ : length, MAX_READ));
        long size = f.length();
        byte[] buf;
        try (RandomAccessFile raf = new RandomAccessFile(f, "r")) {
            long start = Math.min(offset, size);
            int n = (int) Math.min(want, size - start);
            buf = new byte[n];
            raf.seek(start);
            raf.readFully(buf);
        } catch (IOException e) {
            throw new ToolError("读取失败：" + e.getMessage());
        }
        boolean eofNow = offset + buf.length >= size;
        String text = null;
        int used = buf.length;
        if (!enc.equals("base64")) {
            for (int trim = 0; trim <= 3 && trim <= buf.length && text == null; trim++) {
                if (trim > 0 && eofNow) {
                    break;   // 文件真的在这里结束，无效字节不是被截断的
                }
                text = utf8(buf, buf.length - trim);
                if (text != null) {
                    used = buf.length - trim;
                }
            }
            if (text != null && text.indexOf('\0') >= 0) {
                text = null;
                used = buf.length;
            }
            if (text == null && enc.equals("text")) {
                throw new ToolError("不是 UTF-8 文本，请用 encoding=base64");
            }
        }
        boolean eof = offset + used >= size;
        JSONObject r = Json.obj("path", rel(f), "offset", offset, "bytes", used, "size", size, "eof", eof,
                "next_offset", offset + used);
        try {
            if (text != null) {
                r.put("encoding", "text");
                r.put("content", text);
            } else {
                r.put("encoding", "base64");
                r.put("content", Base64.getEncoder().encodeToString(buf));
            }
        } catch (org.json.JSONException e) {
            throw new IllegalStateException(e);
        }
        return r;
    }

    private static String utf8(byte[] b, int len) {
        CharsetDecoder d = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        try {
            CharBuffer cb = d.decode(ByteBuffer.wrap(b, 0, len));
            return cb.toString();
        } catch (CharacterCodingException e) {
            return null;
        }
    }

    public JSONObject write(String path, String content, String encoding, String mode, boolean mkdirs) {
        String m = mode == null ? "create" : mode;
        if (!m.equals("create") && !m.equals("overwrite") && !m.equals("append")) {
            throw new ToolError("mode 只能是 create、overwrite 或 append");
        }
        byte[] data;
        if ("base64".equals(encoding)) {
            try {
                data = Base64.getDecoder().decode(content == null ? "" : content.trim());
            } catch (IllegalArgumentException e) {
                throw new ToolError("content 不是有效的 base64");
            }
        } else if (encoding == null || "text".equals(encoding)) {
            data = (content == null ? "" : content).getBytes(StandardCharsets.UTF_8);
        } else {
            throw new ToolError("encoding 只能是 text 或 base64");
        }
        if (data.length > MAX_WRITE) {
            throw new ToolError("单次写入不能超过 " + (MAX_WRITE >> 20) + " MB，请分段 append");
        }
        File f = resolve(path);
        if (f.equals(canonicalRoot())) {
            throw new ToolError("需要文件路径");
        }
        if (f.isDirectory()) {
            throw new ToolError("目标是目录：" + rel(f));
        }
        if (m.equals("create") && f.exists()) {
            throw new ToolError("文件已存在（要覆盖请用 mode=overwrite）：" + rel(f));
        }
        if (f.exists()) {
            requireModify();
        } else {
            requireCreate();
        }
        File parent = f.getParentFile();
        if (!parent.isDirectory()) {
            if (!mkdirs) {
                throw new ToolError("父目录不存在（可设 mkdirs=true）：" + rel(parent));
            }
            if (!parent.mkdirs()) {
                throw new ToolError("无法创建目录：" + rel(parent));
            }
        }
        try {
            if (m.equals("append")) {
                try (FileOutputStream o = new FileOutputStream(f, true)) {
                    o.write(data);
                    o.getFD().sync();
                }
            } else {
                File tmp = new File(parent, "." + f.getName() + ".mcp-" + System.nanoTime() + ".tmp");
                try {
                    try (FileOutputStream o = new FileOutputStream(tmp)) {
                        o.write(data);
                        o.getFD().sync();
                    }
                    if (m.equals("create") && f.exists()) {
                        throw new ToolError("文件已存在：" + rel(f));
                    }
                    if (!tmp.renameTo(f)) {
                        if (!f.delete() || !tmp.renameTo(f)) {
                            throw new ToolError("写入失败：无法替换目标文件");
                        }
                    }
                } finally {
                    tmp.delete();
                }
            }
        } catch (IOException e) {
            throw new ToolError("写入失败：" + e.getMessage());
        }
        return Json.obj("path", rel(f), "bytes", data.length, "size", f.length(), "mode", m);
    }

    public JSONObject mkdir(String path) {
        File d = resolve(path);
        if (d.isDirectory()) {
            return Json.obj("path", rel(d), "created", false);
        }
        if (d.exists()) {
            throw new ToolError("同名文件已存在：" + rel(d));
        }
        requireCreate();
        if (!d.mkdirs()) {
            throw new ToolError("无法创建目录：" + rel(d));
        }
        return Json.obj("path", rel(d), "created", true);
    }

    public JSONObject stat(String path) {
        File f = resolve(path);
        if (!f.exists()) {
            return Json.obj("path", display(path), "exists", false);
        }
        return Json.obj("path", rel(f), "exists", true, "type", f.isDirectory() ? "dir" : "file",
                "size", f.isDirectory() ? 0 : f.length(), "modified", f.lastModified());
    }

    /** 删除文件或目录；非空目录需要 recursive=true。返回删除的条目数 */
    public JSONObject delete(String path, boolean recursive) {
        File f = resolve(path);
        if (f.equals(canonicalRoot())) {
            throw new ToolError("不能删除授权根目录");
        }
        if (!f.exists()) {
            throw new ToolError("不存在：" + display(path));
        }
        requireModify();
        String shown = rel(f);
        File[] kids = f.isDirectory() ? f.listFiles() : null;
        if (kids != null && kids.length > 0 && !recursive) {
            throw new ToolError("目录非空（要连同内容一起删除请设 recursive=true）：" + shown);
        }
        int[] n = {0};
        if (!deleteTree(f, n)) {
            throw new ToolError("部分内容无法删除（已删除 " + n[0] + " 项）：" + shown);
        }
        return Json.obj("path", shown, "deleted", n[0]);
    }

    private static boolean deleteTree(File f, int[] n) {
        boolean ok = true;
        // 不跟随符号链接进入目录：只删链接本身
        if (f.isDirectory() && !java.nio.file.Files.isSymbolicLink(f.toPath())) {
            File[] kids = f.listFiles();
            if (kids != null) {
                for (File k : kids) {
                    ok &= deleteTree(k, n);
                }
            }
        }
        if (f.delete()) {
            n[0]++;
            return ok;
        }
        return false;
    }

    /** 移动或改名（同一存储内）。目标已存在时需要 overwrite=true，且只覆盖文件 */
    public JSONObject move(String from, String to, boolean overwrite) {
        File src = resolve(from);
        File base = canonicalRoot();
        if (src.equals(base)) {
            throw new ToolError("不能移动授权根目录");
        }
        if (!src.exists()) {
            throw new ToolError("不存在：" + display(from));
        }
        requireModify();
        File dst = resolve(to);
        if (dst.equals(base)) {
            throw new ToolError("目标需要是具体路径");
        }
        if (src.isDirectory() && (dst.equals(src) || dst.getPath().startsWith(src.getPath() + File.separator))) {
            throw new ToolError("不能把目录移动到它自己里面");
        }
        if (dst.exists()) {
            if (!overwrite) {
                throw new ToolError("目标已存在（要覆盖请设 overwrite=true）：" + rel(dst));
            }
            if (dst.isDirectory()) {
                throw new ToolError("目标是已存在的目录，不会覆盖：" + rel(dst));
            }
            if (!dst.delete()) {
                throw new ToolError("无法覆盖目标：" + rel(dst));
            }
        }
        File parent = dst.getParentFile();
        if (!parent.isDirectory() && !parent.mkdirs()) {
            throw new ToolError("无法创建目录：" + rel(parent));
        }
        String shownFrom = rel(src);
        if (!src.renameTo(dst)) {
            throw new ToolError("移动失败：" + shownFrom + " → " + rel(dst));
        }
        return Json.obj("from", shownFrom, "to", rel(dst));
    }

    /** 按文件名通配（* ?，不区分大小写）递归查找 */
    public JSONObject find(String glob, String path, int limit) {
        if (glob == null || glob.isEmpty()) {
            throw new ToolError("需要 pattern，例如 *.md");
        }
        int max = Math.max(1, Math.min(limit <= 0 ? 200 : limit, 1000));
        Pattern p = Pattern.compile(globToRegex(glob), Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
        File start = resolve(path);
        if (!start.isDirectory()) {
            throw new ToolError("目录不存在：" + display(path));
        }
        List<File> hits = new ArrayList<>();
        Deque<File> todo = new ArrayDeque<>();
        todo.add(start);
        int visits = 0;
        boolean truncated = false;
        String base = canonicalRoot().getPath();
        while (!todo.isEmpty() && !truncated) {
            File d = todo.poll();
            File[] kids = d.listFiles();
            if (kids == null) {
                continue;
            }
            Arrays.sort(kids, Comparator.comparing(File::getName));
            for (File k : kids) {
                if (++visits > MAX_FIND_VISITS) {
                    truncated = true;
                    break;
                }
                if (p.matcher(k.getName()).matches()) {
                    if (hits.size() >= max) {
                        truncated = true;
                        break;
                    }
                    hits.add(k);
                }
                if (k.isDirectory()) {
                    try {
                        File c = real(k);
                        if (c.getPath().startsWith(base + File.separator)) {
                            todo.add(c);
                        }
                    } catch (ToolError ignored) {
                    }
                }
            }
        }
        hits.sort(Comparator.comparing(this::rel));
        JSONArray out = new JSONArray();
        for (File h : hits) {
            out.put(h.isDirectory() ? Json.obj("path", rel(h), "type", "dir")
                    : Json.obj("path", rel(h), "type", "file", "size", h.length()));
        }
        return Json.obj("matches", out, "truncated", truncated);
    }

    static String globToRegex(String glob) {
        StringBuilder sb = new StringBuilder();
        for (char c : glob.toCharArray()) {
            if (c == '*') {
                sb.append(".*");
            } else if (c == '?') {
                sb.append('.');
            } else {
                sb.append(Pattern.quote(String.valueOf(c)));
            }
        }
        return sb.toString();
    }

    private static String display(String path) {
        return path == null || path.isEmpty() ? "/" : path;
    }
}
