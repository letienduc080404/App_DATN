package com.example.myapp;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import com.example.myapp.data.local.SessionManager;

import org.junit.Test;

/**
 * Kiểm tra cấu hình Server URL mặc định và hàm chuẩn hóa URL cho Retrofit.
 */
public class ServerUrlConfigTest {

    @Test
    public void defaultServerUrl_matchesBuildConfigServerUrl() {
        String normalizedConfigured = SessionManager.normalizeServerUrl(BuildConfig.SERVER_URL);
        String expected = normalizedConfigured != null
                ? normalizedConfigured
                : "https://emission-entertain-deprive.ngrok-free.dev/";
        assertEquals(expected, SessionManager.DEFAULT_SERVER_URL);
        assertEquals(expected, SessionManager.getDefaultServerUrl());
    }

    @Test
    public void normalizeServerUrl_addsTrailingSlashAndSchemeSafely() {
        assertEquals(
                "https://emission-entertain-deprive.ngrok-free.dev/",
                SessionManager.normalizeServerUrl("https://emission-entertain-deprive.ngrok-free.dev")
        );
        assertEquals(
                "https://emission-entertain-deprive.ngrok-free.dev/",
                SessionManager.normalizeServerUrl("  emission-entertain-deprive.ngrok-free.dev  ")
        );
        assertEquals(
                "http://10.0.2.2:9090/",
                SessionManager.normalizeServerUrl("10.0.2.2:9090")
        );
        assertEquals(
                "http://127.0.0.1:9090/",
                SessionManager.normalizeServerUrl("127.0.0.1:9090")
        );
        assertEquals(
                "http://10.251.50.94:9090/",
                SessionManager.normalizeServerUrl("http://10.251.50.94:9090/")
        );
    }

    @Test
    public void normalizeServerUrl_rejectsBlankOrMalformedUrls() {
        assertNull(SessionManager.normalizeServerUrl(null));
        assertNull(SessionManager.normalizeServerUrl("   "));
        assertNull(SessionManager.normalizeServerUrl("invalid url with spaces"));
    }
}
