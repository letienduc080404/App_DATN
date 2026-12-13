package com.example.myapp.data.repository;

import android.content.Context;
import android.util.Log;

import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.Transformations;

import com.example.myapp.data.local.AppDatabase;
import com.example.myapp.data.local.SessionManager;
import com.example.myapp.data.local.dao.AgriDao;
import com.example.myapp.data.local.entities.AlertEntity;
import com.example.myapp.data.local.entities.DeviceEntity;
import com.example.myapp.data.local.entities.LastReading;
import com.example.myapp.data.local.entities.SensorDataEntity;
import com.example.myapp.data.remote.ApiClient;
import com.example.myapp.data.remote.SingleLiveEvent;
import com.example.myapp.data.remote.TelemetrySnapshot;
import com.example.myapp.data.remote.ThingsBoardApi;
import com.example.myapp.data.remote.ThingsBoardParser;
import com.example.myapp.data.worker.CropReviewWorker;
import com.example.myapp.domain.model.AlertMessage;
import com.example.myapp.domain.model.DeviceStatus;
import com.example.myapp.domain.model.SensorData;
import com.example.myapp.domain.repository.AgriRepository;
import com.example.myapp.domain.repository.DataCallback;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

import retrofit2.Response;
import okhttp3.ResponseBody;

/**
 * Triển khai Single Source of Truth: ThingsBoard API -> Room -> UI.
 */
public class AgriRepositoryImpl implements AgriRepository {

    public enum DeviceSyncOutcome {
        SUCCESS_WITH_DEVICES,
        SUCCESS_EMPTY,
        NETWORK_ERROR,
        TIMEOUT,
        API_ERROR,
        SKIPPED
    }

    private static final class DeviceSyncResult {
        final DeviceSyncOutcome outcome;
        final int httpCode;

        DeviceSyncResult(DeviceSyncOutcome outcome, int httpCode) {
            this.outcome = outcome;
            this.httpCode = httpCode;
        }
    }

    private static final String TAG = "AgriRepositoryImpl";
    private static volatile AgriRepositoryImpl instance;

    private final Context context;
    private final ExecutorService executorService;
    private volatile Thread executorThread;
    private final AgriDao agriDao;
    private final SessionManager sessionManager;
    private final SingleLiveEvent<String> errorEvent = new SingleLiveEvent<>();
    private final MutableLiveData<String> activeDeviceNameLiveData = new MutableLiveData<>();
    private final MutableLiveData<Boolean> activeDeviceOnlineLiveData = new MutableLiveData<>();
    private final AtomicLong sessionEpoch = new AtomicLong(0);
    private final AtomicBoolean isDataSyncRunning = new AtomicBoolean(false);
    // Accessed only on the repository executor. Avoid repeating unsuccessful history queries on every poll.
    private final Map<String, Long> nextHistoryCheck = new HashMap<>();

    private static final String ENTITY_TYPE = "DEVICE";
    private static final int MAX_ENRICHED_DEVICES = 20;

    private AgriRepositoryImpl(Context context) {
        this.context = context.getApplicationContext();
        // Dùng SingleThreadExecutor để tuần tự hóa toàn bộ thao tác Room + đồng bộ ThingsBoard
        this.executorService = Executors.newSingleThreadExecutor(r -> {
            Thread thread = new Thread(r, "agri-repo-sync");
            executorThread = thread;
            return thread;
        });
        this.agriDao = AppDatabase.getDatabase(context).agriDao();
        this.sessionManager = SessionManager.getInstance(context);
        this.activeDeviceNameLiveData.postValue(sessionManager.getActiveDeviceName());
        this.activeDeviceOnlineLiveData.postValue(sessionManager.isActiveDeviceActive());
    }

    public static AgriRepositoryImpl getInstance(Context context) {
        if (instance == null) {
            synchronized (AgriRepositoryImpl.class) {
                if (instance == null) {
                    instance = new AgriRepositoryImpl(context.getApplicationContext());
                }
            }
        }
        return instance;
    }

    private ThingsBoardApi getThingsBoardApi() {
        return ApiClient.getClient(context).create(ThingsBoardApi.class);
    }

    @Override
    public LiveData<String> getErrorEvent() {
        return errorEvent;
    }

    @Override
    public void resetErrorEvent() {
        errorEvent.reset();
    }

    @Override
    public LiveData<String> getActiveDeviceNameLiveData() {
        return activeDeviceNameLiveData;
    }

    @Override
    public LiveData<Boolean> getActiveDeviceOnlineLiveData() {
        return activeDeviceOnlineLiveData;
    }

    public static boolean isSyncSessionValid(long capturedEpoch, long currentEpoch, String token) {
        return capturedEpoch == currentEpoch && token != null && !token.trim().isEmpty();
    }

    public static DeviceSyncOutcome classifyDeviceSyncThrowable(Throwable throwable) {
        if (throwable instanceof SocketTimeoutException) {
            return DeviceSyncOutcome.TIMEOUT;
        }
        if (throwable instanceof IOException) {
            return DeviceSyncOutcome.NETWORK_ERROR;
        }
        return DeviceSyncOutcome.API_ERROR;
    }

