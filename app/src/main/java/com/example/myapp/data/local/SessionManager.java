package com.example.myapp.data.local;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;
import android.util.Log;

import androidx.security.crypto.EncryptedSharedPreferences;
import androidx.security.crypto.MasterKey;

import com.example.myapp.BuildConfig;
import com.google.gson.Gson;
import com.google.gson.JsonObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import androidx.annotation.Nullable;

import okhttp3.HttpUrl;

public class SessionManager {

    private static final String PREF_NAME = "agri_secure_prefs";
    private static final String KEY_TOKEN = "jwt_token";
    private static final String KEY_USER_EMAIL = "user_email";
    private static final String KEY_IS_LOGGED_IN = "is_logged_in";
    private static final String KEY_SERVER_URL = "server_url";
    private static final String KEY_DEFAULT_SERVER_URL = "default_server_url";
    private static final String KEY_ACTIVE_DEVICE_ID = "active_device_id";
    private static final String KEY_ACTIVE_DEVICE_NAME = "active_device_name";
    private static final String KEY_ACTIVE_DEVICE_ACTIVE = "active_device_active";
    private static final String KEY_ACTIVE_DEVICE_USER_SELECTED = "active_device_user_selected";
    private static final String KEY_REAL_SERVER_MIGRATED = "real_server_migrated_v2";
    private static final String FALLBACK_SERVER_URL = "https://emission-entertain-deprive.ngrok-free.dev/";
    public static final String DEFAULT_SERVER_URL = resolveDefaultServerUrl();
    
    private static volatile SessionManager instance;
    private final SharedPreferences sharedPreferences;

    private SessionManager(Context context) {
        Context appContext = context.getApplicationContext();
        SharedPreferences prefs;
        try {
            prefs = createEncryptedPrefs(appContext);
        } catch (GeneralSecurityException | IOException e) {
            Log.e("SessionManager", "Khởi tạo EncryptedSharedPreferences thất bại, thử reset file prefs hỏng.", e);
            appContext.deleteSharedPreferences(PREF_NAME);
            try {
                prefs = createEncryptedPrefs(appContext);
            } catch (GeneralSecurityException | IOException retryEx) {
                // Không ghi JWT plaintext xuống đĩa nếu Keystore không khả dụng
                Log.e("SessionManager", "Không thể tạo EncryptedSharedPreferences sau reset, dùng bộ nhớ tạm.", retryEx);
                prefs = createInMemoryPreferences();
            }
        }
        this.sharedPreferences = prefs;
        syncDefaultServerUrlIfChanged();
        migrateLegacyMockSession();
        SharedPreferences legacy = appContext.getSharedPreferences("main_server_settings", Context.MODE_PRIVATE);
        String oldUrl = normalizeServerUrl(legacy.getString("url", ServerSettings.DEFAULT_URL));
        if (legacy.contains("url") || legacy.contains("deviceId")) {
            if (!isLoggedIn() && oldUrl != null && !sharedPreferences.contains(KEY_SERVER_URL)) setServerUrl(oldUrl);
            if (isLoggedIn() && getServerUrl().equals(oldUrl) && getActiveDeviceId() == null) {
                String id = legacy.getString("deviceId", null);
                if (id != null) setActiveDevice(id, legacy.getString("deviceName", id), false, true);
            }
            legacy.edit().remove("url").remove("deviceId").remove("deviceName").apply();
        }
    }

    private static SharedPreferences createEncryptedPrefs(Context appContext)
            throws GeneralSecurityException, IOException {
        MasterKey masterKey = new MasterKey.Builder(appContext)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build();

        return EncryptedSharedPreferences.create(
                appContext,
                PREF_NAME,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        );
    }

    public static SharedPreferences createInMemoryPreferences() {
        return new InMemorySharedPreferences();
    }

    public static SessionManager getInstance(Context context) {
        if (instance == null) {
            synchronized (SessionManager.class) {
                if (instance == null) {
                    instance = new SessionManager(context);
                }
            }
        }
        return instance;
    }

    public void saveToken(String token) {
        sharedPreferences.edit()
                .putString(KEY_TOKEN, token)
                .putBoolean(KEY_IS_LOGGED_IN, true)
                .apply();
    }

    public void saveUserEmail(String email) {
        if (email == null) {
            return;
        }
        String normalized = email.trim().toLowerCase(Locale.ROOT);
        if (normalized.isEmpty()) {
            return;
        }
        sharedPreferences.edit()
                .putString(KEY_USER_EMAIL, normalized)
                .apply();
    }

