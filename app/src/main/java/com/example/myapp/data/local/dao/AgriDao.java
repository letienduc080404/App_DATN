package com.example.myapp.data.local.dao;

import androidx.lifecycle.LiveData;
import androidx.room.Dao;
import androidx.room.Insert;
import androidx.room.OnConflictStrategy;
import androidx.room.Query;
import androidx.room.Transaction;

import com.example.myapp.data.local.entities.AlertEntity;
import com.example.myapp.data.local.entities.ChatMessageEntity;
import com.example.myapp.data.local.entities.DeviceEntity;
import com.example.myapp.data.local.entities.SensorDataEntity;

import java.util.List;

@Dao
public interface AgriDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    void insertSensorData(SensorDataEntity data);

    @Query("SELECT * FROM sensor_data ORDER BY timestamp DESC LIMIT 1")
    LiveData<SensorDataEntity> getLatestSensorData();

    @Query("SELECT * FROM sensor_data ORDER BY timestamp DESC")
    LiveData<List<SensorDataEntity>> getAllSensorDataHistory();

    @Query("SELECT * FROM sensor_data WHERE scope = :scope AND oldestReading IS NOT NULL ORDER BY timestamp DESC LIMIT 1")
    SensorDataEntity getSensorForChat(String scope);

    @Query("SELECT * FROM (SELECT * FROM chat_messages WHERE accountKey = :scope AND includeInPrompt = 1 ORDER BY id DESC LIMIT :limit) ORDER BY id")
    List<ChatMessageEntity> recentChat(String scope, int limit);

    @Query("DELETE FROM sensor_data")
    void deleteAllSensorData();

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    void insertAlert(AlertEntity alert);

    @Query("SELECT * FROM alerts ORDER BY id DESC")
    LiveData<List<AlertEntity>> getAllAlerts();

    @Query("DELETE FROM alerts")
    void deleteAllAlerts();

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    void insertDevice(DeviceEntity device);

    @Query("SELECT * FROM devices")
    LiveData<List<DeviceEntity>> getAllDevices();

    @Query("DELETE FROM devices")
    void deleteAllDevices();

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    long insertChatMessage(ChatMessageEntity message);

    @Query("SELECT * FROM chat_messages WHERE accountKey = :accountKey ORDER BY id ASC")
    List<ChatMessageEntity> getChatMessagesByAccountSync(String accountKey);

    @Query("DELETE FROM chat_messages WHERE accountKey = :accountKey")
    void deleteChatMessagesByAccount(String accountKey);

    @Transaction
    default void replaceSensorData(SensorDataEntity data) {
        deleteAllSensorData();
        if (data != null) {
            insertSensorData(data);
        }
    }

    @Transaction
    default void replaceAllDevices(List<DeviceEntity> devices) {
        deleteAllDevices();
        if (devices != null) {
            for (DeviceEntity device : devices) {
                if (device != null) {
                    insertDevice(device);
                }
            }
        }
    }

    @Transaction
    default void replaceAllAlerts(List<AlertEntity> alerts) {
        deleteAllAlerts();
        if (alerts != null) {
            for (AlertEntity alert : alerts) {
                if (alert != null) {
                    insertAlert(alert);
                }
            }
        }
    }

    @Transaction
    default void clearSessionData() {
        deleteAllSensorData();
        deleteAllAlerts();
        deleteAllDevices();
    }
}