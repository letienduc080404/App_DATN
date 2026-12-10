package com.example.myapp;

import android.content.Intent;
import android.os.Bundle;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.fragment.app.FragmentTransaction;

import com.example.myapp.data.local.SessionManager;
import com.example.myapp.data.remote.ApiClient;
import com.example.myapp.data.repository.AgriRepositoryImpl;
import com.example.myapp.databinding.ActivityMainBinding;
import com.example.myapp.ui.UiInsetsHelper;
import com.example.myapp.ui.auth.LoginActivity;
import com.example.myapp.ui.fragments.AlertFragment;
import com.example.myapp.ui.fragments.ChatAILocalFragment;
import com.example.myapp.ui.fragments.DashboardFragment;
import com.example.myapp.ui.fragments.DeviceMapFragment;

import androidx.work.Constraints;
import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.PeriodicWorkRequest;
import androidx.work.WorkManager;

import java.util.concurrent.TimeUnit;

import com.example.myapp.data.worker.SyncWorker;

public class MainActivity extends AppCompatActivity {

    private static final String KEY_SELECTED_TAB_ID = "selected_tab_id";
    private static final String TAG_DASHBOARD = "tab_dashboard";
    private static final String TAG_DEVICES = "tab_devices";
    private static final String TAG_AI_CHAT = "tab_ai_chat";
    private static final String TAG_ALERTS = "tab_alerts";
    private static final String[] TAB_TAGS = {TAG_DASHBOARD, TAG_DEVICES, TAG_AI_CHAT, TAG_ALERTS};

    private ActivityMainBinding binding;
    private SessionManager sessionManager;
    private int selectedTabId = R.id.nav_dashboard;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // Kiểm tra phiên đăng nhập trước khi hiển thị UI
        sessionManager = SessionManager.getInstance(this);
        if (!sessionManager.isLoggedIn()) {
            navigateToLogin();
            return;
        }

        if (sessionManager.getActiveDeviceId() == null) {
            startActivity(new Intent(this, com.example.myapp.ui.auth.DeviceSelectionActivity.class));
            finish();
            return;
        }

        // Khởi tạo ViewBinding
        binding = ActivityMainBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        UiInsetsHelper.applyMainScreenInsets(
                this,
                binding.mainLayout,
                binding.fragmentContainer,
                binding.bottomNavigation
        );

        // Khôi phục tab đang chọn khi xoay màn hình hoặc khởi tạo lần đầu với Dashboard
        selectedTabId = savedInstanceState != null
                ? savedInstanceState.getInt(KEY_SELECTED_TAB_ID, R.id.nav_dashboard)
                : R.id.nav_dashboard;
        if (resolveTagForTab(selectedTabId) == null) {
            selectedTabId = R.id.nav_dashboard;
        }
        switchTab(selectedTabId);

        // Lên lịch đồng bộ ngầm định kỳ (15 phút/lần)
        setupBackgroundSync();

        // Đồng bộ trạng thái menu trước khi gắn listener để tránh kích hoạt lại khi khôi phục
        binding.bottomNavigation.setSelectedItemId(selectedTabId);
        binding.bottomNavigation.setOnItemSelectedListener(item -> {
            int itemId = item.getItemId();
            if (resolveTagForTab(itemId) == null) {
                return false;
            }
            switchTab(itemId);
            return true;
        });

        // Observe sự kiện Token hết hạn (401) từ ApiClient
        ApiClient.getAuthErrorEvent().observe(this, isAuthError -> {
            if (isAuthError != null && isAuthError) {
                performLogout();
            }
        });
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt(KEY_SELECTED_TAB_ID, selectedTabId);
    }

    /**
     * Chuyển tab bằng show()/hide() và tag cố định để giữ nguyên trạng thái & request đang chạy.
     */
    private void switchTab(int tabId) {
        String targetTag = resolveTagForTab(tabId);
        if (targetTag == null) {
            return;
        }
        FragmentManager fragmentManager = getSupportFragmentManager();
        if (fragmentManager.isStateSaved()) {
            return;
        }
        // Hoàn tất các transaction đang chờ để tránh thêm trùng Fragment hoặc bỏ sót hide() khi bấm tab nhanh
        fragmentManager.executePendingTransactions();
        selectedTabId = tabId;

        FragmentTransaction transaction = fragmentManager.beginTransaction();
        boolean hasChanges = false;

        for (String tag : TAB_TAGS) {
            if (!tag.equals(targetTag)) {
                Fragment other = fragmentManager.findFragmentByTag(tag);
                if (other != null && !other.isHidden()) {
                    transaction.hide(other);
                    hasChanges = true;
                }
            }
        }

        Fragment target = fragmentManager.findFragmentByTag(targetTag);
        if (target == null) {
            target = createFragmentForTab(tabId);
            transaction.add(R.id.fragment_container, target, targetTag);
            hasChanges = true;
        } else if (target.isHidden()) {
            transaction.show(target);
            hasChanges = true;
        }

        if (hasChanges) {
            transaction.commit();
        }
    }

    private static String resolveTagForTab(int tabId) {
        if (tabId == R.id.nav_dashboard) return TAG_DASHBOARD;
        if (tabId == R.id.nav_devices) return TAG_DEVICES;
        if (tabId == R.id.nav_ai_chat) return TAG_AI_CHAT;
        if (tabId == R.id.nav_alerts) return TAG_ALERTS;
        return null;
    }

    private static Fragment createFragmentForTab(int tabId) {
        if (tabId == R.id.nav_devices) return new DeviceMapFragment();
        if (tabId == R.id.nav_ai_chat) return new ChatAILocalFragment();
        if (tabId == R.id.nav_alerts) return new AlertFragment();
        return new DashboardFragment();
    }

    /**
     * Lên lịch đồng bộ dữ liệu ngầm bằng WorkManager.
     * Chỉ chạy khi có mạng, chu kỳ 15 phút.
     */
    private void setupBackgroundSync() {
        Constraints constraints = new Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build();

        PeriodicWorkRequest syncRequest = new PeriodicWorkRequest.Builder(
                SyncWorker.class, 15, TimeUnit.MINUTES)
                .setConstraints(constraints)
                .build();

        // Sử dụng KEEP để không ghi đè nếu work đã được đặt lịch
        WorkManager.getInstance(this).enqueueUniquePeriodicWork(
                "AgriSyncWork",
                ExistingPeriodicWorkPolicy.KEEP,
                syncRequest
        );
    }

    /**
     * Đăng xuất: Xóa session, xóa cache Room, chuyển về LoginActivity.
     * Gọi được từ Fragment thông qua getActivity().
     */
    public void performLogout() {
        // 1. Xóa token / session
        sessionManager.clearSession();

        // 2. Chỉ xóa cache cảm biến/cảnh báo/thiết bị của phiên cũ; giữ nguyên lịch sử Chat AI theo từng tài khoản
        AgriRepositoryImpl.getInstance(getApplicationContext()).clearLocalDataAsync();

        // 3. Hủy WorkManager sync
        WorkManager.getInstance(this).cancelUniqueWork("AgriSyncWork");

        // 4. Chuyển về LoginActivity
        navigateToLogin();
    }

    private void navigateToLogin() {
        Intent intent = new Intent(this, LoginActivity.class);
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        startActivity(intent);
        finish();
    }
}