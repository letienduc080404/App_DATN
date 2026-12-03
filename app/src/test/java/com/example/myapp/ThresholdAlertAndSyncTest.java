package com.example.myapp;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.example.myapp.data.local.entities.AlertEntity;
import com.example.myapp.data.local.entities.SensorDataEntity;
import com.example.myapp.data.repository.AgriRepositoryImpl;
import com.example.myapp.data.repository.ThresholdAlertEvaluator;
import com.example.myapp.domain.model.AlertMessage;

import org.junit.Test;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

public class ThresholdAlertAndSyncTest {

    @Test
    public void evaluate_triggersDangerAlertWhenWaterLevelIsZeroCm() {
        SensorDataEntity entity = new SensorDataEntity(
                1764574948000L, 28.5, 65.0, 6.4, 50.0, 30.0, 40.0, 0.0, 1.1
        );

        List<AlertEntity> alerts = ThresholdAlertEvaluator.evaluate(entity);

        assertEquals(1, alerts.size());
        assertEquals("Mực nước ruộng thấp nguy hiểm", alerts.get(0).title);
        assertEquals("DANGER", alerts.get(0).priority);
        assertTrue(alerts.get(0).content.contains("0.0 cm"));
    }

    @Test
    public void evaluate_respectsWaterLevelBoundariesBelowTenAndNonNegative() {
        SensorDataEntity negativeWater = new SensorDataEntity(
                1764574948000L, 28.5, 65.0, 6.4, 50.0, 30.0, 40.0, -0.5, 1.1
        );
        SensorDataEntity safeWaterAtTen = new SensorDataEntity(
                1764574948000L, 28.5, 65.0, 6.4, 50.0, 30.0, 40.0, 10.0, 1.1
        );
        SensorDataEntity lowWaterBelowTen = new SensorDataEntity(
                1764574948000L, 28.5, 65.0, 6.4, 50.0, 30.0, 40.0, 9.9, 1.1
        );

        assertTrue(ThresholdAlertEvaluator.evaluate(negativeWater).isEmpty());
        assertTrue(ThresholdAlertEvaluator.evaluate(safeWaterAtTen).isEmpty());

        List<AlertEntity> lowAlerts = ThresholdAlertEvaluator.evaluate(lowWaterBelowTen);
        assertEquals(1, lowAlerts.size());
        assertEquals("DANGER", lowAlerts.get(0).priority);
    }

    @Test
    public void evaluate_triggersTemperatureAndPhWarningsAndHandlesNullEntity() {
        assertTrue(ThresholdAlertEvaluator.evaluate(null).isEmpty());

        SensorDataEntity normalWithZeroPh = new SensorDataEntity(
                1764574948000L, 35.0, 65.0, 0.0, 50.0, 30.0, 40.0, 12.0, 1.1
        );
        assertTrue(ThresholdAlertEvaluator.evaluate(normalWithZeroPh).isEmpty());

        SensorDataEntity highTempAndAcidicPh = new SensorDataEntity(
                1764574948000L, 35.1, 65.0, 5.4, 50.0, 30.0, 40.0, 12.0, 1.1
        );
        List<AlertEntity> alerts = ThresholdAlertEvaluator.evaluate(highTempAndAcidicPh);
        assertEquals(2, alerts.size());
        assertEquals("Nhiệt độ môi trường quá cao", alerts.get(0).title);
        assertEquals("WARNING", alerts.get(0).priority);
        assertEquals("Độ pH đất bất thường", alerts.get(1).title);
        assertEquals("WARNING", alerts.get(1).priority);

        SensorDataEntity alkalinePh = new SensorDataEntity(
                1764574948000L, 29.0, 65.0, 8.1, 50.0, 30.0, 40.0, 12.0, 1.1
        );
        List<AlertEntity> alkalineAlerts = ThresholdAlertEvaluator.evaluate(alkalinePh);
        assertEquals(1, alkalineAlerts.size());
        assertEquals("Độ pH đất bất thường", alkalineAlerts.get(0).title);
    }

