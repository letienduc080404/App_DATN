package com.example.myapp.data.local;

import android.content.Context;

/** Public connection settings only. Credentials stay in SessionManager. */
public final class ServerSettings {
    public static final String DEFAULT_URL = "https://emission-entertain-deprive.ngrok-free.dev/";
    private final SessionManager session;

    public ServerSettings(Context context) { session = SessionManager.getInstance(context); }
    public String getUrl() { return session.getServerUrl(); }
    public void setUrl(String value) { session.setServerUrl(normalizeUrl(value)); }
    public static String normalizeUrl(String value) {
        String normalized = SessionManager.normalizeServerUrl(value);
        if (normalized == null) throw new IllegalArgumentException("Nhập URL gốc HTTPS hoặc địa chỉ cục bộ được hỗ trợ.");
        return normalized;
    }
    public String getDeviceId() {
        String id = session.getActiveDeviceId();
        return id == null ? "" : id;
    }
    public String getDeviceName() {
        String name = session.getActiveDeviceName();
        return name == null ? "Chưa chọn trạm" : name;
    }
    public void clearSelectedDevice() { session.clearActiveDevice(); }
    public void selectDevice(String id, String name) {
        java.util.UUID.fromString(id);
        session.setActiveDevice(id, name, false, true);
    }
}
