package io.github.jiemo9527.httpshare.mcp;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class FileToolsTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private File root;
    private File outside;
    private FileTools fs;

    @Before
    public void setUp() throws Exception {
        root = tmp.newFolder("Hermes");
        outside = tmp.newFolder("secret");
        Files.write(new File(outside, "pw.txt").toPath(), "top".getBytes(StandardCharsets.UTF_8));
        fs = new FileTools(root, () -> null);
    }

    private void put(String rel, String content) throws Exception {
        File f = new File(root, rel);
        f.getParentFile().mkdirs();
        Files.write(f.toPath(), content.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    public void listsDirsFirstWithSizes() throws Exception {
        put("b.txt", "hello");
        put("a/x.md", "x");
        JSONObject r = fs.list("");
        JSONArray e = r.getJSONArray("entries");
        assertEquals(2, e.length());
        assertEquals("a", e.getJSONObject(0).getString("name"));
        assertEquals("dir", e.getJSONObject(0).getString("type"));
        assertEquals("b.txt", e.getJSONObject(1).getString("name"));
        assertEquals(5, e.getJSONObject(1).getLong("size"));
        assertEquals("/", r.getString("path"));
        assertEquals("/a", fs.list("/a").getString("path"));
    }

    @Test
    public void refusesToEscapeRoot() throws Exception {
        for (String p : new String[]{"..", "../secret/pw.txt", "a/../../secret", "/../secret", "a\u0000b"}) {
            try {
                fs.read(p, 0, 100, "auto");
                fail("escaped with " + p);
            } catch (ToolError expected) {
                // ok
            }
        }
        try {
            fs.write("../secret/new.txt", "x", "text", "create", true);
            fail("wrote outside root");
        } catch (ToolError expected) {
            // ok
        }
        assertFalse(new File(outside, "new.txt").exists());
    }

    @Test
    public void refusesSymlinkOutOfRoot() throws Exception {
        File link = new File(root, "link");
        try {
            Files.createSymbolicLink(link.toPath(), outside.toPath());
        } catch (Exception e) {
            return;   // no symlink privilege on this host (Windows); covered on Linux/Android
        }
        try {
            fs.read("link/pw.txt", 0, 100, "auto");
            fail("followed symlink out of root");
        } catch (ToolError expected) {
            // ok
        }
    }

    @Test
    public void readsTextAndBinaryInChunks() throws Exception {
        put("t.txt", "你好world");
        JSONObject r = fs.read("t.txt", 0, 1000, "auto");
        assertEquals("text", r.getString("encoding"));
        assertEquals("你好world", r.getString("content"));
        assertTrue(r.getBoolean("eof"));

        // chunk boundary inside a multi-byte char is trimmed back, not turned into base64
        JSONObject part = fs.read("t.txt", 0, 4, "auto");
        assertEquals("text", part.getString("encoding"));
        assertEquals("你", part.getString("content"));
        assertEquals(3, part.getInt("bytes"));
        assertFalse(part.getBoolean("eof"));

        Files.write(new File(root, "b.bin").toPath(), new byte[]{0, 1, 2, (byte) 0xff});
        JSONObject bin = fs.read("b.bin", 0, 100, "auto");
        assertEquals("base64", bin.getString("encoding"));
        assertEquals("AAEC/w==", bin.getString("content"));
        assertEquals(4, bin.getInt("bytes"));
    }

    @Test
    public void readRejectsDirsMissingAndHugeChunks() throws Exception {
        put("d/x", "1");
        expectError(() -> fs.read("d", 0, 10, "auto"));
        expectError(() -> fs.read("nope.txt", 0, 10, "auto"));
        JSONObject r = fs.read("d/x", 0, FileTools.MAX_READ * 4, "auto");
        assertEquals(1, r.getInt("bytes"));
    }

    @Test
    public void writeModes() throws Exception {
        fs.write("notes/a.md", "v1", "text", "create", true);
        assertEquals("v1", read("notes/a.md"));
        expectError(() -> fs.write("notes/a.md", "v2", "text", "create", true));
        fs.write("notes/a.md", "v2", "text", "overwrite", true);
        assertEquals("v2", read("notes/a.md"));
        fs.write("notes/a.md", "+3", "text", "append", true);
        assertEquals("v2+3", read("notes/a.md"));
        fs.write("img.bin", Base64.getEncoder().encodeToString(new byte[]{9, 8}), "base64", "create", true);
        assertEquals(2, new File(root, "img.bin").length());
        expectError(() -> fs.write("x/y/z.txt", "1", "text", "create", false));
        expectError(() -> fs.write("notes", "1", "text", "overwrite", true));
        expectError(() -> fs.write("", "1", "text", "overwrite", true));
        expectError(() -> fs.write("q.txt", "!!", "base64", "create", true));
        expectError(() -> fs.write("q.txt", "1", "text", "delete", true));
        // no temp files left behind
        String[] left = new File(root, "notes").list();
        assertEquals(1, left.length);
    }

    @Test
    public void mkdirAndFind() throws Exception {
        fs.mkdir("p/q");
        assertTrue(new File(root, "p/q").isDirectory());
        put("p/q/report.MD", "1");
        put("p/other.txt", "2");
        put("notes.md", "3");
        JSONObject r = fs.find("*.md", "", 50);
        JSONArray m = r.getJSONArray("matches");
        assertEquals(2, m.length());
        assertEquals("/notes.md", m.getJSONObject(0).getString("path"));
        assertEquals("/p/q/report.MD", m.getJSONObject(1).getString("path"));
        assertFalse(r.getBoolean("truncated"));
        assertEquals(1, fs.find("*", "p/q", 1).getJSONArray("matches").length());
    }

    @Test
    public void unavailableStorageIsAToolError() {
        FileTools off = new FileTools(root, () -> "未授予所有文件访问权限");
        try {
            off.list("");
            fail();
        } catch (ToolError e) {
            assertEquals("未授予所有文件访问权限", e.getMessage());
        }
    }

    @Test
    public void deleteFilesAndDirs() throws Exception {
        put("d/a.txt", "1");
        put("d/sub/b.txt", "2");
        put("f.txt", "3");
        JSONObject r = fs.delete("f.txt", false);
        assertEquals(1, r.getInt("deleted"));
        assertFalse(new File(root, "f.txt").exists());
        expectError(() -> fs.delete("d", false));          // non-empty dir needs recursive
        assertEquals(4, fs.delete("d", true).getInt("deleted"));   // a.txt, sub/b.txt, sub, d
        assertFalse(new File(root, "d").exists());
        expectError(() -> fs.delete("", true));            // never the root
        expectError(() -> fs.delete("/", true));
        expectError(() -> fs.delete("nope", false));
        expectError(() -> fs.delete("../secret/pw.txt", false));
        assertTrue(new File(outside, "pw.txt").exists());
    }

    @Test
    public void moveAndRename() throws Exception {
        put("a.txt", "1");
        put("b.txt", "2");
        JSONObject r = fs.move("a.txt", "docs/a2.txt", false);
        assertEquals("/docs/a2.txt", r.getString("to"));
        assertFalse(new File(root, "a.txt").exists());
        assertEquals("1", read("docs/a2.txt"));
        expectError(() -> fs.move("b.txt", "docs/a2.txt", false));   // exists
        fs.move("b.txt", "docs/a2.txt", true);
        assertEquals("2", read("docs/a2.txt"));
        fs.move("docs", "archive", false);
        assertTrue(new File(root, "archive/a2.txt").isFile());
        expectError(() -> fs.move("archive", "archive/inner", false));   // into itself
        expectError(() -> fs.move("archive/a2.txt", "../secret/x.txt", false));
        expectError(() -> fs.move("", "x", false));
    }

    @Test
    public void statReportsTypeAndSize() throws Exception {
        put("s.txt", "12345");
        JSONObject f = fs.stat("s.txt");
        assertEquals("file", f.getString("type"));
        assertEquals(5, f.getLong("size"));
        assertTrue(f.getBoolean("exists"));
        assertFalse(fs.stat("none").getBoolean("exists"));
        assertEquals("dir", fs.stat("").getString("type"));
    }

    private String read(String rel) throws Exception {
        return new String(Files.readAllBytes(new File(root, rel).toPath()), StandardCharsets.UTF_8);
    }

    private static void expectError(Runnable r) {
        try {
            r.run();
            fail("expected ToolError");
        } catch (ToolError expected) {
            // ok
        }
    }

    @Test
    public void writePermissionsFollowShareSwitches() throws Exception {
        put("old.txt", "x");
        boolean[] create = {false};
        boolean[] modify = {false};
        FileTools ro = new FileTools(root, () -> null, () -> create[0], () -> modify[0]);
        // reads always work
        assertEquals("x", ro.read("old.txt", 0, 0, "auto").getString("content"));
        for (Runnable r : new Runnable[]{
                () -> ro.write("new.txt", "n", "text", "create", true),
                () -> ro.mkdir("d"),
                () -> ro.write("old.txt", "y", "text", "overwrite", true),
                () -> ro.write("old.txt", "y", "text", "append", true),
                () -> ro.move("old.txt", "moved.txt", false),
                () -> ro.delete("old.txt", false)}) {
            try {
                r.run();
                fail("should be refused");
            } catch (ToolError expected) {
                assertTrue(expected.getMessage(), expected.getMessage().contains("权限"));
            }
        }
        create[0] = true;
        ro.write("new.txt", "n", "text", "create", true);
        ro.mkdir("d");
        try {
            ro.write("old.txt", "y", "text", "overwrite", true);
            fail("overwrite needs modify");
        } catch (ToolError expected) {
        }
        modify[0] = true;
        ro.write("old.txt", "y", "text", "overwrite", true);
        ro.delete("new.txt", false);
        assertFalse(new File(root, "new.txt").exists());
        assertEquals("y", new String(Files.readAllBytes(new File(root, "old.txt").toPath()), StandardCharsets.UTF_8));
    }
}