    @Test
    public void mergeAlerts_evaluatesLocalThresholdsIndependentlyOfClearedServerAlarms() {
        AlertEntity clearedServerAlarm = new AlertEntity(
                "High Temperature",
                "Thiết bị: Node 1 • Trạng thái: Đã xử lý",
                "WARNING",
                "01/12/2026 08:00:00"
        );
        SensorDataEntity dryField = new SensorDataEntity(
                1764574948000L, 28.0, 60.0, 6.5, 50.0, 30.0, 40.0, 0.0, 1.0
        );

        List<AlertEntity> merged = ThresholdAlertEvaluator.mergeAlerts(
                Collections.singletonList(clearedServerAlarm),
                dryField
        );

        assertEquals(2, merged.size());
        assertEquals("High Temperature", merged.get(0).title);
        assertEquals("Mực nước ruộng thấp nguy hiểm", merged.get(1).title);
        assertEquals("DANGER", merged.get(1).priority);

        List<AlertEntity> localOnlyWhenServerNull = ThresholdAlertEvaluator.mergeAlerts(null, dryField);
        assertEquals(1, localOnlyWhenServerNull.size());
        assertEquals("Mực nước ruộng thấp nguy hiểm", localOnlyWhenServerNull.get(0).title);
    }

    @Test
    public void parsePrioritySafe_defaultsUnknownBlankOrNullToInfo() {
        assertEquals(AlertMessage.Priority.DANGER, AlertMessage.parsePrioritySafe("DANGER"));
        assertEquals(AlertMessage.Priority.WARNING, AlertMessage.parsePrioritySafe(" warning "));
        assertEquals(AlertMessage.Priority.INFO, AlertMessage.parsePrioritySafe("INFO"));
        assertEquals(AlertMessage.Priority.INFO, AlertMessage.parsePrioritySafe(null));
        assertEquals(AlertMessage.Priority.INFO, AlertMessage.parsePrioritySafe("   "));
        assertEquals(AlertMessage.Priority.INFO, AlertMessage.parsePrioritySafe("CRITICAL"));
    }

