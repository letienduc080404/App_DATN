package com.example.myapp.domain.model;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/**
 * Model chứa các thông số cảm biến nông nghiệp (null nếu thiết bị chưa gửi chỉ số đó).
 */
public class SensorData {
    private final long timestamp;
    private final Map<String, Double> values;
    private final Map<String, Long> measuredAt;

    public SensorData(Map<String, Double> values, Map<String, Long> times) {
        this.values = new HashMap<>(values);
        this.measuredAt = new HashMap<>(times);
        this.timestamp = times.isEmpty() ? 0L : Collections.max(times.values());
    }

    public SensorData(long timestamp, Double temperature, Double humidity, Double phValue,
                      Double nitrogen, Double phosphorus, Double potassium,
                      Double waterLevel, Double ecValue) {
        this.timestamp = timestamp;
        this.measuredAt = Collections.emptyMap();
        this.values = new HashMap<>();
        values.put("soil_temp", temperature);
        values.put("soil_moisture", humidity);
        values.put("soil_ph", phValue);
        values.put("soil_n", nitrogen);
        values.put("soil_p", phosphorus);
        values.put("soil_k", potassium);
        values.put("water_level_cm", waterLevel);
        values.put("soil_ec", ecValue);
    }

    public SensorData(double temperature, double humidity, double phValue,
                      double nitrogen, double phosphorus, double potassium,
                      double waterLevel, double ecValue) {
        this(0L, temperature, humidity, phValue, nitrogen, phosphorus, potassium, waterLevel, ecValue);
    }

    public long getTimestamp() { return timestamp; }
    public long measuredAt(String key) { return measuredAt.getOrDefault(key, timestamp); }
    public boolean hasMixedTimes() {
        return !measuredAt.isEmpty() && Collections.min(measuredAt.values()) < timestamp;
    }
    public Double value(String key) { return values.get(key); }
    public Double getTemperature() { return value("soil_temp"); }
    public Double getHumidity() { return value("soil_moisture"); }
    public Double getPhValue() { return value("soil_ph"); }
    public Double getNitrogen() { return value("soil_n"); }
    public Double getPhosphorus() { return value("soil_p"); }
    public Double getPotassium() { return value("soil_k"); }
    public Double getWaterLevel() { return value("water_level_cm"); }
    public Double getEcValue() { return value("soil_ec"); }
}
