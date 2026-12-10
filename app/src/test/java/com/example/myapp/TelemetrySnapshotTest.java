package com.example.myapp;

import com.example.myapp.data.remote.TelemetrySnapshot;
import com.example.myapp.data.local.ServerSettings;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.Test;
import static org.junit.Assert.*;

public class TelemetrySnapshotTest {
    private JsonObject data(String source) { return new JsonParser().parse(source).getAsJsonObject(); }
    @Test public void firmwareFieldsPreserveSourceTimeAndMissingValues() {
        TelemetrySnapshot s = new TelemetrySnapshot(data("{\"soil_temp\":[{\"ts\":1796121999000,\"value\":\"22.6\"}],\"soil_ph\":[{\"ts\":1796121999000,\"value\":\"7.0\"}]}"));
        assertEquals(22.6, s.temperature, 0.001);
        assertEquals(1796121999000L, s.timestamp);
        assertNull(s.humidity); assertNull(s.latitude);
    }
    @Test public void explicitInvalidFlagDoesNotReuseOldMeasurement() {
        TelemetrySnapshot s = new TelemetrySnapshot(data("{\"soil_temp\":[{\"ts\":1000,\"value\":25}],\"soil_valid\":[{\"ts\":2000,\"value\":false}]}"));
        assertNull(s.temperature); assertEquals(2000, s.timestamp);
    }
    @Test public void newerValidFlagDoesNotReviveOldMeasurement() {
        TelemetrySnapshot s = new TelemetrySnapshot(data("{\"latitude\":[{\"ts\":1000,\"value\":10}],\"gps_valid\":[{\"ts\":2000,\"value\":true}]}"));
        assertNull(s.latitude);
    }
    @Test public void supportsLegacySimulatorButPrefersFirmware() {
        TelemetrySnapshot s = new TelemetrySnapshot(data("{\"temp\":[{\"ts\":1000,\"value\":99}],\"soil_temp\":[{\"ts\":1000,\"value\":25}],\"humi\":[{\"ts\":1000,\"value\":60}]}"));
        assertEquals(25, s.temperature, 0); assertEquals(60, s.humidity, 0);
    }
    @Test public void malformedNonFiniteOutOfRangeAreMissing() {
        TelemetrySnapshot s = new TelemetrySnapshot(data("{\"soil_temp\":[{\"ts\":1000,\"value\":\"NaN\"}],\"soil_ph\":[{\"ts\":1000,\"value\":15}],\"longitude\":[{\"ts\":1000,\"value\":181}],\"humi\":null}"));
        assertNull(s.temperature); assertNull(s.ph); assertNull(s.longitude); assertNull(s.humidity);
    }
    @Test public void missingAndEmptyPayloadAreNotFakeZeroReadings() {
        TelemetrySnapshot s = new TelemetrySnapshot(data("{}"));
        assertEquals(0, s.timestamp); assertNull(s.temperature); assertNull(s.ph);
    }
    @Test public void validZeroCoordinatesRemainValid() {
        TelemetrySnapshot s = new TelemetrySnapshot(data("{\"latitude\":[{\"ts\":1000,\"value\":0}],\"longitude\":[{\"ts\":1000,\"value\":0}]}"));
        assertEquals(0, s.latitude, 0); assertEquals(0, s.longitude, 0);
    }
    @Test public void staleFieldsNotCombinedWithNewSnapshot() {
        TelemetrySnapshot s = new TelemetrySnapshot(data("{\"soil_temp\":[{\"ts\":1000,\"value\":25}],\"water_level_cm\":[{\"ts\":400000,\"value\":10}]}"));
        assertNull(s.temperature); assertEquals(10, s.water, 0);
    }
    @Test public void alertCannotOverrideInvalidSensor() {
        TelemetrySnapshot s = new TelemetrySnapshot(data("{\"soil_ph\":[{\"ts\":1000,\"value\":4}],\"soil_valid\":[{\"ts\":1000,\"value\":false}],\"alert_ph\":[{\"ts\":1000,\"value\":true}]}"));
        assertFalse(s.alert("alert_ph"));
    }
    @Test public void normalizeHttpsAndRejectEmbeddedCredentialsOrPaths() {
        assertEquals("https://example.ngrok-free.dev/", ServerSettings.normalizeUrl("https://example.ngrok-free.dev"));
        for (String invalid : new String[]{"http://remote.example/", "https://user:pass@example.com", "https://example.com/home", "https://example.com/?token=secret"}) {
            try { ServerSettings.normalizeUrl(invalid); fail(invalid); } catch (IllegalArgumentException expected) { }
        }
    }
    @Test public void nullPlaceholderTimestampDoesNotHideHistoricalMeasurements() {
        TelemetrySnapshot s = new TelemetrySnapshot(data("{\"soil_temp\":[{\"ts\":1796121999000,\"value\":\"22.6\"}],\"soil_valid\":[{\"ts\":1796740517606,\"value\":null}],\"gps_valid\":[{\"ts\":1796740517607,\"value\":null}]}"));
        assertEquals(1796121999000L, s.timestamp);
        assertEquals(22.6, s.temperature, 0.001);
        assertNull(s.latitude);
    }
    @Test public void nullFirmwarePlaceholderAllowsLegacyAlias() {
        TelemetrySnapshot s = new TelemetrySnapshot(data("{\"soil_temp\":[{\"ts\":999999,\"value\":null}],\"temp\":[{\"ts\":1000,\"value\":25}]}"));
        assertEquals(1000, s.timestamp); assertEquals(25, s.temperature, 0);
    }
}
