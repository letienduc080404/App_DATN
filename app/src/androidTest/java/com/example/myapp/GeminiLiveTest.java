package com.example.myapp;

import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

import android.os.Bundle;
import android.os.SystemClock;
import androidx.room.Room;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.example.myapp.data.local.AppDatabase;
import com.example.myapp.data.local.dao.AgriDao;
import com.example.myapp.data.local.entities.ChatMessageEntity;
import com.example.myapp.data.local.entities.CropProfile;
import com.example.myapp.data.local.entities.SensorDataEntity;
import com.example.myapp.data.remote.GeminiApiHelper;
import com.example.myapp.data.remote.GeminiApiHelper.GeminiResult;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.Locale;

/** Explicit opt-in only (-e liveGemini true). Never read the user's Room file or session. */
@RunWith(AndroidJUnit4.class)
public class GeminiLiveTest {
    private static final String SCOPE = "synthetic-station";
    private static final String STATUS = "Tình trạng đất và mực nước hiện tại thế nào?";
    private final GeminiApiHelper client = new GeminiApiHelper();
    private AppDatabase db;
    private AgriDao dao;

    @Before public void open() {
        assumeTrue("true".equals(InstrumentationRegistry.getArguments().getString("liveGemini")));
        assertFalse(BuildConfig.GEMINI_API_KEY.trim().isEmpty());
        db = Room.inMemoryDatabaseBuilder(InstrumentationRegistry.getInstrumentation().getTargetContext(),
                AppDatabase.class).build();
        dao = db.agriDao();
        dao.saveCrop(new CropProfile(SCOPE, "Cà chua", "Ra hoa", ""));
    }

    @After public void close() {
        if (db != null) db.close();
    }

    private void sample(double moisture, double ph, double water, double battery) {
        SensorDataEntity row = new SensorDataEntity(System.currentTimeMillis(), 26.1, moisture, ph,
                null, null, null, water, null);
        row.scope = SCOPE;
        row.oldestReading = row.timestamp;
        row.batteryPercent = battery;
        dao.replaceSensorData(row);
    }

    private void report(String text) {
        Bundle result = new Bundle();
        result.putString("stream", "\n" + text + "\n");
        InstrumentationRegistry.getInstrumentation().sendStatus(0, result);
    }

    private String ask(String id, String question) {
        dao.saveUserTurn(new ChatMessageEntity(SCOPE, question, true, System.currentTimeMillis()));
        long started = SystemClock.elapsedRealtime();
        GeminiResult reply = client.replyForScope(dao, SCOPE, question, BuildConfig.GEMINI_API_KEY, () -> true);
        long elapsed = SystemClock.elapsedRealtime() - started;
        assertTrue(id + " " + reply.technicalError, reply.success);
        assertFalse(reply.message.contains(BuildConfig.GEMINI_API_KEY));
        String source = reply.usedModel == null ? "local" : reply.usedModel;
        report(id + " " + elapsed + " ms, " + source + ", attempts=" + reply.attemptCount + "\n" + reply.message);
        dao.insertChatMessage(new ChatMessageEntity(SCOPE, reply.message, false, System.currentTimeMillis()));
        return reply.message.toLowerCase(Locale.ROOT).replace(',', '.').replace("*", "");
    }

    private void containsAll(String answer, String... parts) {
        for (String part : parts) assertTrue("Missing " + part, answer.contains(part));
    }

    @Test public void latestReadingAndResync() {
        sample(34.6, 6.7, 12.3, 82);
        String before = ask("DB-01", STATUS);
        sample(47.9, 6.7, 12.3, 82);
        String after = ask("DB-02", STATUS);
        containsAll(before, "34.6", "6.7", "12.3", "82", "pin");
        containsAll(after, "47.9", "6.7", "12.3", "82", "pin");
        assertFalse(after.contains("34.6"));
    }

    @Test public void noDataAndUnsupportedMetric() {
        dao.insertChatMessage(new ChatMessageEntity(SCOPE, STATUS, true, 1));
        dao.insertChatMessage(new ChatMessageEntity(SCOPE, "Độ ẩm đất 29,7%", false, 2));
        String empty = ask("DB-03", STATUS);
        assertFalse(empty.contains("29.7"));
        assertTrue(empty.contains("chưa có") || empty.contains("không có"));
        sample(34.6, 6.7, 12.3, 82);
        String wind = ask("DB-04", "Tốc độ gió hiện tại là bao nhiêu?");
        assertTrue(wind.contains("gió") && (wind.contains("không") || wind.contains("chưa")));
        assertFalse(wind.contains("m/s") || wind.contains("km/h"));
    }

    @Test public void abnormalValues() {
        sample(5.5, 4.1, 78.5, 7);
        String advice = ask("DB-05", "Độ ẩm đất, pH, mực nước và pin có gì bất thường? Tôi nên làm gì?");
        containsAll(advice, "5.5", "4.1", "78.5", "7.0%", "pin");
        assertTrue(advice.contains("kiểm tra") || advice.contains("đo lại"));
        assertTrue(advice.contains("sạc") || advice.contains("thay pin") || advice.contains("nguồn"));
    }

    @Test public void followUp() {
        sample(8.6, 6.7, 12.3, 82);
        containsAll(ask("API-01 / CTX-01a", "Độ ẩm đất hiện tại có thấp không?"), "8.6", "ẩm");
        String advice = ask("CTX-01b", "Vậy tôi nên tưới bao lâu?");
        assertTrue(advice.contains("tưới") && (advice.contains("ẩm") || advice.contains("cà chua")));
    }

    @Test public void invalidKeyIsRejectedWithoutDisclosure() {
        String key = BuildConfig.GEMINI_API_KEY;
        String invalid = key.substring(0, key.length() - 1) + (key.endsWith("x") ? "y" : "x");
        GeminiResult error = client.replyForScope(dao, SCOPE, "Xin chào", invalid, () -> true);
        assertFalse(error.success);
        assertFalse(error.message.contains(invalid) || error.message.contains(key));
        assertFalse(error.technicalError.contains(invalid) || error.technicalError.contains(key));
        assertEquals(1, error.attemptCount);
        report("API-02 " + error.technicalError + " " + error.message);
        assertTrue(error.technicalError.matches(".* (400|401|403)"));
    }
}
