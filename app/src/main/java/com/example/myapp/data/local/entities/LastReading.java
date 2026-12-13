package com.example.myapp.data.local.entities;

import androidx.annotation.NonNull;
import androidx.room.Entity;

/** Last verified value for display and chat. Live alerts still require a fresh sensor sample. */
@Entity(tableName = "last_readings", primaryKeys = {"scope", "metric"})
public class LastReading {
    @NonNull public final String scope;
    @NonNull public final String metric;
    public final long measuredAt;
    public final double value;

    public LastReading(@NonNull String scope, @NonNull String metric, long measuredAt, double value) {
        this.scope = scope;
        this.metric = metric;
        this.measuredAt = measuredAt;
        this.value = value;
    }
}
