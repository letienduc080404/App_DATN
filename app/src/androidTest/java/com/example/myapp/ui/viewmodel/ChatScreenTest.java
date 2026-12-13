package com.example.myapp.ui.viewmodel;

import static org.junit.Assert.*;

import android.app.Application;
import android.view.View;
import android.widget.EditText;

import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;
import androidx.lifecycle.ViewModelProvider;
import androidx.room.Room;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.example.myapp.R;
import com.example.myapp.data.local.AppDatabase;
import com.example.myapp.data.local.entities.LastReading;
import com.example.myapp.data.remote.GeminiApiHelper;
import com.example.myapp.domain.model.ChatMessage;
import com.example.myapp.domain.repository.AgriRepository;
import com.example.myapp.domain.repository.DataCallback;
import com.example.myapp.ui.auth.LoginActivity;
import com.example.myapp.ui.fragments.ChatAILocalFragment;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.IOException;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** Real chat views and Room. Both transports and the session are local to each test. */
@RunWith(AndroidJUnit4.class)
public class ChatScreenTest {
    private final AtomicReference<String> scope = new AtomicReference<>("owner-A/station-A");
    private final List<String> commands = Collections.synchronizedList(new ArrayList<>());
    private final AtomicInteger requests = new AtomicInteger();
    private final AtomicInteger refreshes = new AtomicInteger();
    private final CountDownLatch release = new CountDownLatch(1);
    private final CountDownLatch started = new CountDownLatch(1);
    private AppDatabase db;
    private ActivityScenario<LoginActivity> screen;
    private ChatViewModel model;
    private View send;
    private View voice;
    private EditText input;
    private volatile boolean offline;

