package com.example.myapp;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.*;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;
import com.example.myapp.data.local.ServerSettings;
import com.example.myapp.ui.auth.DeviceSelectionActivity;
import com.example.myapp.ui.device.DeviceConfigActivity;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

/** Opt-in test against an assigned disposable station with a companion device simulator. */
@RunWith(AndroidJUnit4.class)
public class DeviceControlTest {
    private final Instrumentation driver = InstrumentationRegistry.getInstrumentation();
    private Activity screen;
    private void waitFor(String description, BooleanSupplier condition) {
        AtomicBoolean passed = new AtomicBoolean(false);
        for (int n = 0; n < 180; n++) {
            driver.runOnMainSync(() -> passed.set(condition.getAsBoolean()));
            if (passed.get()) return;
            SystemClock.sleep(250);
        }
        String[] diagnostic={""};
        driver.runOnMainSync(()->{
            if(screen!=null && screen.findViewById(R.id.config_status) instanceof TextView)
                diagnostic[0]="; status="+((TextView)screen.findViewById(R.id.config_status)).getText()
                        +", foreground="+screen.hasWindowFocus();
        });
        fail(description + diagnostic[0]);
    }
    private void screen(Class<? extends Activity> type) {
        waitFor(type.getSimpleName(), () -> {
            for (Activity activity : ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)) {
                if (type.isInstance(activity)) { screen = activity; return true; }
            }
            return false;
        });
    }
    private <T extends View> T find(View view, Class<T> type, String text) {
        if (type.isInstance(view) && (text == null || view instanceof TextView
                && text.contentEquals(((TextView)view).getText()))) return type.cast(view);
        if (view instanceof ViewGroup) {
            ViewGroup parent=(ViewGroup)view;
            for (int i=0;i<parent.getChildCount();i++) {
                T found=find(parent.getChildAt(i),type,text);
                if (found!=null) return found;
            }
        }
        return null;
    }
    @Test public void stationSyncsWithThingsBoard() {
        String name=InstrumentationRegistry.getArguments().getString("testStation","");
        String id=InstrumentationRegistry.getArguments().getString("testStationId","");
        assumeTrue(name.matches("Agri-control-test-[0-9a-f]{10}") && !id.isEmpty());
        Context context=driver.getTargetContext();
        ServerSettings settings=new ServerSettings(context);
        String originalId=settings.getDeviceId();
        String originalName=settings.getDeviceName();
        try {
            driver.startActivitySync(new Intent(context, DeviceSelectionActivity.class)
                    .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
            screen(DeviceSelectionActivity.class);
            waitFor("Test station is assigned", () -> {
                ListView list=find(screen.getWindow().getDecorView(),ListView.class,null);
                if(list==null) return false;
                for(int i=0; i<list.getCount();i++) if(name.equals(list.getItemAtPosition(i))) {
                    list.performItemClick(list.getChildAt(i),i,list.getItemIdAtPosition(i)); return true;
                }
                return false;
            });
            screen(MainActivity.class);
            assertEquals(id,settings.getDeviceId());
            driver.runOnMainSync(()->screen.findViewById(R.id.btn_device_config).performClick());
            screen(DeviceConfigActivity.class);
            View root=screen.getWindow().getDecorView();
            EditText interval=root.findViewWithTag("send_interval_sec");
            waitFor("Read dashboard value 15", () -> "15".contentEquals(interval.getText())
                    && find(root,Button.class,"Lưu cấu hình").isEnabled());
            driver.runOnMainSync(()->{
                interval.setText("21");
                find(root,Spinner.class,null).setSelection(1);
                ((EditText)root.findViewWithTag("sleep_time_sec")).setText("42");
                find(root,Button.class,"Lưu cấu hình").performClick();
            });
            waitFor("Receive dashboard change and independent device acknowledgement",
                    ()-> "34".contentEquals(interval.getText()) && find(root,TextView.class,
                            "5–3600 · mặc định 5\nBo xác nhận gần nhất: 21")!=null);
            driver.runOnMainSync(()->{
                com.google.android.material.tabs.TabLayout tabs=root.findViewById(R.id.config_tabs);
                tabs.selectTab(tabs.getTabAt(1));
            });
            waitFor("Comparison separates firmware, saved and reported values", () ->
                    find(root,TextView.class,"Mặc định: 5\nĐã lưu trên ThingsBoard: 34\nBo đã báo: 21")!=null
                    && root.findViewById(R.id.comparison).isShown());
            driver.runOnMainSync(()->{
                com.google.android.material.tabs.TabLayout tabs=root.findViewById(R.id.config_tabs);
                tabs.selectTab(tabs.getTabAt(0));
            });
            waitFor("Default button ready", ()->root.findViewById(R.id.use_defaults).isEnabled());
            driver.runOnMainSync(()->root.findViewById(R.id.use_defaults).performClick());
            waitFor("All defaults prepared", ()->"5".contentEquals(interval.getText())
                    && root.findViewById(R.id.save).isEnabled());
            driver.runOnMainSync(()->root.findViewById(R.id.save).performClick());
            waitFor("Virtual device acknowledged all settings", ()->
                    find(root,TextView.class,"Giá trị gần nhất bo báo khớp với cấu hình đã lưu.")!=null);
        } finally {
            if(originalId.isEmpty()) settings.clearSelectedDevice();
            else settings.selectDevice(originalId,originalName);
        }
    }
}