    public static boolean isDeviceSyncSuccess(DeviceSyncOutcome outcome) {
        return outcome == DeviceSyncOutcome.SUCCESS_WITH_DEVICES
                || outcome == DeviceSyncOutcome.SUCCESS_EMPTY;
    }

    public static boolean shouldClearCachedSensorDataWhenDeviceMissing(DeviceSyncOutcome outcome) {
        return outcome == DeviceSyncOutcome.SUCCESS_EMPTY;
    }

    public static String resolveMissingDeviceErrorMessage(DeviceSyncOutcome outcome, int httpCode) {
        if (outcome == null) {
            return null;
        }
        switch (outcome) {
            case SUCCESS_EMPTY:
                return "Tài khoản chưa có thiết bị nào trên ThingsBoard";
            case TIMEOUT:
                return "Kết nối máy chủ quá chậm (Timeout)";
            case NETWORK_ERROR:
                return "Mất kết nối mạng. Đang hiển thị dữ liệu lưu tạm";
            case API_ERROR:
                return "Lỗi API (" + httpCode + "). Đang hiển thị dữ liệu lưu tạm";
            case SUCCESS_WITH_DEVICES:
            case SKIPPED:
            default:
                return null;
        }
    }

    public static void dispatchDeviceSyncError(
            long capturedEpoch,
            long currentEpoch,
            String token,
            DeviceSyncOutcome outcome,
            int httpCode,
            Consumer<String> customErrorConsumer,
            Consumer<String> defaultErrorConsumer) {
        if (!isSyncSessionValid(capturedEpoch, currentEpoch, token)) {
            return;
        }
        String errMsg = resolveMissingDeviceErrorMessage(outcome, httpCode);
        if (errMsg == null) {
            return;
        }
        Consumer<String> target = customErrorConsumer != null ? customErrorConsumer : defaultErrorConsumer;
        if (target != null) {
            target.accept(errMsg);
        }
    }

    public static boolean tryStartPolledSync(AtomicBoolean isDataSyncRunning, Executor executor, Runnable task) {
        if (isDataSyncRunning == null || executor == null || task == null) {
            return false;
        }
        if (!isDataSyncRunning.compareAndSet(false, true)) {
            return false;
        }
        try {
            executor.execute(() -> {
                try {
                    task.run();
                } finally {
                    isDataSyncRunning.set(false);
                }
            });
            return true;
        } catch (RuntimeException e) {
            isDataSyncRunning.set(false);
            throw e;
        }
    }

    private boolean isSessionStale(long capturedEpoch) {
        return !isSyncSessionValid(capturedEpoch, sessionEpoch.get(), sessionManager.getToken());
    }

    private <T> T runOnExecutorSync(Callable<T> task, T fallback) {
        if (Thread.currentThread() == executorThread) {
            try {
                return task.call();
            } catch (Exception e) {
                Log.e(TAG, "Lỗi thực thi tác vụ đồng bộ trên executor", e);
                return fallback;
            }
        }
        Future<T> future = executorService.submit(task);
        try {
            return future.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            Log.w(TAG, "Tác vụ đồng bộ bị gián đoạn", e);
            return fallback;
        } catch (ExecutionException e) {
            Log.e(TAG, "Lỗi khi chạy tác vụ đồng bộ trên executor", e.getCause());
            return fallback;
        }
    }

    private void prepareSessionClear() {
        sessionEpoch.incrementAndGet();
        errorEvent.reset();
        activeDeviceNameLiveData.postValue(null);
        activeDeviceOnlineLiveData.postValue(false);
    }

    @Override
    public void clearLocalDataAsync() {
        prepareSessionClear();
        executorService.execute(() -> {
            nextHistoryCheck.clear();
            agriDao.clearSessionData();
        });
    }

    @Override
    public void clearLocalDataSync() {
        prepareSessionClear();
        runOnExecutorSync(() -> {
            nextHistoryCheck.clear();
            agriDao.clearSessionData();
            return null;
        }, null);
    }

    @Override
    public void syncTenantDevices(Runnable onComplete) {
        syncTenantDevices(onComplete, null);
    }

    @Override
    public void syncTenantDevices(Runnable onComplete, Consumer<String> onError) {
        final long epoch = sessionEpoch.get();
        executorService.execute(() -> {
            try {
                DeviceSyncResult devResult = syncTenantDevicesInternal(epoch);
                dispatchDeviceSyncError(
                        epoch,
                        sessionEpoch.get(),
                        sessionManager.getToken(),
                        devResult.outcome,
                        devResult.httpCode,
                        onError,
                        errorEvent::postValue
                );
            } finally {
                if (onComplete != null) {
                    onComplete.run();
                }
            }
        });
    }

    /**
     * Đồng bộ danh sách thiết bị thuộc Tenant từ ThingsBoard (kèm trạng thái active, GPS, pin thực).
     */
    @Override
    public boolean syncTenantDevicesSync() {
        final long epoch = sessionEpoch.get();
        DeviceSyncResult result = runOnExecutorSync(
                () -> syncTenantDevicesInternal(epoch),
                new DeviceSyncResult(DeviceSyncOutcome.SKIPPED, 0)
        );
        return isDeviceSyncSuccess(result.outcome);
    }

