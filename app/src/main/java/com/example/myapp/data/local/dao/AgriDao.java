package com.example.myapp.data.local.dao;

import androidx.lifecycle.LiveData;
import androidx.room.Dao;
import androidx.room.Insert;
import androidx.room.OnConflictStrategy;
import androidx.room.Query;
import androidx.room.Transaction;

import com.example.myapp.data.local.entities.AlertEntity;
import com.example.myapp.data.local.entities.ChatMessageEntity;
import com.example.myapp.data.local.entities.CropProfile;
import com.example.myapp.data.local.entities.DeviceEntity;
import com.example.myapp.data.local.entities.LastReading;
import com.example.myapp.data.local.entities.SensorDataEntity;

import java.util.List;

@Dao
public interface AgriDao {
    @Query("SELECT * FROM last_readings WHERE scope = :scope")
    List<LastReading> lastReadings(String scope);

    @Query("SELECT EXISTS(SELECT 1 FROM last_readings WHERE scope = :scope AND metric NOT IN ('latitude','longitude')) "
            + "OR EXISTS(SELECT 1 FROM sensor_data WHERE scope = :scope AND oldestReading IS NOT NULL)")
    boolean hasChatReadings(String scope);

    @Query("SELECT * FROM last_readings WHERE scope = :scope AND metric IN "
            + "('soil_temp','soil_moisture','soil_ph','soil_n','soil_p','soil_k','soil_ec','water_level_cm')")
    LiveData<List<LastReading>> observeDashboard(String scope);

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    void saveLastReadings(List<LastReading> readings);

    @Query("DELETE FROM last_readings")
    void deleteLastReadings();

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

    @Query("SELECT * FROM crop_profiles WHERE scope = :scope")
    CropProfile getCrop(String scope);

    @Query("SELECT * FROM crop_profiles WHERE scope = :scope")
    LiveData<CropProfile> observeCrop(String scope);

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    void saveCrop(CropProfile profile);

    // Import old conversations once. An explicitly cleared profile is an empty row.
    @Transaction
    default CropProfile loadCrop(String scope) {
        CropProfile profile = getCrop(scope);
        if (profile != null) return profile;
        profile = new CropProfile(scope, "", "", "");
        if (scope.isEmpty()) return profile;
        for (ChatMessageEntity turn : getChatMessagesByAccountSync(scope)) {
            if (turn.isFromUser && turn.includeInPrompt) profile = profile.learn(turn.messageText);
        }
        saveCrop(profile);
        return profile;
    }

    @Transaction
    default void saveUserTurn(ChatMessageEntity turn) {
        if (turn.isFromUser && turn.includeInPrompt && !turn.accountKey.isEmpty()) {
            CropProfile current = loadCrop(turn.accountKey);
            CropProfile next = current.learn(turn.messageText);
            if (next != current) saveCrop(next);
        }
        insertChatMessage(turn);
    }

    @Query("UPDATE crop_profiles SET lastAttempt = :now WHERE scope = :scope AND lastAttempt = :previous "
            + "AND crop = :crop AND stage = :stage AND planted = :planted")
    int beginReview(String scope, String crop, String stage, String planted, long previous, long now);

    @Query("UPDATE crop_profiles SET sampleTime = :sampleTime, validUntil = :expiry, review = :review "
            + "WHERE scope = :scope AND lastAttempt = :attempt")
    int finishReview(String scope, long attempt, long sampleTime, long expiry, String review);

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
    default void replaceAllAlerts(String scope, List<AlertEntity> alerts) {
        deleteAllAlerts();
        if (alerts != null) {
            for (AlertEntity alert : alerts) {
                if (alert != null) {
                    alert.scope = scope;
                    insertAlert(alert);
                }
            }
        }
    }

    @Transaction
    default void clearSessionData() {
        deleteAllSensorData();
        deleteLastReadings();
        deleteAllAlerts();
        deleteAllDevices();
    }
}