    public String getUserEmail() {
        return sharedPreferences.getString(KEY_USER_EMAIL, null);
    }

    /**
     * Khóa định danh tài khoản hiện tại để tách biệt lịch sử chat AI theo từng user.
     */
    public String getCurrentAccountKey() {
        return resolveAccountKey(getUserEmail(), getToken());
    }

    /** Empty means there is no authenticated chat owner. Never use the bearer token as a key. */
    public String getCacheScope() {
        return isLoggedIn() ? chatScope(getServerUrl(), getToken(), getActiveDeviceId()) : "";
    }

    public String getStationScope() {
        String device = getActiveDeviceId();
        if (device == null || device.isEmpty() || !isLoggedIn()) return "";
        return chatScope(getServerUrl(), getToken(), device);
    }

    public static String chatScope(String server, String jwt, String device) {
        if (server == null || jwt == null) return "";
        try {
            String payload = new String(decodeBase64Url(jwt.split("\\.")[1]), StandardCharsets.UTF_8);
            JsonObject claims = new Gson().fromJson(payload, JsonObject.class);
            String owner = claims.has("userId") ? claims.get("userId").getAsString() : "";
            if (owner.trim().isEmpty()) return "";
            return new Gson().toJson(new String[]{"chat-v2", server, owner, device});
        } catch (RuntimeException malformed) {
            return "";
        }
    }

    public static String resolveAccountKey(String savedEmail, String jwtToken) {
        if (savedEmail != null && !savedEmail.trim().isEmpty()) {
            return savedEmail.trim().toLowerCase(Locale.ROOT);
        }
        String subject = extractSubjectFromJwt(jwtToken);
        if (subject != null && !subject.isEmpty()) {
            return subject;
        }
        return "guest";
    }

