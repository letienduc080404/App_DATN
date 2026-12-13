package com.example.myapp.data.remote;

import com.example.myapp.data.local.entities.LastReading;
import com.example.myapp.data.local.entities.SensorDataEntity;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Only measurements in this list can be shared with chat. Location and identifiers stay local. */
final class ChatReadings {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss", Locale.ROOT);
    private final Map<String, LastReading> values = new HashMap<>();
    private final StringBuilder details = new StringBuilder();
    private final StringBuilder summary = new StringBuilder();
    private long earliest = Long.MAX_VALUE;
    private long latest;

    ChatReadings(String scope, List<LastReading> saved, SensorDataEntity sample) {
        long now = System.currentTimeMillis();
        for (LastReading point : saved) {
            if (scope.equals(point.scope) && validTime(point.measuredAt, now) && Double.isFinite(point.value)) {
                values.put(point.metric, point);
            }
        }
        if (sample != null && java.util.Objects.equals(scope, sample.scope) && sample.oldestReading != null
                && sample.oldestReading > 0 && sample.oldestReading <= sample.timestamp
                && validTime(sample.timestamp, now)) {
            // Older app versions only stored a sample time range. Never use its heartbeat
            // timestamp to displace an exact per-metric time from the dashboard.
            long time = sample.oldestReading;
            addSample("soil_moisture", sample.humidity, time);
            addSample("soil_ph", sample.phValue, time);
            addSample("water_level_cm", sample.waterLevel, time);
            addSample("battery_percent", sample.batteryPercent, time);
            addSample("soil_temp", sample.temperature, time);
            addSample("soil_ec", sample.ecValue, time);
            addSample("soil_n", sample.nitrogen, time);
            addSample("soil_p", sample.phosphorus, time);
            addSample("soil_k", sample.potassium, time);
            addSample("soil_salinity", sample.salinity, time);
            addSample("soil_tds", sample.tds, time);
            addSample("water_current_mA", sample.waterCurrent, time);
            addSample("bat_voltage", sample.batteryVoltage, time);
        }
        append("soil_moisture", "Độ ẩm đất", " % thể tích");
        append("soil_ph", "pH đất", "");
        append("water_level_cm", "Mực nước", " cm");
        append("battery_percent", "Pin", " %");
        append("soil_temp", "Nhiệt độ đất", "°C");
        append("soil_ec", "Độ dẫn điện đất (EC)", " µS/cm");
        append("soil_n", "N", " mg/kg");
        append("soil_p", "P", " mg/kg");
        append("soil_k", "K", " mg/kg");
        append("soil_salinity", "Độ mặn", " mg/L");
        append("soil_tds", "TDS", " mg/L");
        append("water_current_mA", "Dòng cảm biến nước", " mA");
        append("bat_voltage", "Điện áp pin", " V");
    }

    private boolean validTime(long time, long now) {
        return time > 0 && time <= now + 60_000L;
    }

    private void addSample(String metric, Double value, long time) {
        if (value == null || !Double.isFinite(value)) return;
        LastReading previous = values.get(metric);
        if (previous == null || previous.measuredAt < time) {
            values.put(metric, new LastReading("", metric, time, value));
        }
    }

    private static String formatTime(long time) {
        return TIME.format(Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()));
    }

    private void append(String key, String label, String unit) {
        LastReading point = values.get(key);
        String measurement = label + ": ";
        if (point == null) {
            details.append(measurement).append("chưa có\n");
            return;
        }
        earliest = Math.min(earliest, point.measuredAt);
        latest = Math.max(latest, point.measuredAt);
        measurement += point.value + unit;
        String time = formatTime(point.measuredAt);
        details.append(measurement).append(" · ").append(time).append('\n');
        summary.append('\n').append(measurement.replace(" %", "%")).append(" · ").append(time);
    }

    boolean isEmpty() {
        return latest == 0;
    }

    String context() {
        if (isEmpty()) return "[Chưa có số đo xác định được nguồn và đơn vị.]\n";
        return "=== SỐ ĐO GẦN NHẤT ĐÃ LƯU (giờ điện thoại) ===\n" + details;
    }

    String timeLabel() {
        if (isEmpty()) return "";
        if (earliest == latest) return "Đo gần nhất · " + formatTime(latest);
        return "Các lần đo gần nhất từ " + formatTime(earliest) + " đến " + formatTime(latest);
    }

    String overview() {
        if (earliest == latest) return timeLabel() + summary.toString().replace(" · " + formatTime(latest), "");
        return "Số đo gần nhất theo từng chỉ số" + summary;
    }
}
