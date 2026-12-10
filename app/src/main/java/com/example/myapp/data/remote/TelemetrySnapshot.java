package com.example.myapp.data.remote;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/** Parses ThingsBoard latest-timeseries responses, preserving source time and invalid readings. */
public final class TelemetrySnapshot {
    public static final String KEYS = "soil_temp,soil_moisture,soil_ph,soil_n,soil_p,soil_k,water_level_cm,soil_ec,"
            + "temp,humi,ph,n,p,k,water,ec,latitude,longitude,battery_percent,bat_voltage,"
            + "soil_tds,soil_salinity,water_current_mA,replayed,soil_valid,water_valid,gps_valid,bat_valid,rtc_valid,water_wire_broken,water_sensor_fault,"
            + "alert_moisture_low,alert_ph,alert_battery_low";
    private final JsonObject json;
    public final long timestamp;
    public final Double temperature, humidity, ph, nitrogen, phosphorus, potassium, water, ec;
    public final Double latitude, longitude, battery, voltage, salinity, tds, waterCurrent;
    private long oldestReading = Long.MAX_VALUE;
    public long oldestReading() { return oldestReading == Long.MAX_VALUE ? 0 : oldestReading; }
    public TelemetrySnapshot(JsonObject json) { this(json, true); }

    private final boolean allowLegacy;
    public TelemetrySnapshot(JsonObject json, boolean allowLegacy) {
        this.allowLegacy = allowLegacy;
        this.json = json;
        long newest = 0;
        for (String key : KEYS.split(",")) newest = Math.max(newest, timestamp(key));
        timestamp = newest;
        temperature = number("soil_temp", "temp", "soil_valid", -60, 100);
        humidity = number("soil_moisture", "humi", "soil_valid", 0, 100);
        ph = number("soil_ph", "ph", "soil_valid", 0, 14);
        nitrogen = number("soil_n", "n", "soil_valid", 0, 100000);
        phosphorus = number("soil_p", "p", "soil_valid", 0, 100000);
        potassium = number("soil_k", "k", "soil_valid", 0, 100000);
        boolean waterFault = alert("water_wire_broken") || alert("water_sensor_fault");
        water = waterFault ? null : number("water_level_cm", "water", "water_valid", 0, 100);
        ec = number("soil_ec", "ec", "soil_valid", 0, 100000);
        voltage = number("bat_voltage", null, "bat_valid", 0, 100);
        salinity = number("soil_salinity", null, "soil_valid", 0, 65535);
        tds = number("soil_tds", null, "soil_valid", 0, 65535);
        waterCurrent = number("water_current_mA", null, "water_valid", 0, 30);
        latitude = number("latitude", null, "gps_valid", -90, 90);
        longitude = number("longitude", null, "gps_valid", -180, 180);
        battery = number("battery_percent", null, "bat_valid", 0, 100);
    }
    private JsonObject sample(String key) {
        if (key == null) return null;
        try {
            if (json.getAsJsonArray(key).size() == 0) return null;
            return json.getAsJsonArray(key).get(0).getAsJsonObject();
        } catch (RuntimeException e) { return null; }
    }
    public long timestamp(String key) {
        try {
            JsonObject item = sample(key);
            if (!item.has("value") || item.get("value").isJsonNull()) return 0;
            return Math.max(0, item.get("ts").getAsLong());
        }
        catch (RuntimeException e) { return 0; }
    }
    private Boolean flag(String key) {
        try {
            String value = sample(key).get("value").getAsString();
            if ("true".equalsIgnoreCase(value)) return true;
            if ("false".equalsIgnoreCase(value)) return false;
        } catch (RuntimeException ignored) { }
        return null;
    }
    private boolean recent(String key) { return timestamp(key) > 0 && timestamp - timestamp(key) <= 300000; }
    private Double number(String key, String legacy, String validity, double min, double max) {
        // Use a legacy alias only if the firmware key does not exist; never mask an invalid firmware value.
        String selected = timestamp(key) > 0 ? key : (allowLegacy ? legacy : null);
        if (selected == null || !recent(selected)) return null;
        if (timestamp(validity) > 0 && (!Boolean.TRUE.equals(flag(validity)) || !recent(validity)
                || timestamp(selected) < timestamp(validity))) return null;
        try {
            double value = sample(selected).get("value").getAsDouble();
            if (!Double.isFinite(value) || value < min || value > max) return null;
            if (!"gps_valid".equals(validity)) oldestReading = Math.min(oldestReading, timestamp(selected));
            return value;
        } catch (RuntimeException e) { return null; }
    }
    public boolean hasVerifiedTime() {
        return !(Boolean.TRUE.equals(flag("replayed")) && !Boolean.TRUE.equals(flag("rtc_valid")));
    }
    public boolean alert(String key) {
        if (!recent(key) || !Boolean.TRUE.equals(flag(key))) return false;
        if (key.equals("alert_moisture_low")) return humidity != null && timestamp(key) >= timestamp("soil_valid");
        if (key.equals("alert_ph")) return ph != null && timestamp(key) >= timestamp("soil_valid");
        if (key.equals("alert_battery_low")) return battery != null && timestamp(key) >= timestamp("bat_valid");
        return true;
    }
}
