package com.example.myapp.data.repository;

import android.content.Context;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.Transformations;
import com.example.myapp.data.local.*;
import com.example.myapp.data.local.dao.AgriDao;
import com.example.myapp.data.local.entities.*;
import com.example.myapp.data.remote.*;
import com.example.myapp.domain.model.*;
import com.example.myapp.domain.repository.*;
import com.google.gson.JsonObject;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import retrofit2.Response;

/** ThingsBoard is authoritative. Room holds a bounded, per-server/user/device offline cache. */
public class AgriRepositoryImpl implements AgriRepository {
    private static AgriRepositoryImpl instance;
    private static final ExecutorService SYNC_EXECUTOR = Executors.newSingleThreadExecutor();
    private final Context context;
    private final String scope, deviceId, deviceName;
    private final AppDatabase db;
    private final AgriDao dao;
    private final MutableLiveData<String> error = new MutableLiveData<>();
    private final MutableLiveData<String> syncStatus = new MutableLiveData<>("Dữ liệu lưu trên máy");
    private final AtomicBoolean syncing = new AtomicBoolean(false);

    private AgriRepositoryImpl(Context context, String scope) {
        this.context = context.getApplicationContext(); this.scope = scope;
        ServerSettings settings = new ServerSettings(context);
        deviceId = settings.getDeviceId(); deviceName = settings.getDeviceName();
        db = AppDatabase.getDatabase(context); dao = db.agriDao();
    }
    public static synchronized AgriRepositoryImpl getInstance(Context context) {
        String scope = SessionManager.getInstance(context).getCacheScope();
        if (instance == null || !scope.equals(instance.scope)) instance = new AgriRepositoryImpl(context, scope);
        return instance;
    }
    private boolean currentSession() {
        SessionManager session = SessionManager.getInstance(context);
        return session.isLoggedIn() && scope.equals(session.getCacheScope());
    }
    public boolean syncDataSync() {
        if (!currentSession() || deviceId.isEmpty()) return false;
        if (!syncing.compareAndSet(false, true)) return false;
        syncStatus.postValue("Đang đồng bộ");
        try {
            ThingsBoardApi api = ApiClient.getClient(context).create(ThingsBoardApi.class);
            Response<JsonObject> response = api.getLatestTelemetry("DEVICE", deviceId, TelemetrySnapshot.KEYS).execute();
            if (!currentSession()) return false;
            if (!response.isSuccessful() || response.body() == null) {
                throw new IllegalStateException("Không lấy được dữ liệu (HTTP " + response.code() + ").");
            }
            TelemetrySnapshot sample = new TelemetrySnapshot(response.body());
            if (sample.timestamp <= 0) {
                syncStatus.postValue("Server chưa có dữ liệu trạm");
                error.postValue("Trạm chưa gửi dữ liệu. Dữ liệu lưu trước đó, nếu có, chỉ là bản đệm.");
                return true;
            }
            if (sample.timestamp > System.currentTimeMillis() + 300000) {
                throw new IllegalStateException("Thời gian thiết bị ở tương lai. Kiểm tra đồng hồ trạm.");
            }
            db.runInTransaction(() -> {
                // Replace cached snapshots created by an older parser; source timestamps may be corrected backwards.
                dao.deleteAllSensorData();
                dao.insertSensorData(new SensorDataEntity(sample.timestamp, sample.temperature, sample.humidity,
                        sample.ph, sample.nitrogen, sample.phosphorus, sample.potassium, sample.water, sample.ec));
                dao.pruneSensorHistory();
                dao.deleteAllDevices();
                if (sample.latitude != null && sample.longitude != null) {
                    dao.insertDevice(new DeviceEntity(deviceName, sample.battery == null ? -1 : (int)Math.round(sample.battery),
                            System.currentTimeMillis() - sample.timestamp <= 900000, sample.latitude, sample.longitude));
                }
                // Current firmware alert snapshot, not a fabricated alarm history.
                dao.deleteAllAlerts();
                addAlert(sample, "water_wire_broken", "Đứt dây cảm biến nước", "Kiểm tra dây tín hiệu cảm biến mực nước.", "DANGER");
                addAlert(sample, "water_sensor_fault", "Lỗi cảm biến nước", "Số đo mực nước không đáng tin cậy.", "DANGER");
                addAlert(sample, "alert_moisture_low", "Độ ẩm đất thấp", "Thiết bị báo độ ẩm thấp hơn ngưỡng cấu hình.", "WARNING");
                addAlert(sample, "alert_ph", "pH ngoài ngưỡng", "Thiết bị báo pH ngoài ngưỡng cấu hình.", "WARNING");
                addAlert(sample, "alert_battery_low", "Pin trạm thấp", "Thiết bị báo pin thấp hơn ngưỡng cấu hình.", "WARNING");
            });
            syncStatus.postValue(System.currentTimeMillis() - sample.timestamp > 900000
                    ? "Đã kết nối · số đo đã cũ" : "Đã đồng bộ từ server");
            return true;
        } catch (Exception e) {
            syncStatus.postValue("Chưa đồng bộ · dùng bản đệm");
            error.postValue(e instanceof IllegalStateException ? e.getMessage()
                    : "Không đồng bộ được. Kiểm tra mạng/server; đang hiển thị bản đệm nếu có.");
            return false;
        } finally { syncing.set(false); }
    }
    private void addAlert(TelemetrySnapshot sample, String key, String title, String message, String priority) {
        if (!sample.alert(key)) return;
        String date = new java.text.SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale.getDefault()).format(new Date(sample.timestamp(key)));
        dao.insertAlert(new AlertEntity(title, message, priority, date));
    }
    public void syncDataFromThingsBoard() { SYNC_EXECUTOR.execute(this::syncDataSync); }
    public LiveData<String> getSyncStatus() { return syncStatus; }
    public LiveData<String> getErrorEvent() { return error; }
    private static double value(Double value) { return value == null ? Double.NaN : value; }
    public LiveData<SensorData> getLatestSensorData() {
        return Transformations.map(dao.getLatestSensorData(), e -> {
            if (e == null) return null;
            SensorData model = new SensorData(value(e.temperature), value(e.humidity), value(e.phValue),
                    value(e.nitrogen), value(e.phosphorus), value(e.potassium), value(e.waterLevel), value(e.ecValue));
            model.setTimestamp(e.timestamp);
            return model;
        });
    }
    public LiveData<List<AlertMessage>> getAllAlerts() {
        return Transformations.map(dao.getAllAlerts(), rows -> {
            List<AlertMessage> out = new ArrayList<>();
            for (AlertEntity row : rows) {
                AlertMessage.Priority priority;
                try { priority = AlertMessage.Priority.valueOf(row.priority); }
                catch (RuntimeException e) { priority = AlertMessage.Priority.INFO; }
                out.add(new AlertMessage(row.title, row.content, priority, row.timestamp));
            }
            return out;
        });
    }
    public LiveData<List<DeviceStatus>> getAllDevices() {
        return Transformations.map(dao.getAllDevices(), rows -> {
            List<DeviceStatus> out = new ArrayList<>();
            for (DeviceEntity row : rows) out.add(new DeviceStatus(row.name, row.battery, row.isActive, row.latitude, row.longitude));
            return out;
        });
    }
    public void getDashboardData(DataCallback<SensorData> callback) { callback.onError("Sử dụng LiveData cho dữ liệu đệm."); }
    public void getAlerts(DataCallback<List<AlertMessage>> callback) { callback.onError("Sử dụng LiveData cho cảnh báo."); }
    public void getDevices(DataCallback<List<DeviceStatus>> callback) { callback.onError("Sử dụng LiveData cho vị trí."); }
    public void injectMockAdminData() { throw new UnsupportedOperationException("Không nạp dữ liệu giả vào server chính."); }
}