    private DeviceSyncResult syncTenantDevicesInternal(long epoch) {
        if (isSessionStale(epoch)) {
            Log.d(TAG, "Bỏ qua đồng bộ thiết bị vì phiên đã thay đổi hoặc chưa có token.");
            return new DeviceSyncResult(DeviceSyncOutcome.SKIPPED, 0);
        }

        try {
            ThingsBoardApi api = getThingsBoardApi();
            Response<JsonObject> user = api.getCurrentUser().execute();
            if (!user.isSuccessful() || user.body() == null) return new DeviceSyncResult(DeviceSyncOutcome.API_ERROR, user.code());
            String role = ThingsBoardParser.getString(user.body(), "authority");
            boolean customer = "CUSTOMER_USER".equals(role);
            if (!customer && !"TENANT_ADMIN".equals(role)) return new DeviceSyncResult(DeviceSyncOutcome.API_ERROR, 403);
            String customerId = customer ? ThingsBoardParser.getString(user.body().getAsJsonObject("customerId"), "id") : null;
            if (customer && customerId == null) return new DeviceSyncResult(DeviceSyncOutcome.API_ERROR, 403);
            JsonArray dataArr = new JsonArray();
            int page = 0;
            Response<JsonObject> response;
            do {
                if (isSessionStale(epoch)) return new DeviceSyncResult(DeviceSyncOutcome.SKIPPED, 0);
                response = customer ? api.getCustomerDevices(customerId, 100, page).execute()
                        : api.getTenantDevices(100, page).execute();
                if (!response.isSuccessful() || response.body() == null || !response.body().has("data"))
                    return new DeviceSyncResult(DeviceSyncOutcome.API_ERROR, response.code());
                dataArr.addAll(response.body().getAsJsonArray("data"));
                page++;
            } while (response.body().has("hasNext") && response.body().get("hasNext").getAsBoolean());
            List<DeviceEntity> entities = new ArrayList<>();
            List<Long> latestTelemetryTsList = new ArrayList<>();

            for (int i = 0; i < dataArr.size(); i++) {
                if (isSessionStale(epoch)) {
                    return new DeviceSyncResult(DeviceSyncOutcome.SKIPPED, 0);
                }
                if (!dataArr.get(i).isJsonObject()) continue;
                JsonObject devObj = dataArr.get(i).getAsJsonObject();
                if (!devObj.has("id") || !devObj.get("id").isJsonObject()) continue;

                String devId = ThingsBoardParser.getString(devObj.getAsJsonObject("id"), "id");
                if (devId == null || devId.isEmpty()) continue;

                String devName = ThingsBoardParser.getString(devObj, "name");
                if (devName == null || devName.isEmpty()) {
                    devName = "Thiết bị " + (i + 1);
                }
                String devLabel = ThingsBoardParser.getString(devObj, "label");
                boolean isActive = devObj.has("active") && !devObj.get("active").isJsonNull()
                        && devObj.get("active").getAsBoolean();

                JsonArray attrs = null;
                JsonObject telemetry = null;
                if (i < MAX_ENRICHED_DEVICES) {
                    attrs = fetchAttributesQuietly(api, devId);
                    telemetry = fetchLatestTelemetryQuietly(api, devId);
                    if (!devObj.has("active")) {
                        Boolean attrActive = ThingsBoardParser.extractAttributeBoolean(attrs, "active");
                        if (attrActive != null) {
                            isActive = attrActive;
                        }
                    }
                }

                int battery = ThingsBoardParser.extractBattery(telemetry, attrs);
                double lat = ThingsBoardParser.extractLatitude(telemetry, attrs);
                double lng = ThingsBoardParser.extractLongitude(telemetry, attrs);
                long latestTs = ThingsBoardParser.extractLatestTimestamp(telemetry);

                DeviceEntity device = new DeviceEntity(devId, devName, devLabel, battery, isActive, lat, lng);
                if (telemetry != null && !isSessionStale(epoch)) {
                    String scope = SessionManager.chatScope(sessionManager.getServerUrl(), sessionManager.getToken(), devId);
                    LastMeasurements display = updateMeasurements(api, devId, scope, telemetry, epoch, true);
                    if (display != null) {
                        LastReading latitude = display.get("latitude");
                        LastReading longitude = display.get("longitude");
                        if (latitude != null && longitude != null && latitude.measuredAt == longitude.measuredAt) {
                            device.latitude = latitude.value;
                            device.longitude = longitude.value;
                            device.gpsTime = latitude.measuredAt;
                        }
                        LastReading charge = display.get("battery_percent");
                        if (charge != null) {
                            device.battery = (int) Math.round(charge.value);
                            device.batteryTime = charge.measuredAt;
                        }
                    }
                }
                entities.add(device);
                latestTelemetryTsList.add(latestTs);
            }

            if (isSessionStale(epoch)) {
                return new DeviceSyncResult(DeviceSyncOutcome.SKIPPED, 0);
            }

            agriDao.replaceAllDevices(entities);
            Log.d(TAG, "Đã đồng bộ " + entities.size() + " thiết bị thật từ ThingsBoard vào Room.");

            updateActiveDeviceSelection(entities, latestTelemetryTsList, epoch);
            syncAlarmsSync(epoch);
            return new DeviceSyncResult(
                    entities.isEmpty() ? DeviceSyncOutcome.SUCCESS_EMPTY : DeviceSyncOutcome.SUCCESS_WITH_DEVICES,
                    response.code()
            );
        } catch (Exception e) {
            if (isSessionStale(epoch)) {
                return new DeviceSyncResult(DeviceSyncOutcome.SKIPPED, 0);
            }
            DeviceSyncOutcome outcome = classifyDeviceSyncThrowable(e);
            Log.e(TAG, "Lỗi đồng bộ danh sách thiết bị từ ThingsBoard (" + outcome + ")", e);
            return new DeviceSyncResult(outcome, 0);
        }
    }

