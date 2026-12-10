package com.example.myapp.ui.auth;

import android.content.Intent;
import android.os.Bundle;
import android.widget.ArrayAdapter;
import android.view.View;
import com.example.myapp.R;
import com.example.myapp.databinding.ActivityDeviceSelectionBinding;
import com.example.myapp.ui.device.DevicePageInsets;
import androidx.appcompat.app.AppCompatActivity;
import com.example.myapp.MainActivity;
import com.example.myapp.data.remote.ApiClient;
import com.example.myapp.data.remote.ThingsBoardApi;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import retrofit2.Call;
import retrofit2.Callback;
import retrofit2.Response;

/** Lists only devices authorized by ThingsBoard; no old-server device IDs are assumed. */
public class DeviceSelectionActivity extends AppCompatActivity {
    public static final String OPEN_CONFIG = "open_device_config";
    private final List<String> ids = new ArrayList<>(), names = new ArrayList<>();
    private ArrayAdapter<String> adapter;
    private ActivityDeviceSelectionBinding binding;
    private ThingsBoardApi api;
    private Call<JsonObject> currentCall;
    private String customerId;
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        binding = ActivityDeviceSelectionBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        DevicePageInsets.apply(binding.getRoot());
        binding.header.pageTitle.setText(R.string.device_picker_title);
        binding.header.pageSubtitle.setVisibility(View.GONE);
        adapter = new ArrayAdapter<>(this, R.layout.item_station_choice, R.id.station_name, names);
        binding.stationList.setAdapter(adapter);
        binding.returnToLogin.setOnClickListener(v -> {
            com.example.myapp.data.local.SessionManager.getInstance(this).clearSession();
            startActivity(new Intent(this, LoginActivity.class));
            finish();
        });
        binding.stationList.setOnItemClickListener((parent, view, position, id) -> {
            com.example.myapp.data.repository.AgriRepositoryImpl.getInstance(this).selectActiveDevice(
                    new com.example.myapp.domain.model.DeviceStatus(ids.get(position), names.get(position), "", -1, false, 0, 0));
            Intent intent = new Intent(this, MainActivity.class);
            intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
            if (getIntent().getBooleanExtra(OPEN_CONFIG, false)) {
                startActivities(new Intent[]{intent, new Intent(this,
                        com.example.myapp.ui.device.DeviceConfigActivity.class)});
            } else {
                startActivity(intent);
            }
            finish();
        });
        api = ApiClient.getClient(this).create(ThingsBoardApi.class);
        currentCall = api.getCurrentUser();
        currentCall.enqueue(new Callback<JsonObject>() {
            public void onResponse(Call<JsonObject> call, Response<JsonObject> response) {
                if (isFinishing() || isDestroyed()) return;
                try {
                    if (!response.isSuccessful() || response.body() == null) throw new IllegalStateException();
                    JsonObject user = response.body();
                    String role = user.get("authority").getAsString();
                    if ("CUSTOMER_USER".equals(role)) customerId = user.getAsJsonObject("customerId").get("id").getAsString();
                    else if (!"TENANT_ADMIN".equals(role)) {
                        showResult("Dùng tài khoản tenant/customer sở hữu trạm; không dùng tài khoản quản trị hệ thống."); return;
                    }
                    loadPage(0);
                } catch (RuntimeException e) { showResult("Không đọc được quyền tài khoản. Vui lòng đăng nhập lại."); }
            }
            public void onFailure(Call<JsonObject> call, Throwable t) { failed(call); }
        });
    }
    private void loadPage(int page) {
        currentCall = customerId == null ? api.getTenantDevices(100, page) : api.getCustomerDevices(customerId, 100, page);
        currentCall.enqueue(new Callback<JsonObject>() {
            public void onResponse(Call<JsonObject> call, Response<JsonObject> response) {
                if (isFinishing() || isDestroyed()) return;
                try {
                    if (!response.isSuccessful() || response.body() == null) throw new IllegalStateException();
                    for (com.google.gson.JsonElement element : response.body().getAsJsonArray("data")) {
                        JsonObject device = element.getAsJsonObject();
                        ids.add(device.getAsJsonObject("id").get("id").getAsString());
                        names.add(device.get("name").getAsString());
                    }
                    adapter.notifyDataSetChanged();
                    if (!names.isEmpty()) binding.pickerMessage.setVisibility(View.GONE);
                    if (response.body().has("hasNext") && response.body().get("hasNext").getAsBoolean()) loadPage(page + 1);
                    else showResult(null);
                } catch (RuntimeException e) { showResult("Không tải được danh sách trạm từ server."); }
            }
            public void onFailure(Call<JsonObject> call, Throwable t) { failed(call); }
        });
    }
    private void showResult(String error) {
        binding.pickerProgress.setVisibility(View.GONE);
        boolean empty = names.isEmpty();
        binding.pickerMessage.setVisibility(empty ? View.VISIBLE : View.GONE);
        binding.emptyIcon.setVisibility(empty ? View.VISIBLE : View.GONE);
        binding.stationList.setVisibility(empty ? View.GONE : View.VISIBLE);
        binding.header.pageSubtitle.setVisibility(View.VISIBLE);
        binding.header.pageSubtitle.setText(error != null && !empty ? error
                : error != null ? getString(R.string.device_picker_title_error)
                : getString(R.string.device_picker_count, names.size()));
        if (empty) binding.pickerStatus.setText(error == null ? getString(R.string.device_picker_empty) : error);
    }

    private void failed(Call<?> call) {
        if (!call.isCanceled() && !isDestroyed()) showResult("Mất kết nối. Về đăng nhập để kiểm tra URL server và thử lại.");
    }
    @Override protected void onDestroy() { if (currentCall != null) currentCall.cancel(); super.onDestroy(); }
}
