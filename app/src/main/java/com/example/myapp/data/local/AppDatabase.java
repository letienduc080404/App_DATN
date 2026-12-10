package com.example.myapp.data.local;

import android.content.Context;

import androidx.room.Database;
import androidx.room.Room;
import androidx.room.RoomDatabase;

import com.example.myapp.data.local.dao.AgriDao;
import com.example.myapp.data.local.entities.AlertEntity;
import com.example.myapp.data.local.entities.DeviceEntity;
import com.example.myapp.data.local.entities.SensorDataEntity;

@Database(entities = {SensorDataEntity.class, AlertEntity.class, DeviceEntity.class}, version = 4, exportSchema = false)
public abstract class AppDatabase extends RoomDatabase {
    private static volatile AppDatabase INSTANCE;
    private static String instanceScope;

    public abstract AgriDao agriDao();

    public static synchronized AppDatabase getDatabase(final Context context) {
        String scope = SessionManager.getInstance(context).getCacheScope();
        if (INSTANCE == null || !scope.equals(instanceScope)) {
            synchronized (AppDatabase.class) {
                if (INSTANCE == null || !scope.equals(instanceScope)) {
                    INSTANCE = Room.databaseBuilder(context.getApplicationContext(),
                                    AppDatabase.class, "agri_cache_" + scope)
                            .fallbackToDestructiveMigration()
                            .build();
                    instanceScope = scope;
                }
            }
        }
        return INSTANCE;
    }
}