    private void updateActiveDeviceSelection(List<DeviceEntity> entities, List<Long> latestTelemetryTsList, long epoch) {
        if (isSessionStale(epoch)) {
            return;
        }
        if (entities.isEmpty()) {
            sessionManager.clearActiveDevice();
            agriDao.deleteAllSensorData();
            activeDeviceNameLiveData.postValue(null);
            activeDeviceOnlineLiveData.postValue(false);
            return;
        }

        String currentId = sessionManager.getActiveDeviceId();
        boolean userSelected = sessionManager.isActiveDeviceUserSelected();
        int selectedIndex = -1;

        if (userSelected && currentId != null && !currentId.isEmpty()) {
            for (int i = 0; i < entities.size(); i++) {
                if (currentId.equals(entities.get(i).deviceId)) {
                    selectedIndex = i;
                    break;
                }
            }
        }

        if (selectedIndex < 0) {
            // Chế độ tự động: ưu tiên thiết bị đang Active và có telemetry mới nhất
            selectedIndex = findPreferredDeviceIndex(entities, latestTelemetryTsList);
        }

        DeviceEntity chosen = entities.get(selectedIndex);
        boolean deviceChanged = currentId == null || !currentId.equals(chosen.deviceId);
        String displayName = formatDeviceDisplayName(chosen.name, chosen.label);
        sessionManager.setActiveDevice(chosen.deviceId, displayName, chosen.isActive, userSelected && selectedIndex >= 0);
        activeDeviceNameLiveData.postValue(displayName);
        activeDeviceOnlineLiveData.postValue(chosen.isActive);
        if (deviceChanged) {
            agriDao.deleteAllSensorData();
        }
        Log.d(TAG, "Thiết bị đang chọn: " + displayName + " (" + chosen.deviceId + "), active=" + chosen.isActive);
    }

    private int findPreferredDeviceIndex(List<DeviceEntity> entities, List<Long> latestTelemetryTsList) {
        int bestActiveIndex = -1;
        long bestActiveTs = -1L;
        int bestAnyIndex = -1;
        long bestAnyTs = 0L;

        for (int i = 0; i < entities.size(); i++) {
            long ts = i < latestTelemetryTsList.size() ? latestTelemetryTsList.get(i) : 0L;
            boolean active = entities.get(i).isActive;
            if (active && (bestActiveIndex < 0 || ts > bestActiveTs)) {
                bestActiveIndex = i;
                bestActiveTs = ts;
            }
            if (ts > bestAnyTs) {
                bestAnyIndex = i;
                bestAnyTs = ts;
            }
        }

        // Nếu có thiết bị đang Active và đã có telemetry, chọn thiết bị Active có telemetry mới nhất
        if (bestActiveIndex >= 0 && bestActiveTs > 0) {
            return bestActiveIndex;
        }
        // Ngược lại, chọn thiết bị có gói telemetry gần nhất trên server (ví dụ thiết bị IoT mới gửi)
        if (bestAnyIndex >= 0) {
            return bestAnyIndex;
        }
        // Nếu chưa thiết bị nào có telemetry, ưu tiên thiết bị đang Active
        if (bestActiveIndex >= 0) {
            return bestActiveIndex;
        }
        return 0;
    }

    private String formatDeviceDisplayName(String name, String label) {
        String cleanLabel = label != null ? label.trim() : "";
        String cleanName = name != null ? name.trim() : "";
        if (!cleanLabel.isEmpty() && !cleanLabel.equals(cleanName)) {
            return cleanName.isEmpty() ? cleanLabel : cleanLabel + " (" + cleanName + ")";
        }
        return cleanName;
    }

