package com.example.myapp.data.local;

import android.content.Context;
import android.content.SharedPreferences;
import okhttp3.HttpUrl;

/** Public connection settings only. Credentials stay in SessionManager. */
public final class ServerSettings {
    public static final String DEFAULT_URL = "https://emission-entertain-deprive.ngrok-free.dev/";
    private final SharedPreferences prefs;

    public ServerSettings(Context context) {
        prefs = context.getApplicationContext().getSharedPreferences("main_server_settings", Context.MODE_PRIVATE);
    }
    public String getUrl() { return prefs.getString("url", DEFAULT_URL); }
    public void setUrl(String value) {
        String url = normalizeUrl(value);
        if (!url.equals(getUrl())) prefs.edit().putString("url", url).remove("deviceId").remove("deviceName").apply();
    }
    public static String normalizeUrl(String value) {
        HttpUrl url = HttpUrl.parse(value.trim());
        if (url == null || !url.username().isEmpty() || !url.password().isEmpty()
                || url.query() != null || url.fragment() != null || !url.encodedPath().equals("/")) {
            throw new IllegalArgumentException("Nhập URL gốc của server, không có /home hoặc /api.");
        }
        if (!url.isHttps() && !url.host().equals("127.0.0.1") && !url.host().equals("10.0.2.2")
                && !url.host().equals("localhost")) {
            throw new IllegalArgumentException("Dùng HTTPS ngrok; HTTP chỉ dùng cho kết nối USB/emulator cục bộ.");
        }
        return url.toString();
    }
    public String getDeviceId() { return prefs.getString("deviceId", ""); }
    public void clearSelectedDevice() {
        prefs.edit().remove("deviceId").remove("deviceName").apply();
    }
    public String getDeviceName() { return prefs.getString("deviceName", "Chưa chọn trạm"); }
    public void selectDevice(String id, String name) {
        java.util.UUID.fromString(id);
        prefs.edit().putString("deviceId", id).putString("deviceName", name).apply();
    }
}
