package com.example.myapp;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.widget.TextView;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;

import com.example.myapp.data.local.ServerSettings;
import com.example.myapp.data.local.SessionManager;
import com.example.myapp.ui.auth.DeviceSelectionActivity;
import com.example.myapp.ui.auth.LoginActivity;
import com.example.myapp.ui.auth.RegisterActivity;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

/** Opt-in live UI regression. Supply a fresh test email and route port 9091 via adb reverse. */
@RunWith(AndroidJUnit4.class)
public class SharedAccountTest {
    private final Instrumentation driver = InstrumentationRegistry.getInstrumentation();

    private Activity screen(Class<? extends Activity> type) {
        for (int attempt = 0; attempt < 100; attempt++) {
            AtomicReference<Activity> found = new AtomicReference<>();
            driver.runOnMainSync(() -> {
                for (Activity activity : ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)) {
                    if (type.isInstance(activity)) found.set(activity);
                }
            });
            if (found.get() != null) return found.get();
            SystemClock.sleep(200);
        }
        throw new AssertionError("Expected screen " + type.getSimpleName());
    }

    private void enter(Activity page, int id, String text) {
        driver.runOnMainSync(() -> ((TextView) page.findViewById(id)).setText(text));
    }

    private void click(Activity page, int id) {
        driver.runOnMainSync(() -> page.findViewById(id).performClick());
    }

    @Test public void sharedAccountHasNoStation() {
        Bundle args = InstrumentationRegistry.getArguments();
        String email = args.getString("testEmail", "");
        String password = args.getString("testPassword", "");
        assumeTrue(email.endsWith("@example.com") && password.length() >= 10);
        Context context = driver.getTargetContext();
        ServerSettings settings = new ServerSettings(context);
        String original = settings.getUrl();
        boolean localSignup = !"login".equals(args.getString("mode"));
        try {
            if (localSignup) settings.setUrl("http://127.0.0.1:9091/");
            SessionManager.getInstance(context).clearSession();
            driver.startActivitySync(new Intent(context, LoginActivity.class)
                    .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
            Activity login = screen(LoginActivity.class);
            if (localSignup) {
                click(login, R.id.tv_go_register);
                Activity form = screen(RegisterActivity.class);
                enter(form, R.id.et_email, email);
                enter(form, R.id.et_password, password);
                enter(form, R.id.et_confirm_password, password);
                click(form, R.id.btn_register);
                login = screen(LoginActivity.class);
                assertEquals(email, ((TextView) login.findViewById(R.id.et_email)).getText().toString());
            } else {
                enter(login, R.id.et_email, email);
            }
            enter(login, R.id.et_password, password);
            click(login, R.id.btn_login);
            Activity picker = screen(DeviceSelectionActivity.class);
            for (int attempt = 0; attempt < 100; attempt++) {
                AtomicReference<Boolean> empty = new AtomicReference<>(false);
                driver.runOnMainSync(() -> {
                    java.util.ArrayList<android.view.View> matches = new java.util.ArrayList<>();
                    picker.getWindow().getDecorView().findViewsWithText(matches,
                            "Tài khoản chưa có thiết bị được cấp quyền.", android.view.View.FIND_VIEWS_WITH_TEXT);
                    empty.set(!matches.isEmpty());
                });
                if (empty.get()) {
                    assertTrue(SessionManager.getInstance(context).isLoggedIn());
                    assertEquals("", settings.getDeviceId());
                    return;
                }
                SystemClock.sleep(200);
            }
            fail("Empty station list was not displayed");
        } finally {
            if (!settings.getUrl().equals(original)) {
                SessionManager.getInstance(context).clearSession();
                settings.setUrl(original);
            }
        }
    }
}