    @Test
    public void deviceSyncOutcome_distinguishesNetworkAndApiErrorsFromEmptyDeviceList() {
        assertEquals(
                AgriRepositoryImpl.DeviceSyncOutcome.TIMEOUT,
                AgriRepositoryImpl.classifyDeviceSyncThrowable(new SocketTimeoutException("timeout"))
        );
        assertEquals(
                AgriRepositoryImpl.DeviceSyncOutcome.NETWORK_ERROR,
                AgriRepositoryImpl.classifyDeviceSyncThrowable(new IOException("offline"))
        );
        assertEquals(
                AgriRepositoryImpl.DeviceSyncOutcome.API_ERROR,
                AgriRepositoryImpl.classifyDeviceSyncThrowable(new IllegalStateException("bad json"))
        );

        assertTrue(AgriRepositoryImpl.isDeviceSyncSuccess(AgriRepositoryImpl.DeviceSyncOutcome.SUCCESS_EMPTY));
        assertTrue(AgriRepositoryImpl.isDeviceSyncSuccess(AgriRepositoryImpl.DeviceSyncOutcome.SUCCESS_WITH_DEVICES));
        assertFalse(AgriRepositoryImpl.isDeviceSyncSuccess(AgriRepositoryImpl.DeviceSyncOutcome.NETWORK_ERROR));
        assertFalse(AgriRepositoryImpl.isDeviceSyncSuccess(AgriRepositoryImpl.DeviceSyncOutcome.TIMEOUT));
        assertFalse(AgriRepositoryImpl.isDeviceSyncSuccess(AgriRepositoryImpl.DeviceSyncOutcome.API_ERROR));

        assertTrue(AgriRepositoryImpl.shouldClearCachedSensorDataWhenDeviceMissing(
                AgriRepositoryImpl.DeviceSyncOutcome.SUCCESS_EMPTY));
        assertFalse(AgriRepositoryImpl.shouldClearCachedSensorDataWhenDeviceMissing(
                AgriRepositoryImpl.DeviceSyncOutcome.NETWORK_ERROR));
        assertFalse(AgriRepositoryImpl.shouldClearCachedSensorDataWhenDeviceMissing(
                AgriRepositoryImpl.DeviceSyncOutcome.TIMEOUT));
        assertFalse(AgriRepositoryImpl.shouldClearCachedSensorDataWhenDeviceMissing(
                AgriRepositoryImpl.DeviceSyncOutcome.API_ERROR));

        assertEquals(
                "Tài khoản chưa có thiết bị nào trên ThingsBoard",
                AgriRepositoryImpl.resolveMissingDeviceErrorMessage(
                        AgriRepositoryImpl.DeviceSyncOutcome.SUCCESS_EMPTY, 200)
        );
        assertEquals(
                "Kết nối máy chủ quá chậm (Timeout)",
                AgriRepositoryImpl.resolveMissingDeviceErrorMessage(
                        AgriRepositoryImpl.DeviceSyncOutcome.TIMEOUT, 0)
        );
        assertEquals(
                "Mất kết nối mạng. Đang hiển thị dữ liệu lưu tạm",
                AgriRepositoryImpl.resolveMissingDeviceErrorMessage(
                        AgriRepositoryImpl.DeviceSyncOutcome.NETWORK_ERROR, 0)
        );
        assertEquals(
                "Lỗi API (502). Đang hiển thị dữ liệu lưu tạm",
                AgriRepositoryImpl.resolveMissingDeviceErrorMessage(
                        AgriRepositoryImpl.DeviceSyncOutcome.API_ERROR, 502)
        );
        assertNull(AgriRepositoryImpl.resolveMissingDeviceErrorMessage(
                AgriRepositoryImpl.DeviceSyncOutcome.SKIPPED, 0));
    }

    @Test
    public void dispatchDeviceSyncError_routesToCustomCallbackWithoutTouchingSharedEvent() {
        AtomicReference<String> customError = new AtomicReference<>();
        AtomicReference<String> sharedError = new AtomicReference<>();

        // Lỗi từ DeviceMapViewModel phải đi vào callback riêng, không chạm errorEvent dùng chung của Dashboard
        AgriRepositoryImpl.dispatchDeviceSyncError(
                1L,
                1L,
                "jwt-token",
                AgriRepositoryImpl.DeviceSyncOutcome.NETWORK_ERROR,
                0,
                customError::set,
                sharedError::set
        );
        assertEquals("Mất kết nối mạng. Đang hiển thị dữ liệu lưu tạm", customError.get());
        assertNull(sharedError.get());

        // Khi không truyền callback riêng (DashboardViewModel), lỗi vẫn đi về shared errorEvent
        customError.set(null);
        AgriRepositoryImpl.dispatchDeviceSyncError(
                1L,
                1L,
                "jwt-token",
                AgriRepositoryImpl.DeviceSyncOutcome.API_ERROR,
                503,
                null,
                sharedError::set
        );
        assertNull(customError.get());
        assertEquals("Lỗi API (503). Đang hiển thị dữ liệu lưu tạm", sharedError.get());

        // Phiên cũ hoặc đồng bộ thành công có thiết bị -> không phát lỗi nào
        customError.set(null);
        sharedError.set(null);
        AgriRepositoryImpl.dispatchDeviceSyncError(
                1L,
                2L,
                "jwt-token",
                AgriRepositoryImpl.DeviceSyncOutcome.TIMEOUT,
                0,
                customError::set,
                sharedError::set
        );
        AgriRepositoryImpl.dispatchDeviceSyncError(
                2L,
                2L,
                "jwt-token",
                AgriRepositoryImpl.DeviceSyncOutcome.SUCCESS_WITH_DEVICES,
                200,
                customError::set,
                sharedError::set
        );
        assertNull(customError.get());
        assertNull(sharedError.get());
    }

