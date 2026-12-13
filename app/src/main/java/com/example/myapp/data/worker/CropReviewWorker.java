package com.example.myapp.data.worker;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.work.Constraints;
import androidx.work.Data;
import androidx.work.ExistingWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.OneTimeWorkRequest;
import androidx.work.WorkManager;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import com.example.myapp.BuildConfig;
import com.example.myapp.data.local.AppDatabase;
import com.example.myapp.data.local.SessionManager;
import com.example.myapp.data.local.dao.AgriDao;
import com.example.myapp.data.local.entities.CropProfile;
import com.example.myapp.data.local.entities.SensorDataEntity;
import com.example.myapp.data.remote.GeminiApiHelper;
import com.example.myapp.data.repository.CropAssessment;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/** Runs independently of dashboard polling and chat requests. */
public class CropReviewWorker extends Worker {
    private static String key(String scope) {
        return "crop-" + UUID.nameUUIDFromBytes(scope.getBytes(StandardCharsets.UTF_8));
    }

    public CropReviewWorker(@NonNull Context context, @NonNull WorkerParameters params) {
        super(context, params);
    }

    public static void schedule(Context context, AgriDao dao, SensorDataEntity row) {
        if (row == null || row.scope == null || row.scope.isEmpty()) return;
        CropProfile profile = dao.getCrop(row.scope);
        if (profile == null) profile = dao.loadCrop(row.scope);
        if (!CropAssessment.due(profile, row, System.currentTimeMillis())) return;
        String key = key(row.scope);
        OneTimeWorkRequest work = new OneTimeWorkRequest.Builder(CropReviewWorker.class)
                .setInputData(new Data.Builder().putString("station", key).build())
                .setConstraints(new Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build();
        WorkManager.getInstance(context).enqueueUniqueWork(key, ExistingWorkPolicy.KEEP, work);
    }

    @NonNull @Override public Result doWork() {
        SessionManager session = SessionManager.getInstance(getApplicationContext());
        String scope = session.getStationScope();
        if (scope.isEmpty() || !key(scope).equals(getInputData().getString("station"))) return Result.success();
        AgriDao dao = AppDatabase.getDatabase(getApplicationContext()).agriDao();
        review(dao, scope, new GeminiApiHelper(), BuildConfig.GEMINI_API_KEY,
                () -> !isStopped() && scope.equals(session.getStationScope()));
        return Result.success();
    }

    public static void review(AgriDao dao, String scope, GeminiApiHelper api, String apiKey,
                              BooleanSupplier current) {
        if (scope.isEmpty() || !current.getAsBoolean()) return;
        CropProfile crop = dao.getCrop(scope);
        SensorDataEntity sample = dao.getSensorForChat(scope);
        long attempt = System.currentTimeMillis();
        if (!CropAssessment.due(crop, sample, attempt)) return;
        if (dao.beginReview(scope, crop.crop, crop.stage, crop.planted, crop.lastAttempt, attempt) != 1) return;
        // A profile edit resets lastAttempt, invalidating even an already running request.
        BooleanSupplier active = () -> {
            if (!current.getAsBoolean() || !sample.freshAt(System.currentTimeMillis())) return false;
            CropProfile saved = dao.getCrop(scope);
            return saved != null && saved.lastAttempt == attempt;
        };
        String review = new CropAssessment(sample).analyze(crop, api, apiKey, active);
        if (review != null && active.getAsBoolean()) {
            dao.finishReview(scope, attempt, sample.timestamp,
                    sample.oldestReading + SensorDataEntity.MAX_AGE_MS, review);
        }
    }
}
