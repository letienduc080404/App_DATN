package com.example.myapp.data.remote;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** ThingsBoard attributes used by the device configuration dashboard widget. */
public final class DeviceConfig {
    public static final String MODE = "power_mode";
    public static final List<String> MODES = Collections.unmodifiableList(Arrays.asList("continuous", "sleep", "stop"));
    public static final class Field {
        public final String key, label, defaultValue;
        public final int min, max, digits;
        private final String mode;

        private Field(String key, String label, int min, int max, int initial, int digits, String mode) {
            this.key = key;
            this.label = label;
            this.min = min;
            this.max = max;
            this.defaultValue = Integer.toString(initial);
            this.digits = digits;
            this.mode = mode;
        }
        public boolean active(String selected) {
            return mode == null || mode.equals(selected) || ("periodic".equals(mode) && !"continuous".equals(selected));
        }
        BigDecimal parse(String raw) {
            try {
                String text = raw.trim().replace(',', '.');
                if (!text.matches("[0-9]{1,9}([.][0-9]{1,9})?")) throw new NumberFormatException();
                BigDecimal value = new BigDecimal(text).stripTrailingZeros();
                if (value.scale() <= digits && value.compareTo(BigDecimal.valueOf(min)) >= 0
                        && value.compareTo(BigDecimal.valueOf(max)) <= 0) return value;
            } catch (RuntimeException ignored) { }
            throw new IllegalArgumentException(label + " cần nằm trong khoảng " + min + "–" + max
                    + (digits == 0 ? " và là số nguyên." : ", với bước 0,1."));
        }
    }

    public static final List<Field> FIELDS = Collections.unmodifiableList(Arrays.asList(
            new Field("send_interval_sec", "Chu kỳ đo và gửi (giây)", 5, 3600, 5, 0, null),
            new Field("wake_time_sec", "Thời gian thức tối thiểu (giây)", 10, 86400, 10, 0, "periodic"),
            new Field("samples_per_wake", "Số lượt đo mỗi lần thức", 1, 100, 1, 0, "periodic"),
            new Field("sleep_time_sec", "Thời gian Sleep (giây)", 10, 86400, 1800, 0, "sleep"),
            new Field("stop_time_sec", "Thời gian Stop (giây)", 10, 86400, 1800, 0, "stop"),
            new Field("battery_min", "Cảnh báo pin dưới (%)", 0, 100, 0, 1, null),
            new Field("moisture_min", "Cảnh báo độ ẩm đất dưới (%)", 0, 100, 0, 1, null),
            new Field("ph_min", "Giới hạn pH dưới", 0, 14, 0, 1, null),
            new Field("ph_max", "Giới hạn pH trên", 0, 14, 14, 1, null),
            new Field("gps_wait_ms", "Chờ GPS khi đã từng có fix (ms)", 0, 45000, 45000, 0, null)
    ));
    public static String keys() {
        StringBuilder result = new StringBuilder(MODE);
        for (Field f : FIELDS) result.append(',').append(f.key);
        return result.toString();
    }

