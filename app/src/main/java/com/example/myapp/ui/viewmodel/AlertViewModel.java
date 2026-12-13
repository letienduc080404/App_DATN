package com.example.myapp.ui.viewmodel;

import android.app.Application;
import androidx.annotation.NonNull;
import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.Transformations;
import com.example.myapp.data.local.AppDatabase;
import com.example.myapp.data.local.SessionManager;
import com.example.myapp.data.local.dao.AgriDao;
import com.example.myapp.data.local.entities.CropProfile;
import com.example.myapp.data.local.entities.SensorDataEntity;
import com.example.myapp.data.repository.AgriRepositoryImpl;
import com.example.myapp.domain.model.AlertMessage;
import com.example.myapp.domain.repository.AgriRepository;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class AlertViewModel extends AndroidViewModel {

    private final LiveData<List<AlertMessage>> alerts;
    private final AgriRepository repository;
    private final SessionManager session;
    private final AgriDao dao;
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final MutableLiveData<String> scope = new MutableLiveData<>();
    public final LiveData<CropProfile> profile;
    public final LiveData<SensorDataEntity> reading;
    public final LiveData<String> station;

    public AlertViewModel(@NonNull Application application) {
        super(application);
        repository = AgriRepositoryImpl.getInstance(application);
        session = SessionManager.getInstance(application);
        dao = AppDatabase.getDatabase(application).agriDao();
        station = repository.getActiveDeviceNameLiveData();
        profile = Transformations.switchMap(scope, dao::observeCrop);
        alerts = Transformations.switchMap(scope, ignored -> repository.getAllAlerts());
        reading = dao.getLatestSensorData();
        selectStation();
    }

    public LiveData<List<AlertMessage>> getAlerts() {
        return alerts;
    }

    public boolean selectStation() {
        String next = session.getStationScope();
        if (next.equals(scope.getValue())) return false;
        scope.setValue(next);
        if (!next.isEmpty()) io.execute(() -> dao.loadCrop(next));
        return true;
    }

    public void refresh() {
        if (!session.getStationScope().isEmpty()) repository.syncDataFromThingsBoard();
    }

    public boolean current(CropProfile crop) {
        return crop != null && !crop.scope.isEmpty() && crop.scope.equals(session.getStationScope());
    }

    public void save(CropProfile updated) {
        io.execute(() -> {
            if (!current(updated)) return;
            dao.saveCrop(updated);
            refresh();
        });
    }

    @Override protected void onCleared() {
        io.shutdown();
    }
}
