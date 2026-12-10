package com.example.myapp.data.local;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import androidx.security.crypto.EncryptedSharedPreferences;
import androidx.security.crypto.MasterKey;

import java.io.IOException;
import java.security.GeneralSecurityException;

public class SessionManager {

    private static final String PREF_NAME = "agri_secure_prefs";
    private static final String KEY_TOKEN = "jwt_token";
    private static final String KEY_IS_LOGGED_IN = "is_logged_in";
    
    private static volatile SessionManager instance;
    private final SharedPreferences sharedPreferences;
    private final Context appContext;

    private SessionManager(Context context) {
        appContext = context.getApplicationContext();
        SharedPreferences prefs;
        try {
            MasterKey masterKey = new MasterKey.Builder(context.getApplicationContext())
                    .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                    .build();

            prefs = EncryptedSharedPreferences.create(
                    context.getApplicationContext(),
                    PREF_NAME,
                    masterKey,
                    EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                    EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            );
        } catch (GeneralSecurityException | IOException e) {
            // Log chi tiết lỗi ra Logcat thay vì printStackTrace() (không hiển thị trên Logcat API 37)
            Log.e("SessionManager", "Khởi tạo EncryptedSharedPreferences thất bại, dùng fallback.", e);
            // Fallback to normal SharedPreferences if encryption fails
            prefs = context.getApplicationContext().getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        }
        this.sharedPreferences = prefs;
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
        new ServerSettings(appContext).clearSelectedDevice();
        sharedPreferences.edit()
                .putString(KEY_TOKEN, token)
                .putString("server_url", new ServerSettings(appContext).getUrl())
                .putBoolean(KEY_IS_LOGGED_IN, true)
                .apply();
    }

    public String getToken() {
        return sharedPreferences.getString(KEY_TOKEN, null);
    }

    public boolean isLoggedIn() {
        return sharedPreferences.getBoolean(KEY_IS_LOGGED_IN, false)
                && getToken() != null && !getToken().isEmpty() && !"mock_admin_token".equals(getToken())
                && new ServerSettings(appContext).getUrl().equals(sharedPreferences.getString("server_url", ""));
    }

    public void clearSession() {
        sharedPreferences.edit().clear().apply();
        new ServerSettings(appContext).clearSelectedDevice();
    }

    public String getCacheScope() {
        String userId = "signed_out";
        String token = getToken();
        if (isLoggedIn() && token != null) {
            try {
                String payload = new String(android.util.Base64.decode(token.split("\\.")[1],
                        android.util.Base64.URL_SAFE), java.nio.charset.StandardCharsets.UTF_8);
                org.json.JSONObject claims = new org.json.JSONObject(payload);
                userId = claims.optString("userId", claims.optString("sub", "unknown"));
            } catch (Exception ignored) { userId = token; }
        }
        ServerSettings settings = new ServerSettings(appContext);
        String identity = settings.getUrl() + "|" + userId + "|" + settings.getDeviceId();
        try {
            byte[] bytes = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(identity.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder key = new StringBuilder();
            for (byte value : bytes) key.append(String.format(java.util.Locale.ROOT, "%02x", value & 255));
            return key.toString();
        } catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
}
