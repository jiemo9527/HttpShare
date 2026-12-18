package io.github.jiemo9527.httpshare;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import org.junit.Test;

public class TunnelTokenTest {

    private static final String TID = "6ff42ae2-765d-4adf-8112-31c55c1551ef";
    private static final String ACC = "5ab4e9dfbd435d24068829fda0077963";

    private static String token(String json) {
        return Base64.getEncoder().encodeToString(json.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    public void parsesNamedTunnelToken() {
        TunnelToken t = TunnelToken.parse(token("{\"a\":\"" + ACC + "\",\"t\":\"" + TID + "\",\"s\":\"c2VjcmV0c2VjcmV0c2VjcmV0c2VjcmV0\"}"));
        assertEquals(TID, t.tunnelId);
        assertEquals(ACC, t.accountTag);
        // fingerprint is short, hex and never contains the secret
        assertTrue(t.fingerprint().matches("[0-9a-f]{16}"));
        assertFalse(t.toString().contains("c2VjcmV0"));
    }

    @Test
    public void trimsWhitespaceAndCommandPrefix() {
        String raw = token("{\"a\":\"" + ACC + "\",\"t\":\"" + TID + "\",\"s\":\"c2VjcmV0c2VjcmV0\"}");
        // users often paste the whole dashboard command
        TunnelToken t = TunnelToken.parse("  cloudflared tunnel run --token " + raw + "\n");
        assertEquals(TID, t.tunnelId);
        assertEquals(raw, t.raw);
    }

    @Test
    public void rejectsGarbageAndIncompleteTokens() {
        assertNull(TunnelToken.parse(null));
        assertNull(TunnelToken.parse(""));
        assertNull(TunnelToken.parse("not-base64!!"));
        assertNull(TunnelToken.parse(token("{\"a\":\"" + ACC + "\",\"t\":\"" + TID + "\"}")));          // no secret
        assertNull(TunnelToken.parse(token("{\"a\":\"" + ACC + "\",\"t\":\"nope\",\"s\":\"eA==\"}")));   // bad uuid
        assertNull(TunnelToken.parse(token("{\"a\":\"xyz\",\"t\":\"" + TID + "\",\"s\":\"eA==\"}")));    // bad account
        // quick-tunnel credential JSON (the old share mode's format) is not a token
        assertNull(TunnelToken.parse("{\"AccountTag\":\"" + ACC + "\",\"TunnelID\":\"" + TID + "\",\"TunnelSecret\":\"eA==\"}"));
    }
}
