package com.example.myapp;

import com.example.myapp.data.remote.DeviceConfig;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.Test;
import static org.junit.Assert.*;

public class DeviceConfigTest {
    private static JsonArray rows(String... values) {
        JsonArray rows = new JsonArray();
        for (int i = 0; i < values.length; i += 2) {
            JsonObject row = new JsonObject();
            row.addProperty("key", values[i]); row.addProperty("value", values[i + 1]); rows.add(row);
        }
        return rows;
    }
    private static Map<String, String> form(DeviceConfig data, String mode) {
        Map<String, String> form = new LinkedHashMap<>();
        form.put("power_mode", mode);
        for (DeviceConfig.Field field : DeviceConfig.FIELDS)
            form.put(field.key, data.effective(field.key, field.defaultValue));
        return form;
    }
    @Test public void usesSharedBeforeClientAndOnlyWritesActiveKeys() {
        DeviceConfig data = new DeviceConfig(rows("send_interval_sec", "15"), rows("send_interval_sec","10"));
        assertEquals("15",data.effective("send_interval_sec","5"));
        assertEquals("10", data.confirmed("send_interval_sec"));
        Map<String,String> draft = form(data,"stop");
        draft.put("ph_min","5,3");
        JsonObject patch = data.plan(draft,data,false).changes;
        assertEquals("stop",patch.get("power_mode").getAsString());
        assertEquals(5.3,patch.get("ph_min").getAsDouble(),0.001);
        assertTrue(patch.has("stop_time_sec") && patch.has("samples_per_wake"));
        assertFalse(patch.has("sleep_time_sec") || patch.has("send_interval_sec"));
    }
    @Test public void rejectsInvalidRangesStepsAndPhPairs() {
        DeviceConfig data = new DeviceConfig(rows(), rows());
        for (String[] invalid : new String[][]{{"gps_wait_ms","45001"},{"samples_per_wake","1.5"},
                {"battery_min","99.95"},{"ph_min","14"},{"send_interval_sec","4"}}) {
            Map<String,String> draft=form(data,"sleep");
            draft.put(invalid[0],invalid[1]);
            assertThrows(IllegalArgumentException.class,()->data.plan(draft,data,false));
        }
    }
    @Test public void protectsConcurrentWidgetEdits() {
        DeviceConfig old = new DeviceConfig(rows("send_interval_sec","20"),rows());
        DeviceConfig latest = new DeviceConfig(rows("send_interval_sec","30"),rows());
        Map<String,String> draft=form(old,"continuous");
        draft.put("battery_min","10");
        assertFalse(old.plan(draft,latest,false).changes.has("send_interval_sec"));
        draft.put("send_interval_sec","22");
        assertThrows(IllegalArgumentException.class,()->old.plan(draft,latest,false));
    }
    @Test public void resetIncludesAllModesAndWaitsForEachReportedValue() {
        DeviceConfig data = new DeviceConfig(rows("sleep_time_sec","300","stop_time_sec","60"), rows());
        Map<String,String> draft = form(new DeviceConfig(rows(), rows()), "continuous");
        draft.put("sleep_time_sec", "123"); // hidden fields must use firmware defaults
        DeviceConfig.SavePlan reset = data.plan(draft, data, true);
        assertEquals(11, reset.expected.size());
        assertEquals(1800, reset.changes.get("sleep_time_sec").getAsInt());
        assertEquals(1800, reset.changes.get("stop_time_sec").getAsInt());
        assertFalse(data.matchesReported(reset.expected));
        JsonArray reports = new JsonArray();
        reset.expected.forEach((key, value) -> reports.add(rows(key, value).get(0)));
        assertTrue(new DeviceConfig(rows(), reports).matchesReported(reset.expected));
        assertFalse(data.plan(draft, data, false).expected.containsKey("sleep_time_sec"));
    }
    @Test public void comparisonDistinguishesUnreportedAndAlarmDisabled() {
        DeviceConfig data = new DeviceConfig(rows(), rows("battery_min","0.0"));
        assertNull(data.saved("battery_min"));
        assertEquals("0% (tắt)", DeviceConfig.display("battery_min",data.confirmed("battery_min"),"Chưa có"));
        assertEquals("1800 s (30 phút)", DeviceConfig.display("stop_time_sec","1800",""));
    }
}