    @Override
    public void selectActiveDevice(DeviceStatus device) {
        if (device == null || device.getDeviceId() == null || device.getDeviceId().isEmpty()) {
            return;
        }
        sessionEpoch.incrementAndGet();
        String displayName = device.getDisplayName();
        sessionManager.setActiveDevice(device.getDeviceId(), displayName, device.isActive(), true);
        activeDeviceNameLiveData.postValue(displayName);
        activeDeviceOnlineLiveData.postValue(device.isActive());

        final long epoch = sessionEpoch.get();
        executorService.execute(() -> {
            if (isSessionStale(epoch)) {
                return;
            }
            // Xóa dữ liệu cảm biến của thiết bị cũ để tránh hiển thị nhầm
            agriDao.deleteAllSensorData();
            syncDataSyncInternal(true, epoch);
        });
    }

    @Override
    public void sendDeviceRpc(String method, boolean state, DataCallback<String> callback) {
        if (callback == null) {
            return;
        }
        String token = sessionManager.getToken();
        if (token == null || token.trim().isEmpty()) {
            callback.onError("Phiên đăng nhập đã hết hạn. Vui lòng đăng nhập lại.");
            return;
        }

        final long epoch = sessionEpoch.get();
        String deviceId = sessionManager.getActiveDeviceId();
        String scope = sessionManager.getCacheScope();
        if (deviceId == null || scope.isEmpty()) {
            callback.onError("Chọn trạm trước khi điều khiển.");
            return;
        }
        executorService.execute(() -> {
            if (isSessionStale(epoch) || !scope.equals(sessionManager.getCacheScope())) {
                callback.onError("Trạm hoặc phiên đăng nhập đã thay đổi.");
                return;
            }
            String deviceName = sessionManager.getActiveDeviceName();
            executeDeviceRpcSync(getThingsBoardApi(), deviceId, deviceName, method, state, callback);
        });
    }

    /**
     * Gọi đồng bộ API One-Way RPC của ThingsBoard (tách static để unit test thuần JVM).
     */
    public static void executeDeviceRpcSync(
            ThingsBoardApi api,
            String deviceId,
            String deviceName,
            String method,
            boolean state,
            DataCallback<String> callback) {
        if (callback == null) {
            return;
        }
        if (api == null || deviceId == null || deviceId.trim().isEmpty()) {
            callback.onError("Chưa có thiết bị IoT nào được chọn để điều khiển.");
            return;
        }
        if (method == null || method.trim().isEmpty()) {
            callback.onError("Lệnh điều khiển thiết bị không hợp lệ.");
            return;
        }

        JsonObject payload = new JsonObject();
        payload.addProperty("method", method);
        payload.addProperty("params", state);

        try {
            Response<Void> response = api.sendOneWayRpc(deviceId.trim(), payload).execute();
            if (response.isSuccessful()) {
                String target = (deviceName != null && !deviceName.trim().isEmpty())
                        ? deviceName.trim()
                        : deviceId.trim();
                callback.onSuccess(target);
                return;
            }

            int code = response.code();
            String rawErr = null;
            ResponseBody errBody = response.errorBody();
            if (errBody != null) {
                try {
                    rawErr = errBody.string();
                } catch (IOException ignored) {
                }
            }

            String parsedErr = ThingsBoardParser.extractThingsBoardErrorMessage(code, rawErr);
            if (code == 401) {
                callback.onError("Phiên đăng nhập hết hạn (401).");
            } else if (code == 404) {
                callback.onError("Không tìm thấy thiết bị trên ThingsBoard (404).");
            } else if (code == 408 || code == 504) {
                callback.onError("Thiết bị không phản hồi (HTTP " + code + ").");
            } else if (code == 409) {
                String defaultOffline = "Thiết bị đang ngoại tuyến hoặc chưa kết nối RPC (HTTP 409).";
                callback.onError(parsedErr != null && !parsedErr.startsWith("Mã lỗi HTTP")
                        ? parsedErr + " (HTTP 409)"
                        : defaultOffline);
            } else {
                callback.onError(parsedErr);
            }
        } catch (SocketTimeoutException e) {
            callback.onError("Hết thời gian chờ phản hồi từ máy chủ ThingsBoard (Timeout).");
        } catch (IOException e) {
            callback.onError("Mất kết nối mạng, không thể gửi lệnh tới thiết bị.");
        } catch (Exception e) {
            callback.onError("Lỗi gửi lệnh điều khiển: "
                    + (e.getMessage() != null ? e.getMessage() : "Không xác định"));
        }
    }

    /**
     * Đồng bộ dữ liệu (Blocking). Dùng cho WorkManager và đăng nhập.
     */
    public boolean syncDataSync() {
        final long epoch = sessionEpoch.get();
        return runOnExecutorSync(() -> syncDataSyncInternal(false, epoch), false);
    }