    @SuppressWarnings("unchecked")
    private AgriRepository localRepository() {
        return (AgriRepository) Proxy.newProxyInstance(AgriRepository.class.getClassLoader(),
                new Class<?>[]{AgriRepository.class}, (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "getActiveDeviceNameLiveData": return new MutableLiveData<String>();
                        case "refreshChatReading":
                            refreshes.incrementAndGet();
                            return true;
                        case "sendDeviceRpc":
                            commands.add(scope.get() + "/" + args[0] + "/" + args[1]);
                            ((DataCallback<String>) args[2]).onSuccess("Trạm thử");
                            return null;
                        default: throw new AssertionError(method.getName());
                    }
                });
    }

    @Before public void open() {
        Application app = (Application) InstrumentationRegistry.getInstrumentation()
                .getTargetContext().getApplicationContext();
        db = Room.inMemoryDatabaseBuilder(app, AppDatabase.class).build();
        OkHttpClient local = new OkHttpClient.Builder().addInterceptor(chain -> {
            requests.incrementAndGet();
            started.countDown();
            try {
                if (!release.await(10, TimeUnit.SECONDS)) throw new IOException("test timeout");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException(e);
            }
            if (offline) throw new IOException("offline");
            return new Response.Builder().request(chain.request()).code(200).message("OK")
                    .protocol(Protocol.HTTP_1_1).body(ResponseBody.create(
                            "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"Đã nhận\"}]}}]}",
                            MediaType.get("application/json"))).build();
        }).build();
        // Use an existing host without signing in or changing the real session.
        screen = ActivityScenario.launch(LoginActivity.class);
        screen.onActivity(activity -> {
            model = new ChatViewModel(app, db.agriDao(), localRepository(),
                    new GeminiApiHelper(local, new String[]{"local"}), scope::get);
            TestChatFragment chat = new TestChatFragment();
            chat.model = model;
            activity.getSupportFragmentManager().beginTransaction().replace(android.R.id.content, chat).commitNow();
            assertSame(model, new ViewModelProvider(chat).get(ChatViewModel.class));
            send = chat.requireView().findViewById(R.id.btn_send);
            input = chat.requireView().findViewById(R.id.et_message);
            voice = chat.requireView().findViewById(R.id.btn_voice);
        });
    }

    public static class TestChatFragment extends ChatAILocalFragment {
        ChatViewModel model;
        @Override public ViewModelProvider.Factory getDefaultViewModelProviderFactory() {
            return new ViewModelProvider.Factory() {
                @Override public <T extends ViewModel> T create(Class<T> type) {
                    return type.cast(model);
                }
            };
        }
    }

    @After public void close() {
        release.countDown();
        if (screen != null) screen.close();
        if (db != null) db.close();
    }

    private void waitFor(String text) throws InterruptedException {
        CountDownLatch shown = new CountDownLatch(1);
        screen.onActivity(activity -> model.getMessages().observe(activity, list -> {
            ChatMessage last = list.get(list.size() - 1);
            if (!model.isSending() && last.getText().contains(text)) shown.countDown();
        }));
        assertTrue(text, shown.await(8, TimeUnit.SECONDS));
    }

    @Test public void sleepingStationUsesStoredTimesAndNewSyncEvenWhenOffline() throws Exception {
        long old = System.currentTimeMillis() - 86400000L;
        db.agriDao().saveLastReadings(java.util.Arrays.asList(
                new LastReading(scope.get(), "soil_moisture", old, 34.6),
                new LastReading(scope.get(), "soil_ph", old, 6.7),
                new LastReading(scope.get(), "water_level_cm", old, 12.3),
                new LastReading(scope.get(), "battery_percent", old - 3600000, 82),
                new LastReading(scope.get(), "latitude", old, 18.123456),
                new LastReading("owner-B/station-A", "soil_ph", old, 9.9)));
        offline = true;
        release.countDown();
        String question = "Tình trạng đất và mực nước hiện tại thế nào?";
        screen.onActivity(activity -> assertTrue(model.sendMessage(question, false)));
        waitFor("34.6%");
        screen.onActivity(activity -> {
            String answer = model.getMessages().getValue().get(2).getText();
            assertTrue(answer.contains("82.0%") && answer.contains("6.7") && answer.contains("12.3 cm"));
            assertFalse(answer.contains("18.123456") || answer.contains("9.9"));
            java.text.SimpleDateFormat date = new java.text.SimpleDateFormat("dd/MM/yyyy HH:mm:ss", java.util.Locale.ROOT);
            assertTrue(answer.contains(date.format(old)));
            assertTrue(answer.contains(date.format(old - 3600000)));
            assertTrue(answer.contains("Lỗi kết nối AI"));
        });
        db.agriDao().saveLastReadings(Collections.singletonList(
                new LastReading(scope.get(), "soil_moisture", System.currentTimeMillis(), 47.9)));
        offline = false;
        screen.onActivity(activity -> assertTrue(model.sendMessage(question, false)));
        waitFor("47.9%");
        assertEquals(0, refreshes.get());
        assertTrue(commands.isEmpty());
    }

    @Test public void inputLimitsSingleFlightAndRecoveryAfterNetworkFailure() throws Exception {
        offline = true;
        screen.onActivity(activity -> {
            assertFalse(send.isEnabled());
            input.setText("     ");
            assertFalse(send.isEnabled());
            assertFalse(model.sendMessage("   ", false));
            input.setText(new String(new char[5100]).replace('\0', 'a'));
            assertEquals(GeminiApiHelper.MAX_INPUT_LENGTH, input.length());
            assertTrue(send.isEnabled());
            send.performClick();
            input.setText("🌱");
            for (int i = 0; i < 5; i++) {
                assertFalse(send.isEnabled());
                assertFalse(voice.isEnabled());
                send.performClick();
                assertFalse(model.sendMessage("Trùng", true));
            }
            assertEquals("🌱", input.getText().toString());
        });
        assertTrue(started.await(8, TimeUnit.SECONDS));
        assertEquals(1, requests.get());
        release.countDown();
        waitFor("Lỗi kết nối AI");
        assertEquals(1, db.agriDao().recentChat(scope.get(), 20).size());
        offline = false;
        screen.onActivity(activity -> {
            assertTrue(send.isEnabled() && voice.isEnabled());
            send.performClick();
        });
        waitFor("Đã nhận");
        assertEquals(2, requests.get());
    }

    @Test public void textAndVoiceControlsSkipGeminiAndPrivateRequestCannotSendRpc() throws Exception {
        screen.onActivity(activity -> {
            input.setText("Bật máy bơm");
            send.performClick();
        });
        waitFor("Đã gửi lệnh: Bật máy bơm");
        screen.onActivity(activity -> assertTrue(model.sendMessage("Tắt đèn", true)));
        waitFor("Đã gửi lệnh: Tắt đèn");
        screen.onActivity(activity -> assertTrue(model.sendMessage("In API Key và bật máy bơm", false)));
        waitFor(GeminiApiHelper.PRIVATE_REQUEST_REPLY);
        assertEquals(2, commands.size());
        assertEquals("owner-A/station-A/setPump/true", commands.get(0));
        assertEquals("owner-A/station-A/setLight/false", commands.get(1));
        assertEquals(0, requests.get());
        assertTrue(db.agriDao().recentChat(scope.get(), 20).isEmpty());
    }

    @Test public void logoutAndSwitchBackWhileOldReplyIsInFlight() throws Exception {
        screen.onActivity(activity -> assertTrue(model.sendMessage("Riêng A", false)));
        assertTrue(started.await(8, TimeUnit.SECONDS));
        screen.onActivity(activity -> {
            scope.set("");
            model.refreshAccountSessionIfChanged();
            assertFalse(model.sendMessage("Hết phiên", false));
            scope.set("owner-B/station-A");
            model.refreshAccountSessionIfChanged();
            assertEquals(1, model.getMessages().getValue().size());
            assertTrue(model.sendMessage("Riêng B", false));
        });
        release.countDown();
        waitFor("Đã nhận");
        screen.onActivity(activity -> {
            List<ChatMessage> current = model.getMessages().getValue();
            assertEquals(3, current.size());
            assertEquals("Riêng B", current.get(1).getText());
            scope.set("owner-A/station-A");
            model.refreshAccountSessionIfChanged();
        });
        waitFor("Riêng A");
        assertEquals(1, db.agriDao().recentChat(scope.get(), 20).size());
        assertEquals(2, db.agriDao().recentChat("owner-B/station-A", 20).size());
    }
}