    final Map<String, String> shared, client;
    public DeviceConfig(JsonArray shared, JsonArray client) {
        this.shared = values(shared);
        this.client = values(client);
    }
    private static Map<String, String> values(JsonArray rows) {
        Map<String, String> result = new LinkedHashMap<>();
        for (JsonElement row : rows) {
            JsonObject attr = row.getAsJsonObject();
            if (attr.has("value") && attr.get("value").isJsonPrimitive())
                result.put(attr.get("key").getAsString(), attr.get("value").getAsString());
        }
        return result;
    }
    public String confirmed(String key) { return client.get(key); }
    public String saved(String key) { return shared.get(key); }
    public static String display(String key, String value, String missing) {
        if (value == null) return missing;
        if (MODE.equals(key) && MODES.contains(value))
            return Arrays.asList("Liên tục", "Sleep", "Stop").get(MODES.indexOf(value));
        if (("battery_min".equals(key) || "moisture_min".equals(key)) && equal(value, "0"))
            return "0% (tắt)";
        if (("ph_min".equals(key) && equal(value, "0")) || ("ph_max".equals(key) && equal(value, "14")))
            return value + " (tắt ngưỡng này)";
        if ("sleep_time_sec".equals(key) || "stop_time_sec".equals(key)) {
            try {
                int seconds = new BigDecimal(value).intValueExact();
                if (seconds >= 60 && seconds % 60 == 0) return seconds + " s (" + seconds / 60 + " phút)";
            } catch (NumberFormatException | ArithmeticException ignored) { }
        }
        return value;
    }
    public String effective(String key, String fallback) {
        return shared.getOrDefault(key, client.getOrDefault(key, fallback));
    }
    private static boolean equal(String left, String right) {
        if (java.util.Objects.equals(left, right)) return true;
        if (left == null || right == null) return false;
        try { return new BigDecimal(left).compareTo(new BigDecimal(right)) == 0; }
        catch (NumberFormatException ex) { return false; }
    }
    private static void conflict() {
        throw new IllegalArgumentException("Cấu hình trên ThingsBoard vừa thay đổi. Nhấn Tải lại để xem trước khi lưu.");
    }
    /** Reconcile a form opened on this snapshot with a fresh server read immediately before writing. */
    public static final class SavePlan {
        public final JsonObject changes = new JsonObject();
        public final Map<String, String> expected = new LinkedHashMap<>();
    }

    public boolean matchesReported(Map<String, String> expected) {
        return matches(client, expected);
    }

    public boolean matchesSaved(Map<String, String> expected) {
        return matches(shared, expected);
    }

    private static boolean matches(Map<String, String> actual, Map<String, String> expected) {
        if (expected.isEmpty()) return false;
        for (Map.Entry<String, String> entry : expected.entrySet())
            if (!equal(entry.getValue(), actual.get(entry.getKey()))) return false;
        return true;
    }

    public SavePlan plan(Map<String, String> form, DeviceConfig latest, boolean includeInactiveDefaults) {
        String mode = form.get(MODE);
        if (!MODES.contains(mode)) throw new IllegalArgumentException("Chọn chế độ hợp lệ.");
        String currentMode = latest.effective(MODE, "continuous");
        if (!currentMode.equals(effective(MODE, "continuous")) && !mode.equals(currentMode)) conflict();
        SavePlan plan = new SavePlan();
        JsonObject changes = plan.changes;
        plan.expected.put(MODE, mode);
        if (!mode.equals(latest.shared.get(MODE))) changes.addProperty(MODE, mode);
        for (Field f : FIELDS) {
            boolean active = f.active(mode);
            if (!active && !includeInactiveDefaults) continue;
            BigDecimal number = f.parse(active ? form.get(f.key) : f.defaultValue);
            String proposed = number.toPlainString();
            String initial = effective(f.key, f.defaultValue);
            String current = latest.effective(f.key, f.defaultValue);
            if (!equal(initial, current)) {
                if ((includeInactiveDefaults || !equal(proposed, initial)) && !equal(proposed, current)) conflict();
                plan.expected.put(f.key, current);
                continue;
            }
            if (!equal(proposed, latest.shared.get(f.key))) changes.addProperty(f.key, new BigDecimal(proposed));
            plan.expected.put(f.key, proposed);
        }
        BigDecimal low = new BigDecimal(changes.has("ph_min") ? changes.get("ph_min").getAsString()
                : latest.effective("ph_min", "0"));
        BigDecimal high = new BigDecimal(changes.has("ph_max") ? changes.get("ph_max").getAsString()
                : latest.effective("ph_max", "14"));
        if (low.compareTo(high) >= 0) throw new IllegalArgumentException("Giới hạn pH dưới phải nhỏ hơn giới hạn trên.");
        return plan;
    }
}