    public static String extractSubjectFromJwt(String jwtToken) {
        if (jwtToken == null || jwtToken.trim().isEmpty()) {
            return null;
        }
        String[] parts = jwtToken.trim().split("\\.");
        if (parts.length < 2 || parts[1].isEmpty()) {
            return null;
        }
        try {
            byte[] decodedBytes = decodeBase64Url(parts[1]);
            String payloadJson = new String(decodedBytes, StandardCharsets.UTF_8);
            JsonObject payload = new Gson().fromJson(payloadJson, JsonObject.class);
            if (payload == null) {
                return null;
            }
            if (payload.has("sub") && !payload.get("sub").isJsonNull()) {
                String sub = payload.get("sub").getAsString().trim();
                if (!sub.isEmpty()) {
                    return sub.toLowerCase(Locale.ROOT);
                }
            }
            if (payload.has("userId") && !payload.get("userId").isJsonNull()) {
                String userId = payload.get("userId").getAsString().trim();
                if (!userId.isEmpty()) {
                    return userId.toLowerCase(Locale.ROOT);
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private static byte[] decodeBase64Url(String input) {
        // Dùng java.util.Base64 nếu chạy trên JVM unit test (android.util.Base64 bị mock mặc định)
        try {
            return java.util.Base64.getUrlDecoder().decode(input);
        } catch (Throwable ignored) {
            return Base64.decode(input, Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
        }
    }

    public String getToken() {
        return sharedPreferences.getString(KEY_TOKEN, null);
    }

    public boolean isLoggedIn() {
        return sharedPreferences.getBoolean(KEY_IS_LOGGED_IN, false);
    }

    public static boolean isEmulator() {
        return android.os.Build.FINGERPRINT.startsWith("generic")
                || android.os.Build.FINGERPRINT.startsWith("unknown")
                || android.os.Build.MODEL.contains("google_sdk")
                || android.os.Build.MODEL.contains("Emulator")
                || android.os.Build.MODEL.contains("Android SDK built for x86")
                || android.os.Build.MANUFACTURER.contains("Genymotion")
                || android.os.Build.BRAND.startsWith("generic")
                || android.os.Build.DEVICE.startsWith("generic")
                || android.os.Build.PRODUCT.contains("sdk_google")
                || android.os.Build.HARDWARE.contains("goldfish")
                || android.os.Build.HARDWARE.contains("ranchu");
    }

    private static String resolveDefaultServerUrl() {
        String configured = normalizeServerUrl(BuildConfig.SERVER_URL);
        return configured != null ? configured : FALLBACK_SERVER_URL;
    }

    /**
     * Chuẩn hóa và kiểm tra tính hợp lệ của Server URL cho Retrofit.
     */
    public static String normalizeServerUrl(String serverUrl) {
        if (serverUrl == null) {
            return null;
        }
        String trimmed = serverUrl.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            if (isPrivateLanHost(lower)) {
                trimmed = "http://" + trimmed;
            } else {
                trimmed = "https://" + trimmed;
            }
        }

        HttpUrl parsed = HttpUrl.parse(trimmed);
        if (parsed == null || !parsed.encodedPath().equals("/") || parsed.query() != null
                || parsed.fragment() != null || !parsed.username().isEmpty() || !parsed.password().isEmpty()) return null;
        String host = parsed.host();
        if (!parsed.isHttps() && !host.equals("localhost") && !host.equals("127.0.0.1")
                && !host.equals("10.0.2.2") && !host.equals("10.251.50.94")) return null;
        return parsed.toString();
    }

    private static boolean isPrivateLanHost(String address) {
        String host = address.split("[:/]", 2)[0];
        return "127.0.0.1".equals(host) || "localhost".equals(host)
                || "10.0.2.2".equals(host) || "10.251.50.94".equals(host);
    }

    private void syncDefaultServerUrlIfChanged() {
        String currentDefault = getDefaultServerUrl();
        String lastDefault = sharedPreferences.getString(KEY_DEFAULT_SERVER_URL, null);
        if (currentDefault.equals(lastDefault)) {
            return;
        }

        String savedUrl = sharedPreferences.getString(KEY_SERVER_URL, null);
        SharedPreferences.Editor editor = sharedPreferences.edit();
        editor.putString(KEY_DEFAULT_SERVER_URL, currentDefault);

        // Khi nâng cấp từ bản cũ (chưa lưu lastDefault) hoặc đang dùng URL mặc định trước đó,
        // tự động chuyển sang URL mặc định mới từ cấu hình build.
        if (!isLoggedIn() && savedUrl != null && savedUrl.equals(lastDefault)) {
            editor.putString(KEY_SERVER_URL, currentDefault);
        }
        editor.apply();
    }

    public static String getDefaultServerUrl() {
        return DEFAULT_SERVER_URL;
    }

    public boolean setServerUrl(String serverUrl) {
        String normalized = normalizeServerUrl(serverUrl);
        if (normalized == null) {
            return false;
        }
        if (!normalized.equals(getServerUrl())) clearSession();
        sharedPreferences.edit()
                .putString(KEY_SERVER_URL, normalized)
                .apply();
        return true;
    }

    public String getServerUrl() {
        String saved = sharedPreferences.getString(KEY_SERVER_URL, null);
        String normalized = normalizeServerUrl(saved);
        return normalized != null ? normalized : getDefaultServerUrl();
    }

    private void migrateLegacyMockSession() {
        if ("mock_admin_token".equals(getToken())) {
            clearSession();
        }
        if (sharedPreferences.getBoolean(KEY_REAL_SERVER_MIGRATED, false)) {
            return;
        }
        // Reset lựa chọn thiết bị cũ một lần để app tự chọn thiết bị có telemetry mới nhất
        clearActiveDevice();
        sharedPreferences.edit()
                .putBoolean(KEY_REAL_SERVER_MIGRATED, true)
                .apply();
    }

    public void setActiveDeviceId(String deviceId) {
        sharedPreferences.edit()
                .putString(KEY_ACTIVE_DEVICE_ID, deviceId)
                .apply();
    }

    public String getActiveDeviceId() {
        return sharedPreferences.getString(KEY_ACTIVE_DEVICE_ID, null);
    }

    public void setActiveDeviceName(String deviceName) {
        sharedPreferences.edit()
                .putString(KEY_ACTIVE_DEVICE_NAME, deviceName)
                .apply();
    }

    public String getActiveDeviceName() {
        return sharedPreferences.getString(KEY_ACTIVE_DEVICE_NAME, null);
    }

    public void setActiveDeviceActive(boolean isActive) {
        sharedPreferences.edit()
                .putBoolean(KEY_ACTIVE_DEVICE_ACTIVE, isActive)
                .apply();
    }

    public boolean isActiveDeviceActive() {
        return sharedPreferences.getBoolean(KEY_ACTIVE_DEVICE_ACTIVE, false);
    }

    public boolean isActiveDeviceUserSelected() {
        return sharedPreferences.getBoolean(KEY_ACTIVE_DEVICE_USER_SELECTED, false);
    }

    public void setActiveDevice(String deviceId, String deviceName, boolean isActive) {
        setActiveDevice(deviceId, deviceName, isActive, isActiveDeviceUserSelected());
    }

    public void setActiveDevice(String deviceId, String deviceName, boolean isActive, boolean userSelected) {
        sharedPreferences.edit()
                .putString(KEY_ACTIVE_DEVICE_ID, deviceId)
                .putString(KEY_ACTIVE_DEVICE_NAME, deviceName)
                .putBoolean(KEY_ACTIVE_DEVICE_ACTIVE, isActive)
                .putBoolean(KEY_ACTIVE_DEVICE_USER_SELECTED, userSelected)
                .apply();
    }

    public void clearActiveDevice() {
        sharedPreferences.edit()
                .remove(KEY_ACTIVE_DEVICE_ID)
                .remove(KEY_ACTIVE_DEVICE_NAME)
                .remove(KEY_ACTIVE_DEVICE_ACTIVE)
                .remove(KEY_ACTIVE_DEVICE_USER_SELECTED)
                .apply();
    }

    public void clearSession() {
        String savedServerUrl = sharedPreferences.getString(KEY_SERVER_URL, null);
        String savedDefaultUrl = sharedPreferences.getString(KEY_DEFAULT_SERVER_URL, null);
        boolean migrated = sharedPreferences.getBoolean(KEY_REAL_SERVER_MIGRATED, false);
        sharedPreferences.edit().clear().apply();
        // Giữ lại server URL và cấu hình mặc định đã lưu
        SharedPreferences.Editor editor = sharedPreferences.edit();
        if (savedDefaultUrl != null) {
            editor.putString(KEY_DEFAULT_SERVER_URL, savedDefaultUrl);
        }
        if (savedServerUrl != null) {
            editor.putString(KEY_SERVER_URL, savedServerUrl);
        }
        if (migrated) {
            editor.putBoolean(KEY_REAL_SERVER_MIGRATED, true);
        }
        editor.apply();
    }

    private static final class InMemorySharedPreferences implements SharedPreferences {
        private final Map<String, Object> store = new ConcurrentHashMap<>();

        @Override public Map<String, ?> getAll() { return new HashMap<>(store); }

        @Nullable @Override
        public String getString(String key, @Nullable String defValue) {
            Object v = store.get(key);
            return v instanceof String ? (String) v : defValue;
        }

        @Nullable @Override
        @SuppressWarnings("unchecked")
        public Set<String> getStringSet(String key, @Nullable Set<String> defValues) {
            Object v = store.get(key);
            return v instanceof Set ? new HashSet<>((Set<String>) v) : defValues;
        }

        @Override public int getInt(String key, int defValue) {
            Object v = store.get(key);
            return v instanceof Integer ? (Integer) v : defValue;
        }

        @Override public long getLong(String key, long defValue) {
            Object v = store.get(key);
            return v instanceof Long ? (Long) v : defValue;
        }

        @Override public float getFloat(String key, float defValue) {
            Object v = store.get(key);
            return v instanceof Float ? (Float) v : defValue;
        }

        @Override public boolean getBoolean(String key, boolean defValue) {
            Object v = store.get(key);
            return v instanceof Boolean ? (Boolean) v : defValue;
        }

        @Override public boolean contains(String key) { return store.containsKey(key); }
        @Override public Editor edit() { return new InMemoryEditor(); }
        @Override public void registerOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener l) {}
        @Override public void unregisterOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener l) {}

        private final class InMemoryEditor implements Editor {
            private final Map<String, Object> pending = new HashMap<>();
            private boolean clearRequested = false;

            @Override public Editor putString(String k, @Nullable String v) { pending.put(k, v); return this; }
            @Override public Editor putStringSet(String k, @Nullable Set<String> v) {
                pending.put(k, v != null ? new HashSet<>(v) : null);
                return this;
            }
            @Override public Editor putInt(String k, int v) { pending.put(k, v); return this; }
            @Override public Editor putLong(String k, long v) { pending.put(k, v); return this; }
            @Override public Editor putFloat(String k, float v) { pending.put(k, v); return this; }
            @Override public Editor putBoolean(String k, boolean v) { pending.put(k, v); return this; }
            @Override public Editor remove(String k) { pending.put(k, null); return this; }
            @Override public Editor clear() { clearRequested = true; pending.clear(); return this; }
            @Override public void apply() { commit(); }

            @Override
            public boolean commit() {
                if (clearRequested) store.clear();
                for (Map.Entry<String, Object> e : pending.entrySet()) {
                    if (e.getValue() == null) store.remove(e.getKey());
                    else store.put(e.getKey(), e.getValue());
                }
                return true;
            }
        }
    }
}
