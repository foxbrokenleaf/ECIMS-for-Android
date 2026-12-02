package org.fbl.ecims.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class ServerUrlsTest {

    @Test
    public void emptyInputsAreRejected() {
        assertNull(ServerUrls.normalize(null));
        assertNull(ServerUrls.normalize(""));
        assertNull(ServerUrls.normalize("   "));
        assertNull(ServerUrls.normalize("http://"));
    }

    @Test
    public void addsHttpSchemeWhenMissing() {
        assertEquals("http://192.168.1.10:8000", ServerUrls.normalize("192.168.1.10:8000"));
        assertEquals("http://localhost:8000", ServerUrls.normalize("localhost:8000"));
    }

    @Test
    public void keepsHttpsAndStripsTrailingSlashes() {
        assertEquals("https://ecims.example.com",
                ServerUrls.normalize("https://ecims.example.com/"));
        assertEquals("http://192.168.1.10:8000",
                ServerUrls.normalize("http://192.168.1.10:8000///"));
    }

    @Test
    public void stripsApiV1Suffix() {
        assertEquals("https://ecims.example.com",
                ServerUrls.normalize("https://ecims.example.com/api/v1"));
        assertEquals("http://192.168.1.10:8000",
                ServerUrls.normalize("http://192.168.1.10:8000/api/v1/"));
        assertEquals("http://192.168.1.10:8000",
                ServerUrls.normalize("192.168.1.10:8000/api/v1"));
    }

    @Test
    public void rejectsUnsupportedSchemes() {
        assertNull(ServerUrls.normalize("ftp://192.168.1.10"));
        assertNull(ServerUrls.normalize("ws://192.168.1.10:8000"));
    }

    @Test
    public void apiBaseAppendsVersion() {
        assertEquals("http://192.168.1.10:8000/api/v1",
                ServerUrls.apiBase("http://192.168.1.10:8000"));
    }
}
