package com.example.myapp;

import com.example.myapp.data.local.entities.LastReading;
import com.example.myapp.data.remote.ThingsBoardParser;
import com.example.myapp.data.repository.LastMeasurements;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import org.junit.Test;

import java.util.Collections;

import static org.junit.Assert.*;

public class LastMeasurementsTest {
    private final JsonObject latest = new JsonObject();
    private final JsonObject history = new JsonObject();

    private void add(JsonObject data, String metric, long time, String value) {
        JsonObject point = new JsonObject();
        point.addProperty("ts", time);
        point.addProperty("value", value);
        if (!data.has(metric)) data.add(metric, new JsonArray());
        data.getAsJsonArray(metric).add(point);
    }

    private LastMeasurements load() {
        LastMeasurements result = new LastMeasurements("A", Collections.emptyList(), latest, 2_000_000);
        result.accept(history);
        return result;
    }

    @Test public void newInvalidHeartbeatDoesNotRetimestampOrReviveOldDataForAi() {
        add(latest, "soil_valid", 2_000_000, "false");
        add(latest, "soil_ph", 1000, "6.9");
        add(latest, "soil_n", 1000, "0");
        assertNull(ThingsBoardParser.parseSensorData(latest));
        LastMeasurements display = load();
        assertNull(display.get("soil_ph"));
        assertEquals(1000, display.missingTime(false));
        add(history, "soil_valid", 1000, "true");
        add(history, "soil_ph", 1000, "6.9");
        add(history, "soil_n", 1000, "0");
        display.accept(history);
        assertEquals(1000, display.get("soil_ph").measuredAt);
        assertEquals(6.9, display.get("soil_ph").value, 0.001);
        assertEquals(0, display.get("soil_n").value, 0);
        assertEquals(0, display.missingTime(false));
        assertNull(ThingsBoardParser.parseSensorData(latest));
    }

    @Test public void invalidAndMalformedReadingsAreSkippedIndependentlyOfWater() {
        add(latest, "soil_valid", 2000, "false");
        add(latest, "soil_ph", 2000, "8");
        add(latest, "water_valid", 2000, "true");
        add(latest, "water_level_cm", 2000, "8.3");
        add(history, "soil_valid", 1900, "true");
        add(history, "soil_ph", 1900, "15");
        add(history, "soil_ph", 1800, "8");
        add(history, "soil_valid", 1700, "true");
        add(history, "soil_ph", 1700, "6.5");
        add(history, "soil_valid", 1600, "true");
        add(history, "soil_ph", 1600, "7");
        LastMeasurements result = load();
        assertEquals(1700, result.get("soil_ph").measuredAt);
        assertEquals(6.5, result.get("soil_ph").value, 0);
        assertEquals(2000, result.get("water_level_cm").measuredAt);
        assertEquals(8.3, result.get("water_level_cm").value, 0);
    }

    @Test public void rejectsMixedGpsUnverifiedReplayAndWaterFaults() {
        add(latest, "gps_valid", 2000, "false");
        add(history, "gps_valid", 1000, "true");
        add(history, "latitude", 1000, "11");
        add(history, "longitude", 1010, "107");
        add(history, "soil_ph", 1500, "5");
        add(history, "replayed", 1500, "true");
        add(history, "rtc_valid", 1500, "false");
        add(history, "water_sensor_fault", 2000, "true");
        add(history, "water_level_cm", 2000, "0");
        assertTrue(load().changes().isEmpty());
        add(history, "longitude", 1000, "107");
        assertEquals(1000, load().get("longitude").measuredAt);
    }

    @Test public void isolatesStationsAndDoesNotReplaceNewerDataOrRepeatHistoryLookup() {
        LastReading saved = new LastReading("A", "soil_ec", 1000, 166);
        add(latest, "soil_valid", 2000, "false");
        add(latest, "soil_ec", 1000, "166");
        LastMeasurements same = new LastMeasurements("A", Collections.singletonList(saved), latest, 2000);
        add(history, "soil_ec", 500, "0");
        add(history, "soil_valid", 500, "true");
        same.accept(history);
        assertTrue(same.changes().isEmpty());
        assertEquals(0, same.missingTime(false));
        assertEquals(166, same.get("soil_ec").value, 0);
        LastMeasurements other = new LastMeasurements("B", Collections.singletonList(saved), latest, 2000);
        assertNull(other.get("soil_ec"));
        assertEquals(1000, other.missingTime(false));
    }

    @Test public void freshSampleReplacesHistoryAndPreservesLegacySupport() {
        add(latest, "soil_valid", 2000, "true");
        add(latest, "soil_temp", 2000, "27.4");
        LastReading older = new LastReading("A","soil_temp",1000,26.1);
        LastMeasurements same = new LastMeasurements("A", Collections.singletonList(older), latest, 2000);
        assertEquals(27.4, same.get("soil_temp").value, 0);
        assertEquals(1, same.changes().size());
        JsonObject legacy = new JsonObject();
        add(legacy, "temp", 1000, "23");
        assertEquals(23, new LastMeasurements("A", Collections.emptyList(), legacy, 2000)
                .get("soil_temp").value, 0);
    }
}
