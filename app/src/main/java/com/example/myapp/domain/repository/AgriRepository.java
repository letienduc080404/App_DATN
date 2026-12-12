package com.example.myapp.domain.repository;

import androidx.lifecycle.LiveData;
import com.example.myapp.domain.model.AlertMessage;
import com.example.myapp.domain.model.DeviceStatus;
import com.example.myapp.domain.model.SensorData;
import java.util.List;
import java.util.function.Consumer;

/**
 * Interface định nghĩa các phương thức giao tiếp với dữ liệu.
 * Đã cập nhật hỗ trợ LiveData cho Single Source of Truth và chọn nhiều thiết bị.
 */
public interface AgriRepository {
    // Luồng dữ liệu tức thời từ Database
    LiveData<SensorData> getLatestSensorData();
    LiveData<List<AlertMessage>> getAllAlerts();
    LiveData<List<DeviceStatus>> getAllDevices();
    LiveData<String> getErrorEvent();
    void resetErrorEvent();
    LiveData<String> getActiveDeviceNameLiveData();
    LiveData<Boolean> getActiveDeviceOnlineLiveData();

    void clearLocalDataSync();
    void clearLocalDataAsync();

    // Đồng bộ trực tiếp từ ThingsBoard Server
    void syncDataFromThingsBoard();
    void syncDataFromThingsBoard(Runnable onComplete);
    boolean refreshChatReading(String scope);
    void syncTenantDevices(Runnable onComplete);
    void syncTenantDevices(Runnable onComplete, Consumer<String> onError);
    boolean syncTenantDevicesSync();
    void selectActiveDevice(DeviceStatus device);
    void sendDeviceRpc(String method, boolean state, DataCallback<String> callback);
}
