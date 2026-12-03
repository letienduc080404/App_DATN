package com.example.myapp.data.repository;

import com.example.myapp.data.local.entities.AlertEntity;
import com.example.myapp.data.local.entities.SensorDataEntity;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Đánh giá ngưỡng cảm biến cục bộ để tạo cảnh báo độc lập với trạng thái alarm CLEARED_* trên ThingsBoard.
 */
public final class ThresholdAlertEvaluator {

    private ThresholdAlertEvaluator() {
    }

    public static List<AlertEntity> evaluate(SensorDataEntity entity) {
        List<AlertEntity> alerts = new ArrayList<>();
        if (entity == null) {
            return alerts;
        }

        String timeStr = new SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale.getDefault())
                .format(new Date(entity.timestamp > 0 ? entity.timestamp : System.currentTimeMillis()));

        if (entity.waterLevel != null && Double.isFinite(entity.waterLevel)
                && entity.waterLevel >= 0.0 && entity.waterLevel < 10.0) {
            alerts.add(new AlertEntity(
                    "Mực nước ruộng thấp nguy hiểm",
                    "CẢNH BÁO: Mực nước ruộng hiện tại là " + entity.waterLevel + " cm (dưới 10cm). Hãy bật máy bơm!",
                    "DANGER",
                    timeStr
            ));
        }

        if (entity.temperature != null && Double.isFinite(entity.temperature)
                && entity.temperature > 35.0) {
            alerts.add(new AlertEntity(
                    "Nhiệt độ môi trường quá cao",
                    "CẢNH BÁO: Nhiệt độ hiện tại lên tới " + entity.temperature + " °C. Chú ý tưới làm mát cây trồng.",
                    "WARNING",
                    timeStr
            ));
        }

        if (entity.phValue != null && Double.isFinite(entity.phValue)
                && entity.phValue > 0 && (entity.phValue < 5.5 || entity.phValue > 8.0)) {
            alerts.add(new AlertEntity(
                    "Độ pH đất bất thường",
                    "CẢNH BÁO: Độ pH đất đo được là " + entity.phValue + ". Cần cải tạo đất thích hợp.",
                    "WARNING",
                    timeStr
            ));
        }

        return alerts;
    }

    public static List<AlertEntity> mergeAlerts(List<AlertEntity> serverAlarms, SensorDataEntity entity) {
        List<AlertEntity> merged = new ArrayList<>();
        if (serverAlarms != null) {
            merged.addAll(serverAlarms);
        }
        merged.addAll(evaluate(entity));
        return merged;
    }
}
