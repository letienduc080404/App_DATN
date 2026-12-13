package com.example.myapp.data.repository;

import com.example.myapp.data.local.entities.LastReading;
import com.example.myapp.data.local.entities.SensorDataEntity;
import com.example.myapp.data.remote.TelemetrySnapshot;
import com.example.myapp.data.remote.ThingsBoardApi;
import com.example.myapp.data.remote.ThingsBoardParser;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;

import retrofit2.Response;

/** Display cache. A status heartbeat can be much newer than its last actual measurements. */
public final class LastMeasurements {
    private static final String[] METRICS = {"soil_temp", "soil_moisture", "soil_ph", "soil_n",
            "soil_p", "soil_k", "soil_ec", "water_level_cm", "battery_percent", "latitude", "longitude",
            "soil_salinity", "soil_tds", "water_current_mA", "bat_voltage"};
    private static final String KEYS = String.join(",", METRICS)
            + ",soil_valid,water_valid,bat_valid,gps_valid,water_wire_broken,water_sensor_fault,replayed,rtc_valid";
    private static final String[] FRAME_KEYS = KEYS.split(",");

    private final String scope;
    private final long now;
    private final Map<String, LastReading> readings = new HashMap<>();
    private final Map<String, LastReading> changed = new HashMap<>();
    private final TelemetrySnapshot latest;

    public LastMeasurements(String scope, List<LastReading> saved, JsonObject telemetry, long now) {
        this.scope = scope;
        this.now = now;
        for (LastReading reading : saved) {
            if (scope.equals(reading.scope)) readings.put(reading.metric, reading);
        }
        latest = new TelemetrySnapshot(telemetry, false);
        accept(telemetry);
        if (latest.timestamp("soil_valid") == 0 && latest.timestamp("water_valid") == 0
                && !telemetry.has("soil_ph") && !telemetry.has("soil_temp")) {
            SensorDataEntity legacy = ThingsBoardParser.parseSensorData(telemetry);
            if (legacy != null && legacy.oldestReading == null && latest.hasVerifiedTime()) {
                put("soil_temp", legacy.temperature, legacy.timestamp);
                put("soil_moisture", legacy.humidity, legacy.timestamp);
                put("soil_ph", legacy.phValue, legacy.timestamp);
                put("soil_n", legacy.nitrogen, legacy.timestamp);
                put("soil_p", legacy.phosphorus, legacy.timestamp);
                put("soil_k", legacy.potassium, legacy.timestamp);
                put("soil_ec", legacy.ecValue, legacy.timestamp);
                put("water_level_cm", legacy.waterLevel, legacy.timestamp);
            }
        }
    }

    public LastReading get(String metric) {
        return readings.get(metric);
    }

    public List<LastReading> changes() {
        return new ArrayList<>(changed.values());
    }

    private void put(String key, Double value, long time) {
        if (value == null || !Double.isFinite(value) || time <= 0 || time > now + 60_000L) return;
        LastReading old = readings.get(key);
        if (old != null && (old.measuredAt > time || old.measuredAt == time && old.value == value)) return;
        LastReading reading = new LastReading(scope, key, time, value);
        readings.put(key, reading);
        changed.put(key, reading);
    }

    // ThingsBoard returns one series per key. A valid flag from another instant
    // must never validate an old value, nor may GPS combine two different fixes.
    public void accept(JsonObject series) {
        Map<Long, JsonObject> frames = new TreeMap<>(Collections.reverseOrder());
        for (String key : FRAME_KEYS) {
            if (!series.has(key) || !series.get(key).isJsonArray()) continue;
            for (JsonElement element : series.getAsJsonArray(key)) {
                if (!element.isJsonObject()) continue;
                JsonObject point = element.getAsJsonObject();
                if (!point.has("value") || point.get("value").isJsonNull()) continue;
                long time;
                try {
                    time = point.get("ts").getAsLong();
                } catch (RuntimeException invalid) {
                    continue;
                }
                if (time <= 0 || time > now + 60_000L) continue;
                JsonObject frame = frames.computeIfAbsent(time, ignored -> new JsonObject());
                JsonArray single = new JsonArray();
                single.add(point);
                frame.add(key, single);
            }
        }
        for (JsonObject frame : frames.values()) {
            TelemetrySnapshot sample = new TelemetrySnapshot(frame, false);
            if (!sample.hasVerifiedTime()) continue;
            long time = sample.timestamp;
            if (hasQuality(sample, "soil_valid")) {
                put("soil_temp", sample.temperature, time);
                put("soil_moisture", sample.humidity, time);
                put("soil_ph", sample.ph, time);
                put("soil_n", sample.nitrogen, time);
                put("soil_p", sample.phosphorus, time);
                put("soil_k", sample.potassium, time);
                put("soil_ec", sample.ec, time);
                put("soil_salinity", sample.salinity, time);
                put("soil_tds", sample.tds, time);
            }
            if (hasQuality(sample, "water_valid")) {
                put("water_level_cm", sample.water, time);
                put("water_current_mA", sample.waterCurrent, time);
            }
            if (hasQuality(sample, "bat_valid")) {
                put("battery_percent", sample.battery, time);
                put("bat_voltage", sample.voltage, time);
            }
            if (hasQuality(sample, "gps_valid") && sample.latitude != null && sample.longitude != null) {
                put("latitude", sample.latitude, time);
                put("longitude", sample.longitude, time);
            }
        }
    }

    private boolean hasQuality(TelemetrySnapshot sample, String key) {
        return latest.timestamp(key) == 0 || sample.timestamp(key) > 0;
    }

    public long missingTime(boolean includeLocation) {
        return missingBefore(includeLocation, Long.MAX_VALUE);
    }

    private long missingBefore(boolean includeLocation, long before) {
        long newest = 0;
        for (String key : METRICS) {
            if (!includeLocation && (key.equals("latitude") || key.equals("longitude"))) continue;
            long time = latest.timestamp(key);
            LastReading saved = readings.get(key);
            if (time > 0 && time < before && time <= now + 60_000L && (saved == null || saved.measuredAt < time)) {
                newest = Math.max(newest, time);
            }
        }
        return newest;
    }

    public void recover(ThingsBoardApi api, String deviceId, boolean includeLocation) throws IOException {
        // Anchor at the actual measurement, so days of invalid heartbeats do not
        // push the last good sample outside the response limit.
        long end = missingTime(includeLocation);
        // GPS and soil can have different reporting cycles. A sparse series may
        // need its own time window when its validity flag is outside the first page.
        for (int page = 0; page < 3 && end > 0; page++) {
            var request = api.getMeasurementHistory(deviceId, KEYS, 1L, end + 1);
            request.timeout().timeout(6, TimeUnit.SECONDS);
            Response<JsonObject> history = request.execute();
            if (!history.isSuccessful() || history.body() == null) return;
            accept(history.body());
            end = missingBefore(includeLocation, end);
        }
    }
}
