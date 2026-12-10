package com.example.myapp.ui.device;

import android.os.Bundle;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.View;
import android.widget.*;
import androidx.appcompat.app.AppCompatActivity;
import com.example.myapp.R;
import com.example.myapp.databinding.ActivityDeviceConfigBinding;
import com.example.myapp.databinding.ItemDeviceConfigFieldBinding;
import com.example.myapp.ui.auth.DeviceSelectionActivity;
import com.google.android.material.tabs.TabLayout;

import com.example.myapp.data.local.ServerSettings;
import com.example.myapp.data.local.SessionManager;
import com.example.myapp.data.remote.ApiClient;
import com.example.myapp.data.remote.DeviceConfig;
import com.example.myapp.data.remote.ThingsBoardApi;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import retrofit2.Response;

public class DeviceConfigActivity extends AppCompatActivity {
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Map<String, EditText> inputs = new LinkedHashMap<>();
    private final Map<String, LinearLayout> rows = new LinkedHashMap<>();
    private final Map<String, TextView> reports = new LinkedHashMap<>();
    private final Runnable refresh = () -> load(false);
    private Spinner modes;
    private TextView modeReport, status;
    private Button save, reload;
    private String deviceId, accountScope;
    private ThingsBoardApi api;
    private DeviceConfig baseline;
    private ActivityDeviceConfigBinding binding;
    private final Map<String, TextView> referenceViews = new LinkedHashMap<>();
    private Map<String, String> expectedReport;
    private boolean includeInactiveDefaults;
    private boolean busy, writing, visible;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        ServerSettings settings = new ServerSettings(this);
        deviceId = settings.getDeviceId();
        SessionManager session = SessionManager.getInstance(this);
        if (deviceId.isEmpty() || !session.isLoggedIn()) { finish(); return; }
        accountScope = session.getCacheScope();
        api = ApiClient.getClient(this).create(ThingsBoardApi.class);

        binding = ActivityDeviceConfigBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        DevicePageInsets.apply(binding.getRoot());
        binding.header.pageTitle.setText(R.string.device_config_title);
        binding.header.pageSubtitle.setText(settings.getDeviceName());
        binding.header.headerIcon.setVisibility(View.GONE);
        binding.header.closePage.setVisibility(View.VISIBLE);
        binding.header.closePage.setOnClickListener(v -> finish());
        binding.changeDevice.setOnClickListener(v -> startActivity(new Intent(this, DeviceSelectionActivity.class)
                .putExtra(DeviceSelectionActivity.OPEN_CONFIG, true)));
        binding.useDefaults.setOnClickListener(v -> fillDefaults());
        binding.configTabs.addTab(binding.configTabs.newTab().setText(R.string.config_edit));
        binding.configTabs.addTab(binding.configTabs.newTab().setText(R.string.config_compare));
        binding.configTabs.addOnTabSelectedListener(new TabLayout.OnTabSelectedListener() {
            @Override public void onTabSelected(TabLayout.Tab tab) {
                boolean compare = tab.getPosition() == 1;
                binding.comparison.setVisibility(compare ? View.VISIBLE : View.GONE);
                for (View group : new View[]{binding.timingGroup, binding.alarmGroup, binding.gpsGroup})
                    group.setVisibility(compare ? View.GONE : View.VISIBLE);
            }
            @Override public void onTabUnselected(TabLayout.Tab tab) { }
            @Override public void onTabReselected(TabLayout.Tab tab) { }
        });
        addReference(DeviceConfig.MODE, getString(R.string.device_mode_label));
        modes = binding.modes;
        ArrayAdapter<String> options = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item,
                new String[]{"Liên tục", "Sleep · đánh thức bằng PA3 hoặc hẹn giờ", "Stop · thức theo hẹn giờ"});
        options.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        modes.setAdapter(options);
        modeReport = binding.modeReport;
        for (DeviceConfig.Field f : DeviceConfig.FIELDS) {
            addReference(f.key, f.label);
            LinearLayout group = fieldGroup(binding, f.key);
            ItemDeviceConfigFieldBinding row = ItemDeviceConfigFieldBinding.inflate(getLayoutInflater(), group, true);
            EditText input = row.fieldValue;
            input.setId(View.generateViewId());
            row.fieldLabel.setText(f.label);
            row.fieldLabel.setLabelFor(input.getId());
            input.setTag(f.key);
            input.setInputType(InputType.TYPE_CLASS_NUMBER
                    | (f.digits == 0 ? 0 : InputType.TYPE_NUMBER_FLAG_DECIMAL));
            input.setHint(getString(R.string.device_range, f.min, f.max));
            reports.put(f.key, row.fieldReport);
            rows.put(f.key, row.getRoot());
            inputs.put(f.key, input);
        }
        modes.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int index, long id) { showFields(); }
            @Override public void onNothingSelected(AdapterView<?> parent) { }
        });
        status = binding.configStatus;
        save = binding.save;
        reload = binding.reload;
        save.setOnClickListener(v -> write());
        reload.setOnClickListener(v -> load(true));
        enableForm();
        updateReference(null);
    }

    private void addReference(String key, String label) {
        TextView title = new TextView(this);
        title.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleSmall);
        title.setPadding(0, Math.round(16 * getResources().getDisplayMetrics().density), 0, 0);
        title.setText(label);
        binding.comparison.addView(title);
        TextView values = new TextView(this);
        values.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium);
        binding.comparison.addView(values);
        referenceViews.put(key, values);
    }

    private void updateReference(DeviceConfig data) {
        updateReferenceRow(data, DeviceConfig.MODE, "continuous");
        for (DeviceConfig.Field field : DeviceConfig.FIELDS)
            updateReferenceRow(data, field.key, field.defaultValue);
    }

    private void updateReferenceRow(DeviceConfig data, String key, String fallback) {
        referenceViews.get(key).setText(getString(R.string.config_compare_values,
                DeviceConfig.display(key, fallback, ""),
                DeviceConfig.display(key, data == null ? null : data.saved(key), data == null ? "Chưa đọc" : "Chưa lưu"),
                DeviceConfig.display(key, data == null ? null : data.confirmed(key), data == null ? "Chưa đọc" : "Chưa có")));
    }

    private void fillDefaults() {
        includeInactiveDefaults = true;
        expectedReport = null;
        modes.setSelection(DeviceConfig.MODES.indexOf("continuous"));
        for (DeviceConfig.Field f : DeviceConfig.FIELDS) inputs.get(f.key).setText(f.defaultValue);
        showFields();
        setStatus("Đã điền mặc định cho cả ba chế độ. Nhấn Lưu cấu hình để ghi lên ThingsBoard.");
    }

    private LinearLayout fieldGroup(ActivityDeviceConfigBinding binding, String key) {
        switch (key) {
            case "battery_min":
            case "moisture_min":
            case "ph_min":
            case "ph_max": return binding.alarmGroup;
            case "gps_wait_ms": return binding.gpsGroup;
            default: return binding.timingGroup;
        }
    }

    private String mode() { return DeviceConfig.MODES.get(Math.max(0, modes.getSelectedItemPosition())); }
    private void showFields() {
        for (DeviceConfig.Field f : DeviceConfig.FIELDS)
            rows.get(f.key).setVisibility(f.active(mode()) ? View.VISIBLE : View.GONE);
    }
    private void enableForm() {
        boolean editable = baseline != null && !writing;
        modes.setEnabled(editable);
        for (EditText input : inputs.values()) input.setEnabled(editable);
        save.setEnabled(editable && !busy);
        binding.useDefaults.setEnabled(editable && !busy);
        binding.changeDevice.setEnabled(!writing);
        reload.setEnabled(!busy);
    }
    private Map<String, String> form() {
        Map<String, String> form = new LinkedHashMap<>();
        form.put(DeviceConfig.MODE, mode());
        for (Map.Entry<String, EditText> item : inputs.entrySet())
            form.put(item.getKey(), item.getValue().getText().toString());
        return form;
    }
    private boolean edited() {
        if (includeInactiveDefaults) return true;
        if (baseline == null) return false;
        if (!mode().equals(baseline.effective(DeviceConfig.MODE, "continuous"))) return true;
        for (DeviceConfig.Field f : DeviceConfig.FIELDS)
            if (f.active(mode()) && !inputs.get(f.key).getText().toString().equals(baseline.effective(f.key, f.defaultValue)))
                return true;
        return false;
    }
    private void render(DeviceConfig data, boolean discard) {
        updateReference(data);
        boolean replace = discard || !edited();
        if (replace) {
            baseline = data;
            modes.setSelection(Math.max(0, DeviceConfig.MODES.indexOf(data.effective(DeviceConfig.MODE, "continuous"))));
        }
        modeReport.setText(report(data.confirmed(DeviceConfig.MODE)));
        for (DeviceConfig.Field f : DeviceConfig.FIELDS) {
            if (replace) {
                String value = data.effective(f.key, f.defaultValue);
                EditText input = inputs.get(f.key);
                if (!value.contentEquals(input.getText())) input.setText(value);
            }
            reports.get(f.key).setText(getString(R.string.config_field_hint, f.min, f.max, f.defaultValue)
                    + "\n" + report(data.confirmed(f.key)));
        }
        showFields();
    }
    private static String report(String value) {
        return value == null ? "Chưa có xác nhận từ bo." : "Bo xác nhận gần nhất: " + value;
    }
    private void checkTarget() throws IOException {
        SessionManager session = SessionManager.getInstance(this);
        if (!session.isLoggedIn() || !accountScope.equals(session.getCacheScope()))
            throw new IOException("Phiên hoặc trạm đã thay đổi. Hãy mở lại cấu hình.");
    }
    private static void check(Response<?> response) throws IOException {
        if (response.isSuccessful()) return;
        if (response.errorBody() != null) response.errorBody().close();
        throw new IOException(response.code() == 403 ? "Tài khoản chưa có quyền cấu hình trạm này."
                : "ThingsBoard trả về HTTP " + response.code() + ".");
    }
    private JsonArray attributes(String scope) throws IOException {
        Response<JsonArray> response = api.getConfig(deviceId, scope, DeviceConfig.keys()).execute();
        check(response);
        if (response.body() == null) throw new IOException("Thiếu dữ liệu cấu hình từ ThingsBoard.");
        return response.body();
    }
    private DeviceConfig read() throws IOException {
        checkTarget();
        return new DeviceConfig(attributes("SHARED_SCOPE"), attributes("CLIENT_SCOPE"));
    }
    private void load(boolean discard) {
        if (busy || isFinishing() || api == null) return;
        run(null, null, discard);
    }
    private void write() {
        if (busy || baseline == null) return;
        run(baseline, form(), true);
    }
    private void run(DeviceConfig opened, Map<String, String> draft, boolean discard) {
        main.removeCallbacks(refresh);
        busy = true;
        writing = draft != null;
        if (writing) setStatus("Đang lưu trên ThingsBoard…");
        enableForm();
        boolean resetAll = includeInactiveDefaults;
        io.execute(() -> {
            DeviceConfig.SavePlan accepted = null;
            try {
                DeviceConfig latest = read();
                String message = "";
                if (draft != null) {
                    DeviceConfig.SavePlan plan = opened.plan(draft, latest, resetAll);
                    JsonObject patch = plan.changes;
                    if (patch.entrySet().isEmpty()) message = "Cấu hình đã có trên ThingsBoard.";
                    else {
                        checkTarget();
                        check(api.saveConfig(deviceId, patch).execute());
                        message = "ThingsBoard đã lưu. Xem giá trị bo xác nhận khi thiết bị kết nối.";
                    }
                    accepted = plan;
                    latest = read();
                }
                DeviceConfig result = latest;
                String notice = message;
                DeviceConfig.SavePlan saved = accepted;
                main.post(() -> complete(result, notice, discard, saved));
            } catch (IOException | RuntimeException ex) {
                String error = ex instanceof IllegalArgumentException || ex instanceof IOException && ex.getClass() == IOException.class
                        ? ex.getMessage() : "Mất kết nối. Tải lại để kiểm tra giá trị trên ThingsBoard.";
                DeviceConfig.SavePlan saved = accepted;
                main.post(() -> complete(null, error, false, saved));
            }
        });
    }
    private void complete(DeviceConfig result, String notice, boolean discard, DeviceConfig.SavePlan accepted) {
        if (isDestroyed() || isFinishing()) return;
        boolean justWrote = writing;
        busy = false;
        writing = false;
        if (accepted != null) {
            includeInactiveDefaults = false;
            expectedReport = accepted.expected;
        } else if (discard && result != null) {
            includeInactiveDefaults = false;
            expectedReport = null;
        }
        if (result != null) render(result, discard);
        if (result == null) {
            setStatus(accepted == null ? notice : "ThingsBoard đã nhận cấu hình. Chưa đọc được phản hồi của bo, app sẽ thử lại.");
            if (justWrote && accepted == null) binding.configTabs.selectTab(binding.configTabs.getTabAt(0));
        } else if (expectedReport != null && !result.matchesSaved(expectedReport)) {
            expectedReport = null;
            setStatus("Cấu hình đã lưu trên ThingsBoard vừa thay đổi. Xem tab Đối chiếu thông số.");
        } else if (expectedReport != null && !edited()) {
            setStatus(result.matchesReported(expectedReport) ? "Giá trị gần nhất bo báo khớp với cấu hình đã lưu."
                    : "Đã lưu trên ThingsBoard. Đang chờ bo báo giá trị khớp sau khi kết nối.");
        } else if (justWrote || discard || !edited()) {
            setStatus(notice);
        } else if (!includeInactiveDefaults) {
            expectedReport = null;
            setStatus("Thay đổi trên biểu mẫu chưa được lưu.");
        }
        enableForm();
        if (visible) main.postDelayed(refresh, 5000);
    }
    private void setStatus(String message) {
        status.setText(message);
        status.setVisibility(message == null || message.isEmpty() ? View.GONE : View.VISIBLE);
    }

    @Override protected void onResume() {
        super.onResume();
        visible = true;
        load(false);
    }
    @Override protected void onPause() {
        visible = false;
        main.removeCallbacks(refresh);
        super.onPause();
    }
    @Override protected void onDestroy() {
        main.removeCallbacks(refresh);
        io.shutdownNow();
        super.onDestroy();
    }
}
