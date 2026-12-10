package com.example.myapp;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.SharedPreferences;

import com.example.myapp.data.local.SessionManager;
import com.example.myapp.data.remote.ApiClient;
import com.example.myapp.data.worker.SyncWorker;
import com.example.myapp.ui.viewmodel.AuthViewModel;
import com.example.myapp.ui.viewmodel.ChatViewModel;
import com.google.gson.Gson;
import com.google.gson.JsonObject;

import org.junit.Test;

import okhttp3.logging.HttpLoggingInterceptor;

public class AuthAndSessionSecurityTest {

    private static final Gson GSON = new Gson();

    @Test
    public void extractLoginToken_handlesValidJsonNullAndBlankSafely() {
        JsonObject valid = GSON.fromJson("{\"token\":\"  jwt.abc.123  \"}", JsonObject.class);
        JsonObject nullToken = GSON.fromJson("{\"token\":null}", JsonObject.class);
        JsonObject blankToken = GSON.fromJson("{\"token\":\"   \"}", JsonObject.class);
        JsonObject missingToken = new JsonObject();

        assertEquals("jwt.abc.123", AuthViewModel.extractLoginToken(valid));
        assertNull(AuthViewModel.extractLoginToken(nullToken));
        assertNull(AuthViewModel.extractLoginToken(blankToken));
        assertNull(AuthViewModel.extractLoginToken(missingToken));
        assertNull(AuthViewModel.extractLoginToken(null));
    }

    @Test
    public void resolveLoggingLevel_disablesRequestLoggingInBothBuildTypes() {
        assertEquals(HttpLoggingInterceptor.Level.NONE, ApiClient.resolveLoggingLevel(true));
        assertEquals(HttpLoggingInterceptor.Level.NONE, ApiClient.resolveLoggingLevel(false));
    }

    @Test
    public void buildGeminiEndpointUrl_doesNotEmbedApiKeyInQuery() {
        String url = ChatViewModel.buildGeminiEndpointUrl("gemini-flash-latest");
        assertEquals(
                "https://generativelanguage.googleapis.com/v1beta/models/gemini-flash-latest:generateContent",
                url
        );
        assertFalse(url.contains("?key="));
    }

    @Test
    public void normalizeServerUrl_usesHttpsOutsideAndroidCleartextAllowlist() {
        assertEquals("https://172.16.0.5:9090/", SessionManager.normalizeServerUrl("172.16.0.5:9090"));
        assertEquals("https://172.31.255.1:9090/", SessionManager.normalizeServerUrl("172.31.255.1:9090"));
        assertEquals("https://172.15.0.1:9090/", SessionManager.normalizeServerUrl("172.15.0.1:9090"));
        assertEquals("https://172.32.0.1:9090/", SessionManager.normalizeServerUrl("172.32.0.1:9090"));
    }

    @Test
    public void inMemoryFallbackPrefs_storesAndClearsWithoutDisk() {
        SharedPreferences prefs = SessionManager.createInMemoryPreferences();
        prefs.edit().putString("jwt_token", "secret-jwt").putBoolean("is_logged_in", true).apply();
        assertEquals("secret-jwt", prefs.getString("jwt_token", null));
        assertTrue(prefs.getBoolean("is_logged_in", false));

        prefs.edit().clear().apply();
        assertNull(prefs.getString("jwt_token", null));
        assertFalse(prefs.getBoolean("is_logged_in", false));
    }

    @Test
    public void shouldSkipBackgroundSync_skipsWhenLoggedOutOrMissingToken() {
        assertTrue(SyncWorker.shouldSkipBackgroundSync(false, null));
        assertTrue(SyncWorker.shouldSkipBackgroundSync(true, null));
        assertTrue(SyncWorker.shouldSkipBackgroundSync(true, "   "));
        assertFalse(SyncWorker.shouldSkipBackgroundSync(true, "real.jwt.token"));
    }
}
