package com.example.myapp.data.local.entities;

import androidx.room.Entity;
import androidx.room.PrimaryKey;

@Entity(tableName = "sensor_data")
public class SensorDataEntity {
    public static final long MAX_AGE_MS = 15 * 60_000L;

    public boolean freshAt(long now) {
        return oldestReading != null && oldestReading > 0 && oldestReading <= timestamp
                && now - oldestReading <= MAX_AGE_MS && timestamp <= now + 60_000L;
    }

    public boolean hasCropReading() {
        return temperature != null || humidity != null || phValue != null || nitrogen != null
                || phosphorus != null || potassium != null || waterLevel != null
                || ecValue != null || salinity != null || tds != null;
    }

    @PrimaryKey
    public long timestamp;

    public String scope;
    public Long oldestReading;
    public Double batteryPercent;
    public Double batteryVoltage;
    public Double salinity;
    public Double tds;
    public Double waterCurrent;

    public Double temperature;
    public Double humidity;
    public Double phValue;
    public Double nitrogen;
    public Double phosphorus;
    public Double potassium;
    public Double waterLevel;
    public Double ecValue;

    public SensorDataEntity(long timestamp, Double temperature, Double humidity, Double phValue,
                            Double nitrogen, Double phosphorus, Double potassium,
                            Double waterLevel, Double ecValue) {
        this.timestamp = timestamp;
        this.temperature = temperature;
        this.humidity = humidity;
        this.phValue = phValue;
        this.nitrogen = nitrogen;
        this.phosphorus = phosphorus;
        this.potassium = potassium;
        this.waterLevel = waterLevel;
        this.ecValue = ecValue;
    }
}