    @Test
    public void isSyncSessionValid_rejectsStaleEpochAfterLogoutOrRelogin() {
        AtomicLong sessionEpoch = new AtomicLong(1L);
        long pollStartEpoch = sessionEpoch.get();

        assertTrue(AgriRepositoryImpl.isSyncSessionValid(pollStartEpoch, sessionEpoch.get(), "jwt-user-a"));
        assertFalse(AgriRepositoryImpl.isSyncSessionValid(pollStartEpoch, sessionEpoch.get(), "  "));
        assertFalse(AgriRepositoryImpl.isSyncSessionValid(pollStartEpoch, sessionEpoch.get(), null));

        // Logout -> epoch tăng; dù User B đã login nhanh và có token mới, poll cũ vẫn bị chặn
        sessionEpoch.incrementAndGet();
        assertFalse(AgriRepositoryImpl.isSyncSessionValid(pollStartEpoch, sessionEpoch.get(), "jwt-user-b"));
    }

    @Test
    public void tryStartPolledSync_preventsOverlappingPollsAndReleasesFlagOnFailure() throws Exception {
        AtomicBoolean isRunning = new AtomicBoolean(false);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        CountDownLatch startedLatch = new CountDownLatch(1);
        CountDownLatch releaseFirstLatch = new CountDownLatch(1);
        AtomicInteger executionCount = new AtomicInteger(0);

        try {
            boolean firstStarted = AgriRepositoryImpl.tryStartPolledSync(isRunning, executor, () -> {
                executionCount.incrementAndGet();
                startedLatch.countDown();
                try {
                    releaseFirstLatch.await(3, TimeUnit.SECONDS);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            });
            assertTrue(firstStarted);
            assertTrue(startedLatch.await(3, TimeUnit.SECONDS));

            // Trong lúc polling trước chưa xong, polling mới phải bị bỏ qua
            boolean secondStarted = AgriRepositoryImpl.tryStartPolledSync(
                    isRunning, executor, executionCount::incrementAndGet
            );
            assertFalse(secondStarted);

            releaseFirstLatch.countDown();
            // Đợi tác vụ đầu hoàn tất và giải phóng cờ
            long deadline = System.currentTimeMillis() + 3000;
            while (isRunning.get() && System.currentTimeMillis() < deadline) {
                Thread.sleep(10);
            }
            assertFalse(isRunning.get());
            assertEquals(1, executionCount.get());

            // Nếu task ném exception, cờ vẫn phải được reset để chu kỳ sau chạy tiếp
            CountDownLatch failDoneLatch = new CountDownLatch(1);
            assertTrue(AgriRepositoryImpl.tryStartPolledSync(isRunning, executor, () -> {
                try {
                    throw new IllegalStateException("simulated failure");
                } finally {
                    failDoneLatch.countDown();
                }
            }));
            assertTrue(failDoneLatch.await(3, TimeUnit.SECONDS));
            deadline = System.currentTimeMillis() + 3000;
            while (isRunning.get() && System.currentTimeMillis() < deadline) {
                Thread.sleep(10);
            }
            assertFalse(isRunning.get());

            // Nếu executor từ chối nhận task, cờ cũng không được kẹt true
            Executor rejectingExecutor = command -> {
                throw new RejectedExecutionException("shutdown");
            };
            boolean threw = false;
            try {
                AgriRepositoryImpl.tryStartPolledSync(isRunning, rejectingExecutor, () -> {});
            } catch (RejectedExecutionException expected) {
                threw = true;
            }
            assertTrue(threw);
            assertFalse(isRunning.get());
        } finally {
            executor.shutdownNow();
        }
    }
}
