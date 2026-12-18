"""Static checks for wiring that has no Android unit-test harness."""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
MAIN = ROOT / "app/src/main"
JAVA = MAIN / "java/io/github/jiemo9527/httpshare"


def read(p):
    return Path(p).read_text(encoding="utf-8")


class StaticTest(unittest.TestCase):
    def test_about_opens_github(self):
        self.assertIn('https://github.com/jiemo9527/HttpShare', read(JAVA / "Prefs.java"))
        src = read(JAVA / "MainActivity.java")
        self.assertIn('section(page, "关于")', src)
        self.assertIn("Intent.ACTION_VIEW", src)
        self.assertIn("ActivityNotFoundException", src)

    def test_icon_alias_no_auto_hide(self):
        manifest = read(MAIN / "AndroidManifest.xml")
        self.assertRegex(manifest, r'activity-alias[^>]*\.Launcher')
        self.assertIn("MODULE_SETTINGS", manifest)
        src = read(JAVA / "MainActivity.java")
        self.assertIn("ModuleStatus.isActive()", src)
        # 0.3: icon is only hidden manually; old auto-hide is gone and restored once
        self.assertNotIn("autoHideIcon", src + read(JAVA / "Prefs.java"))
        self.assertIn("restoreIconOnce()", src)
        self.assertIn('ModuleStatus.class.getName()', read(JAVA / "XposedInit.java"))

    def test_split_permissions_and_lockout(self):
        srv = read(JAVA / "server/HttpServer.java")
        self.assertIn("allowUpload()", srv)
        self.assertIn("allowModify()", srv)
        self.assertNotIn("allowWrite", srv + read(JAVA / "Prefs.java"))
        self.assertRegex(srv, r"MAX_FAILS\s*=\s*3\b")
        self.assertRegex(srv, r"LOCK_MS\s*=\s*2L\s*\*\s*3600\s*\*\s*1000\s*;")
        self.assertRegex(read(JAVA / "ShareService.java"), r"MAX_LOG\s*=\s*3000\b")

    def test_showme_uses_polling(self):
        # Cloudflare quick tunnels buffer text/event-stream; must stay request/response
        page = read(MAIN / "assets/showme.html")
        self.assertNotIn("EventSource", page)
        self.assertIn("/api/showme?v=", page)
        self.assertNotIn('"Content-Type: text/event-stream', read(JAVA / "server/ShowMe.java") + read(JAVA / "server/HttpServer.java"))

    def test_single_share_and_password(self):
        prefs = read(JAVA / "Prefs.java")
        self.assertIn("TYPE_INTERNAL", prefs)
        self.assertIn("TYPE_SYSTEM", prefs)
        self.assertIn("migrateShares()", prefs)
        # 9-12 chars, upper/lower/digit, plaintext only via Android Keystore
        self.assertIn("9 + r.nextInt(4)", prefs)
        self.assertIn("AndroidKeyStore", prefs)
        self.assertIn("AES/GCM/NoPadding", prefs)
        main = read(JAVA / "MainActivity.java")
        self.assertNotIn("editShare", main)
        self.assertIn("IS_SENSITIVE", main)

    def test_zip_and_webdav(self):
        srv = read(JAVA / "server/HttpServer.java")
        self.assertIn('case "/api/zip":', srv)
        self.assertIn("e.special || (e.link && (!rootShare || e.dir))", srv)
        # WebDAV must only accept Basic auth (never the web cookie) -> no CSRF via cookies
        dav = srv[srv.index("private boolean dav(Req r"):srv.index("private static String hrefOf")]
        self.assertIn("basicAuth(r)", dav)
        self.assertNotIn("authed(r)", dav)
        self.assertIn("requireModify()", dav)
        self.assertIn("requireUpload()", dav)
        self.assertIn("SIG_END64", read(JAVA / "server/Zip.java"))
        web = read(MAIN / "assets/web.html")
        self.assertIn("/api/zip?p=", web)

    def test_windows_mount_script(self):
        srv = read(JAVA / "server/HttpServer.java")
        self.assertIn('case "/api/mount.bat":', srv)
        # Host header goes into the script: must be validated
        self.assertIn("SAFE_HOST.matcher(host).matches()", srv)
        raw = (MAIN / "assets/mount.bat").read_bytes()
        marker = raw.rindex(b"##PS-BEGIN")
        # cmd.exe mis-parses multi-byte lines: the batch part must be pure ASCII
        self.assertTrue(all(b < 128 for b in raw[:marker]))
        self.assertIn(b"LastIndexOf", raw[:marker])
        bat = raw.decode("utf-8")
        for ph in ("{URL}", "{NEED_BASIC}", "{UNC}", "{PERSIST}", "{NOTE}"):
            self.assertIn(ph, bat)
        self.assertIn("Read-Host", bat)              # password typed at runtime, never embedded
        self.assertIn("TrustFailure", bat)           # untrusted HTTPS explained, not a wrong password
        # LAN HTTPS: CA is installed only after its thumbprint matches the one baked into the script
        self.assertIn("{CA_THUMB}", bat)
        self.assertIn("$ca.Thumbprint -ne $CaThumb", bat)
        self.assertIn("-Verb RunAs", bat)
        # repeated wrong password from auto-retrying clients counts once
        self.assertIn("f[2] == digest", srv)

    def test_tls_name_constrained_ca(self):
        tls = read(JAVA / "server/Tls.java")
        # CA must carry critical Name Constraints limited to private ranges
        self.assertIn("ext(new int[]{2, 5, 29, 30}, true, nameConstraints())", tls)
        self.assertIn("{192, 168, 0, 0, 16}", tls)
        self.assertIn("ext(new int[]{2, 5, 29, 17}, true", tls)   # SAN critical, empty subject
        svc = read(JAVA / "ShareService.java")
        self.assertIn("Tls.context(getFilesDir(), allAddresses())", svc)
        self.assertIn('sp.getBoolean("https", true)', read(JAVA / "Prefs.java"))

    def test_log_persisted(self):
        svc = read(JAVA / "ShareService.java")
        self.assertIn('"log.txt"', svc)
        self.assertRegex(svc, r"MAX_LOG\s*=\s*3000\b")
        # only the explicit clear button empties the log
        main = read(JAVA / "MainActivity.java")
        self.assertEqual(main.count("ShareService.clearLogs()"), 1)
        self.assertEqual(svc.count("LOG.clear()"), 1)

    def test_xposed_entry(self):
        self.assertEqual(read(MAIN / "assets/xposed_init").strip(),
                         "io.github.jiemo9527.httpshare.XposedInit")

    def test_root_paths_are_quoted(self):
        src = read(JAVA / "server/RootBackend.java")
        # every su command that takes a path must go through q()
        for m in re.finditer(r'"(?:exec )?(?:cat|tail -c \+[^"]*|mkdir -p|rm -rf --|rm -f|stat -L -c " \+ FMT \+ ")\s*"\s*\+\s*(\w+)', src):
            self.assertTrue(m.group(1) == "q", m.group(0))

    def test_mutations_require_header(self):
        src = read(JAVA / "server/HttpServer.java")
        self.assertIn('"1".equals(r.h("x-hs"))', src)
        self.assertIn("SameSite=Strict", src)
        self.assertIn("Content-Security-Policy: sandbox", src)

    def test_ftp_closes_all_state_and_rechecks_rename_permission(self):
        """Stopping FTP must release transfer resources; RNTO is a separate mutation."""
        ftp = read(JAVA / "server/FtpServer.java")
        self.assertIn("private final Set<Session> sessions", ftp)
        self.assertIn("private final Set<ServerSocket> pasvListeners", ftp)
        self.assertIn("private final Set<Socket> dataSockets", ftp)
        self.assertIn("s.shutdownInput()", ftp)
        self.assertIn("s.shutdownOutput()", ftp)
        self.assertIn("for (Session s : sessions)", ftp)
        rnto = ftp[ftp.index('case "RNTO":'):ftp.index('case "STAT":')]
        self.assertIn("!c.allowModify()", rnto)
        self.assertIn("from.fs.stat(from.abs) == null", rnto)

    def test_ftp_is_plaintext_lan_only_and_has_no_certificate_dependency(self):
        ftp = read(JAVA / "server/FtpServer.java")
        service = read(JAVA / "ShareService.java")
        main = read(JAVA / "MainActivity.java")
        self.assertIn('"AUTH"', ftp)
        self.assertIn('不支持 TLS', ftp)
        self.assertNotIn("SSLContext", ftp)
        self.assertNotIn("SSLSocket", ftp)
        self.assertNotIn("protP", ftp)
        ftp_start = service[service.index("if (prefs.ftp())"):service.index("final io.github.jiemo9527.httpshare.server.FtpServer fs")]
        self.assertNotIn("Tls.context", ftp_start)
        # FTP stays LAN-only and CF only forwards the independent HTTP service.
        allowed = service[service.index("private static boolean ftpAllowed"):service.index("private static List<String> allAddresses")]
        self.assertNotIn("Remote.publicV4 != null", allowed)
        self.assertIn("不支持 CF 隧道", main)
        self.assertIn("密码和文件内容均未加密", main)

    def test_ftp_mode_has_plain_ftp_labels_and_is_mutually_exclusive_with_dav(self):
        prefs = read(JAVA / "Prefs.java")
        main = read(JAVA / "MainActivity.java")
        service = read(JAVA / "ShareService.java")
        self.assertIn('FILE_FTP = "ftp"', prefs)
        self.assertIn('String[] fsName = {"关闭", "WebDAV", "FTP"}', main)
        self.assertNotIn("FTPS", main + prefs + service)
        self.assertIn("prefs.ftp()", service)

    def test_dav_mount_guidance_uses_machine_certificate_store(self):
        bat = read(MAIN / "assets/mount.bat")
        web = read(MAIN / "assets/web.html")
        self.assertIn("certlm.msc", bat)
        self.assertNotIn("certmgr.msc", bat)
        self.assertNotIn("关闭 HTTPS（局域网用 HTTP）", web)

    def test_ftps_mode_hides_dav_mount_script_before_login(self):
        srv = read(JAVA / "server/HttpServer.java")
        marker = 'if (path.equals("/api/mount.bat") && !config.webdav())'
        self.assertIn(marker, srv)
        self.assertLess(srv.index(marker), srv.index("if (!authed(r))"))


    def test_named_tunnel_token_never_on_command_line(self):
        remote = read(JAVA / "Remote.java")
        named = remote[remote.index("private boolean runNamed()"):remote.index("private static void writePrivate")]
        self.assertIn('"--token-file"', named)
        self.assertNotIn('"--token"', named)
        self.assertIn('remove("TUNNEL_TOKEN")', named)
        self.assertIn("tokenFile.delete()", named)
        self.assertIn("CloudflaredLog.redact(", named)
        # bad token stops retrying instead of hammering Cloudflare
        self.assertIn("catch (AuthFailed e)", remote)
        prefs = read(JAVA / "Prefs.java")
        self.assertIn('"tunnel_token_enc"', prefs)
        self.assertNotIn('putString("tunnel_token"', prefs)

    def test_mcp_uses_own_key_before_body_and_no_root(self):
        srv = read(JAVA / "server/HttpServer.java")
        mcp = srv[srv.index("private boolean mcp(Req r"):srv.index("private boolean mcpReply")]
        self.assertLess(mcp.index("McpEndpoint.precheck("), mcp.index("r.body.read("))
        self.assertNotIn("authed(r)", mcp)          # no web cookie
        self.assertNotIn("basicAuth(r)", mcp)       # no access password
        self.assertIn("fail(r.ip", mcp)             # wrong keys count toward the IP lockout
        self.assertLess(srv.index('path.equals("/mcp")'), srv.index("if (!authed(r))"))
        ep = read(JAVA / "mcp/McpEndpoint.java")
        self.assertIn("MessageDigest.isEqual", ep)
        self.assertIn('h.get("origin")', ep)
        self.assertNotIn("query", ep)
        svc = read(JAVA / "ShareService.java")
        factory = svc[svc.index("mcpEndpoint(Prefs prefs)"):svc.index("public static java.io.File tunnelBinary")]
        self.assertIn("prefs.sharePath(Prefs.TYPE_INTERNAL)", factory)
        self.assertIn("prefs::allowUpload, prefs::allowModify", factory)
        self.assertNotIn("RootBackend", factory)
        self.assertIn('"mcp_key_enc"', read(JAVA / "Prefs.java"))

    def test_mcp_package_is_self_contained(self):
        for p in (JAVA / "mcp").glob("*.java"):
            src = re.sub(r"/\*.*?\*/|//[^\n]*", "", read(p), flags=re.S)
            for banned in (r"\bandroid\.", r"\bRootBackend\b", r"\bHttpServer\b", "alarm"):
                self.assertIsNone(re.search(banned, src), f"{p.name} references {banned}")


if __name__ == "__main__":
    unittest.main()