    // Dashboard polling stops while chat is visible. Fetch only the latest telemetry,
    // without refreshing alarms or changing the selected station.
    @Override
    public boolean refreshChatReading(String scope) {
        final long epoch = sessionEpoch.get();
        return runOnExecutorSync(() -> {
            String deviceId = sessionManager.getActiveDeviceId();
            if (deviceId == null || scope == null || scope.isEmpty() || isSessionStale(epoch)
                    || !scope.equals(sessionManager.getCacheScope())) return false;

            retrofit2.Call<JsonObject> request = getThingsBoardApi()
                    .getLatestTelemetry(ENTITY_TYPE, deviceId, TelemetrySnapshot.KEYS);
            request.timeout().timeout(6, TimeUnit.SECONDS);
            try {
                Response<JsonObject> response = request.execute();
                if (!response.isSuccessful() || response.body() == null) return false;
                SensorDataEntity row = ThingsBoardParser.parseSensorData(response.body());
                if (isSessionStale(epoch) || !scope.equals(sessionManager.getCacheScope())) return false;
                if (row != null) row.scope = scope;
                agriDao.replaceSensorData(row);
                CropReviewWorker.schedule(context, agriDao, row);
                return true;
            } catch (IOException e) {
                Log.w(TAG, "Không lấy được số đo mới cho AI: " + e.getClass().getSimpleName());
                return false;
            }
        }, false);
    }

    @Override
    public void syncDataFromThingsBoard() {
        syncDataFromThingsBoard(null);
    }

    @Override
    public void syncDataFromThingsBoard(Runnable onComplete) {
        String token = sessionManager.getToken();
        if (token == null || token.trim().isEmpty()) {
            Log.d(TAG, "Chưa đăng nhập, bỏ qua đồng bộ ThingsBoard.");
            if (onComplete != null) {
                onComplete.run();
            }
            return;
        }

        final long epoch = sessionEpoch.get();
        boolean started = tryStartPolledSync(isDataSyncRunning, executorService, () -> {
            try {
                syncDataSyncInternal(true, epoch);
            } finally {
                if (onComplete != null) {
                    onComplete.run();
                }
            }
        });
        if (!started) {
            Log.d(TAG, "Đồng bộ dữ liệu đang chạy, bỏ qua chu kỳ polling trùng lặp.");
            if (onComplete != null) {
                onComplete.run();
            }
        }
    }

    private void reportDeviceSyncFailureIfNeeded(boolean postUiErrors, DeviceSyncResult devResult) {
        activeDeviceOnlineLiveData.postValue(false);
        if (postUiErrors) {
            String errMsg = resolveMissingDeviceErrorMessage(devResult.outcome, devResult.httpCode);
            if (errMsg != null) {
                errorEvent.postValue(errMsg);
            }
        }
    }

    private boolean syncDataSyncInternal(boolean postUiErrors, long epoch) {
        if (isSessionStale(epoch)) {
            return false;
        }

        String deviceId = sessionManager.getActiveDeviceId();
        if (deviceId == null || deviceId.isEmpty()) {
            DeviceSyncResult devResult = syncTenantDevicesInternal(epoch);
            if (isSessionStale(epoch)) {
                return false;
            }
            deviceId = sessionManager.getActiveDeviceId();
            if (!isDeviceSyncSuccess(devResult.outcome) || deviceId == null || deviceId.isEmpty()) {
                if (shouldClearCachedSensorDataWhenDeviceMissing(devResult.outcome)) {
                    agriDao.deleteAllSensorData();
                }
                reportDeviceSyncFailureIfNeeded(postUiErrors, devResult);
                return false;
            }
        }

        ThingsBoardApi api = getThingsBoardApi();

        String scope = SessionManager.chatScope(sessionManager.getServerUrl(), sessionManager.getToken(), deviceId);
        if (scope.isEmpty() || !scope.equals(sessionManager.getCacheScope())) return false;

        // Cập nhật trạng thái active mới nhất của thiết bị
        JsonArray attrs = fetchAttributesQuietly(api, deviceId);
        if (isSessionStale(epoch)) {
            return false;
        }
        Boolean attrActive = ThingsBoardParser.extractAttributeBoolean(attrs, "active");
        if (attrActive != null) {
            sessionManager.setActiveDeviceActive(attrActive);
            activeDeviceOnlineLiveData.postValue(attrActive);
        } else {
            activeDeviceOnlineLiveData.postValue(sessionManager.isActiveDeviceActive());
        }

        try {
            // Lấy toàn bộ danh sách key trước (nếu có) để đảm bảo ThingsBoard trả đầy đủ mọi key telemetry
            Response<JsonObject> response = fetchTelemetryResponse(api, deviceId);
            if (isSessionStale(epoch)) {
                return false;
            }
            if (response.isSuccessful() && response.body() != null) {
                JsonObject json = response.body();
                Log.d(TAG, "Telemetry nhận từ ThingsBoard cho device " + deviceId + ": " + json.keySet());

                SensorDataEntity entity = ThingsBoardParser.parseSensorData(json);
                updateMeasurements(api, deviceId, scope, json, epoch, false);
                if (!scope.equals(sessionManager.getCacheScope()) || isSessionStale(epoch)) return false;
                if (entity != null) {
                    entity.scope = scope;
                    agriDao.replaceSensorData(entity);
                    CropReviewWorker.schedule(context, agriDao, entity);
                    syncAlarmsAndThresholdAlerts(api, entity, json, epoch);
                    return true;
                } else {
                    // Only clear the live sample. Display history is never passed to alert evaluation.
                    agriDao.deleteAllSensorData();
                    syncAlarmsAndThresholdAlerts(api, null, json, epoch);
                    return true;
                }
            } else if (response.code() == 404) {
                Log.w(TAG, "DeviceId " + deviceId + " không còn tồn tại (404), đồng bộ lại danh sách thiết bị.");
                sessionManager.clearActiveDevice();
                DeviceSyncResult devResult = syncTenantDevicesInternal(epoch);
                if (isSessionStale(epoch)) {
                    return false;
                }
                if (devResult.outcome == DeviceSyncOutcome.SUCCESS_EMPTY || !isDeviceSyncSuccess(devResult.outcome)) {
                    reportDeviceSyncFailureIfNeeded(postUiErrors, devResult);
                }
            } else {
                Log.e(TAG, "Lỗi API ThingsBoard: HTTP " + response.code());
                activeDeviceOnlineLiveData.postValue(false);
                if (postUiErrors) {
                    errorEvent.postValue("Lỗi API (" + response.code() + "). Đang hiển thị dữ liệu lưu tạm");
                }
            }
        } catch (SocketTimeoutException e) {
            if (isSessionStale(epoch)) {
                return false;
            }
            Log.w(TAG, "syncDataSync: Timeout khi kết nối ThingsBoard", e);
            activeDeviceOnlineLiveData.postValue(false);
            if (postUiErrors) {
                errorEvent.postValue("Kết nối máy chủ quá chậm (Timeout)");
            }
        } catch (IOException e) {
            if (isSessionStale(epoch)) {
                return false;
            }
            Log.e(TAG, "syncDataSync: Lỗi kết nối mạng", e);
            activeDeviceOnlineLiveData.postValue(false);
            if (postUiErrors) {
                errorEvent.postValue("Mất kết nối mạng. Đang hiển thị dữ liệu lưu tạm");
            }
        }
        return false;
    }

