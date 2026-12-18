package io.github.jiemo9527.httpshare;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class CloudflaredLogTest {

    @Test
    public void classifiesRealCloudflaredLines() {
        assertEquals(CloudflaredLog.Event.CONNECTED, CloudflaredLog.classify(
                "2026-12-17T10:00:01Z INF Registered tunnel connection connIndex=0 connection=abc event=0 ip=127.0.0.1 location=hkg08 protocol=http2"));
        assertEquals(CloudflaredLog.Event.AUTH_FAILED, CloudflaredLog.classify(
                "2026-12-17T10:00:01Z ERR Provided Tunnel token is not valid."));
        assertEquals(CloudflaredLog.Event.AUTH_FAILED, CloudflaredLog.classify(
                "2026-12-17T10:00:01Z ERR Register tunnel error from server side error=\"Unauthorized: Invalid tunnel secret\" connIndex=0"));
        assertEquals(CloudflaredLog.Event.LOST, CloudflaredLog.classify(
                "2026-12-17T10:00:01Z ERR Lost connection with the edge connIndex=0"));
        assertEquals(CloudflaredLog.Event.LOST, CloudflaredLog.classify(
                "2026-12-17T10:00:01Z INF Retrying connection in up to 2s connIndex=0"));
        assertEquals(CloudflaredLog.Event.CONFIG, CloudflaredLog.classify(
                "2026-12-17T10:00:01Z INF Updated to new configuration config=\"{\\\"ingress\\\":[]}\" version=3"));
        assertNull(CloudflaredLog.classify("2026-12-17T10:00:01Z INF Starting metrics server on 127.0.0.1:40000/metrics"));
        assertNull(CloudflaredLog.classify(null));
    }

    @Test
    public void redactsSecretsFromLogLines() {
        String token = "eyJhIjoiNWFiNGU5ZGZiZDQzNWQyNDA2ODgyOWZkYTAwNzc5NjMiLCJ0IjoiNmZmNDJhZTIifQ==";
        String out = CloudflaredLog.redact("ERR something --token " + token + " failed", token);
        assertEquals("ERR something --token [token] failed", out);
        String longLine = new String(new char[400]).replace('\0', 'x');
        assertEquals(203, CloudflaredLog.redact(longLine, null).length());
    }
}
