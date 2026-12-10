package com.example.myapp.data.local;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.room.Database;
import androidx.room.Room;
import androidx.room.RoomDatabase;
import androidx.room.migration.Migration;
import androidx.sqlite.db.SupportSQLiteDatabase;

import com.example.myapp.data.local.dao.AgriDao;
import com.example.myapp.data.local.entities.AlertEntity;
import com.example.myapp.data.local.entities.ChatMessageEntity;
import com.example.myapp.data.local.entities.DeviceEntity;
import com.example.myapp.data.local.entities.SensorDataEntity;

@Database(
        entities = {
                SensorDataEntity.class,
                AlertEntity.class,
                DeviceEntity.class,
                ChatMessageEntity.class
        },
        version = 6,
        exportSchema = false
)
public abstract class AppDatabase extends RoomDatabase {
    private static volatile AppDatabase INSTANCE;

    static final Migration MIGRATION_4_5 = new Migration(4, 5) {
        @Override
        public void migrate(@NonNull SupportSQLiteDatabase db) {
            db.execSQL("CREATE TABLE IF NOT EXISTS `chat_messages` ("
                    + "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, "
                    + "`accountKey` TEXT NOT NULL, "
                    + "`messageText` TEXT NOT NULL, "
                    + "`isFromUser` INTEGER NOT NULL, "
                    + "`timestamp` INTEGER NOT NULL)");
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_chat_messages_accountKey_timestamp` "
                    + "ON `chat_messages` (`accountKey`, `timestamp`)");
        }
    };

    public static final Migration MIGRATION_5_6 = new Migration(5, 6) {
        @Override public void migrate(@NonNull SupportSQLiteDatabase db) {
            db.execSQL("ALTER TABLE chat_messages ADD COLUMN includeInPrompt INTEGER NOT NULL DEFAULT 0");
            db.execSQL("ALTER TABLE sensor_data ADD COLUMN scope TEXT");
            db.execSQL("ALTER TABLE sensor_data ADD COLUMN oldestReading INTEGER");
            for (String column : new String[]{"batteryPercent", "batteryVoltage", "salinity", "tds", "waterCurrent"}) {
                db.execSQL("ALTER TABLE sensor_data ADD COLUMN " + column + " REAL");
            }
        }
    };

    public abstract AgriDao agriDao();

    public static AppDatabase getDatabase(final Context context) {
        if (INSTANCE == null) {
            synchronized (AppDatabase.class) {
                if (INSTANCE == null) {
                    INSTANCE = Room.databaseBuilder(context.getApplicationContext(),
                                    AppDatabase.class, "agri_guard_db")
                            .addMigrations(MIGRATION_4_5, MIGRATION_5_6)
                            .fallbackToDestructiveMigration()
                            .build();
                }
            }
        }
        return INSTANCE;
    }
}