    private JsonArray fetchAttributesQuietly(ThingsBoardApi api, String deviceId) {
        try {
            Response<JsonArray> attrRes = api.getAttributes(ENTITY_TYPE, deviceId).execute();
            if (attrRes.isSuccessful()) {
                return attrRes.body();
            }
        } catch (Exception e) {
            Log.w(TAG, "Không thể lấy attributes cho device " + deviceId + ": " + e.getMessage());
        }
        return null;
    }

    private LastMeasurements updateMeasurements(ThingsBoardApi api, String deviceId, String scope,
                                                JsonObject json, long epoch, boolean includeLocation) {
        if (scope.isEmpty() || isSessionStale(epoch)) return null;
        long now = System.currentTimeMillis();
        LastMeasurements display = new LastMeasurements(scope, agriDao.lastReadings(scope), json, now);
        long end = display.missingTime(includeLocation);
        if (end > 0 && now >= nextHistoryCheck.getOrDefault(scope, 0L)) {
            try {
                display.recover(api, deviceId, includeLocation);
            } catch (IOException | RuntimeException e) {
                Log.w(TAG, "Không lấy được lịch sử trạm: " + e.getClass().getSimpleName());
            }
            if (display.missingTime(includeLocation) > 0) nextHistoryCheck.put(scope, now + 60_000L);
            else nextHistoryCheck.remove(scope);
        }
        if (isSessionStale(epoch) || !scope.equals(SessionManager.chatScope(
                sessionManager.getServerUrl(), sessionManager.getToken(), deviceId))) return null;
        List<LastReading> changes = display.changes();
        if (!changes.isEmpty()) agriDao.saveLastReadings(changes);
        return display;
    }

    private Response<JsonObject> fetchTelemetryResponse(ThingsBoardApi api, String deviceId) throws IOException {
        try {
            Response<JsonArray> keysRes = api.getTelemetryKeys(ENTITY_TYPE, deviceId).execute();
            if (keysRes.isSuccessful() && keysRes.body() != null && keysRes.body().size() > 0) {
                StringBuilder joined = new StringBuilder();
                JsonArray arr = keysRes.body();
                for (int i = 0; i < arr.size(); i++) {
                    if (!arr.get(i).isJsonNull()) {
                        if (joined.length() > 0) joined.append(",");
                        joined.append(arr.get(i).getAsString());
                    }
                }
                if (joined.length() > 0) {
                    return api.getLatestTelemetry(ENTITY_TYPE, deviceId, joined.toString()).execute();
                }
            }
        } catch (IOException e) {
            throw e;
        } catch (Exception ignored) {
        }
        return api.getLatestTelemetry(ENTITY_TYPE, deviceId, null).execute();
    }

    private JsonObject fetchLatestTelemetryQuietly(ThingsBoardApi api, String deviceId) {
        try {
            Response<JsonObject> telRes = fetchTelemetryResponse(api, deviceId);
            if (telRes.isSuccessful()) {
                return telRes.body();
            }
        } catch (Exception e) {
            Log.w(TAG, "Không thể lấy telemetry cho device " + deviceId + ": " + e.getMessage());
        }
        return null;
    }

    private void syncAlarmsAndThresholdAlerts(ThingsBoardApi api, SensorDataEntity entity, JsonObject telemetry, long epoch) {
        String scope = sessionManager.getStationScope();
        if (scope.isEmpty() || (entity != null && !scope.equals(entity.scope))) return;
        List<AlertEntity> serverAlarms = fetchServerAlarms(api);
        if (isSessionStale(epoch) || !scope.equals(sessionManager.getStationScope())) {
            return;
        }
        if (telemetry.has("soil_valid") || telemetry.has("water_valid") || telemetry.has("bat_valid")) {
            com.example.myapp.data.remote.TelemetrySnapshot frame = new com.example.myapp.data.remote.TelemetrySnapshot(telemetry);
            List<AlertEntity> alerts = serverAlarms == null ? new ArrayList<>() : new ArrayList<>(serverAlarms);
            if (System.currentTimeMillis() - frame.timestamp <= 900_000L) {
                addFirmwareAlert(alerts, frame, "water_wire_broken", "Đứt dây cảm biến nước", "DANGER");
                addFirmwareAlert(alerts, frame, "water_sensor_fault", "Lỗi cảm biến mực nước", "DANGER");
                addFirmwareAlert(alerts, frame, "alert_moisture_low", "Độ ẩm đất thấp", "WARNING");
                addFirmwareAlert(alerts, frame, "alert_ph", "pH ngoài ngưỡng", "WARNING");
                addFirmwareAlert(alerts, frame, "alert_battery_low", "Pin trạm thấp", "WARNING");
            }
            agriDao.replaceAllAlerts(scope, alerts);
            return;
        }
        List<AlertEntity> merged = ThresholdAlertEvaluator.mergeAlerts(serverAlarms, entity);
        if (serverAlarms != null || !merged.isEmpty()) {
            agriDao.replaceAllAlerts(scope, merged);
        }
    }

    private static void addFirmwareAlert(List<AlertEntity> alerts, com.example.myapp.data.remote.TelemetrySnapshot frame,
            String key, String title, String priority) {
        if (!frame.alert(key)) return;
        String time = java.text.DateFormat.getDateTimeInstance().format(new java.util.Date(frame.timestamp(key)));
        alerts.add(new AlertEntity(title, "Trạm báo: " + title, priority, time));
    }

    private void syncAlarmsSync(long epoch) {
        String scope = sessionManager.getStationScope();
        if (scope.isEmpty()) return;
        List<AlertEntity> serverAlarms = fetchServerAlarms(getThingsBoardApi());
        if (isSessionStale(epoch) || !scope.equals(sessionManager.getStationScope())) {
            return;
        }
        if (serverAlarms != null) {
            agriDao.replaceAllAlerts(scope, serverAlarms);
        }
    }

    private List<AlertEntity> fetchServerAlarms(ThingsBoardApi api) {
        try {
            String deviceId = sessionManager.getActiveDeviceId();
            if (deviceId == null) return new ArrayList<>();
            Response<JsonObject> res = api.getEntityAlarms("DEVICE", deviceId, 30, 0, "createdTime", "DESC").execute();
            if (res.isSuccessful() && res.body() != null) {
                return ThingsBoardParser.parseAlarms(res.body());
            }
        } catch (Exception e) {
            Log.w(TAG, "Không thể đồng bộ cảnh báo từ ThingsBoard: " + e.getMessage());
        }
        return null;
    }

    @Override
    public LiveData<SensorData> getLatestSensorData() {
        return Transformations.switchMap(activeDeviceNameLiveData, ignored -> {
            String scope = sessionManager.getStationScope();
            return Transformations.map(agriDao.observeDashboard(scope), rows -> {
                if (scope.isEmpty() || !scope.equals(sessionManager.getStationScope()) || rows.isEmpty()) return null;
                Map<String, Double> values = new HashMap<>();
                Map<String, Long> times = new HashMap<>();
                for (LastReading reading : rows) {
                    values.put(reading.metric, reading.value);
                    times.put(reading.metric, reading.measuredAt);
                }
                return new SensorData(values, times);
            });
        });
    }

    @Override
    public LiveData<List<AlertMessage>> getAllAlerts() {
        return Transformations.map(agriDao.getAllAlerts(), entities -> {
            List<AlertMessage> messages = new ArrayList<>();
            if (entities == null) {
                return messages;
            }
            String scope = sessionManager.getStationScope();
            for (AlertEntity entity : entities) {
                if (scope.isEmpty() || !scope.equals(entity.scope)) continue;
                messages.add(new AlertMessage(
                        entity.title, entity.content,
                        AlertMessage.parsePrioritySafe(entity.priority),
                        entity.timestamp
                ));
            }
            return messages;
        });
    }

    @Override
    public LiveData<List<DeviceStatus>> getAllDevices() {
        return Transformations.map(agriDao.getAllDevices(), entities -> {
            List<DeviceStatus> devices = new ArrayList<>();
            for (DeviceEntity entity : entities) {
                devices.add(new DeviceStatus(
                        entity.deviceId,
                        entity.name,
                        entity.label,
                        entity.battery,
                        entity.isActive,
                        entity.latitude,
                        entity.longitude,
                        entity.gpsTime,
                        entity.batteryTime
                ));
            }
            return devices;
        });
    }
}
