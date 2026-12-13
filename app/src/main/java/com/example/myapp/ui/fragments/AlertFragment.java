package com.example.myapp.ui.fragments;

import android.content.res.ColorStateList;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.example.myapp.R;
import com.example.myapp.data.local.entities.CropProfile;
import com.example.myapp.data.local.entities.SensorDataEntity;
import com.example.myapp.data.repository.CropAssessment;
import com.example.myapp.databinding.DialogCropBinding;
import com.example.myapp.databinding.FragmentAlertBinding;
import com.example.myapp.domain.model.AlertMessage;
import com.example.myapp.ui.viewmodel.AlertViewModel;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;

public class AlertFragment extends Fragment {

    private FragmentAlertBinding binding;
    private AlertViewModel viewModel;
    private AlertAdapter adapter;
    private List<AlertMessage> allAlerts = Collections.emptyList();
    private List<AlertMessage> stationAlerts = Collections.emptyList();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private AlertDialog editor;
    private final Runnable poll = new Runnable() {
        @Override public void run() {
            if (binding == null || isHidden() || !isResumed()) return;
            checkStation();
            viewModel.refresh();
            handler.postDelayed(this, 30_000);
        }
    };
    @Nullable
    private AlertMessage.Priority selectedPriorityFilter = null;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        binding = FragmentAlertBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        adapter = new AlertAdapter(this::showAlertDetailDialog);
        binding.rvAlerts.setLayoutManager(new LinearLayoutManager(getContext()));
        binding.rvAlerts.setAdapter(adapter);

        viewModel = new ViewModelProvider(this).get(AlertViewModel.class);

        updateFilterChipUi();
        binding.chipFilterPriority.setOnClickListener(v -> showPriorityFilterDialog());
        binding.editCrop.setOnClickListener(v -> editProfile());

        observeViewModel();
    }

    private void observeViewModel() {
        viewModel.station.observe(getViewLifecycleOwner(), name -> {
            binding.stationName.setText(name);
            checkStation();
        });
        viewModel.profile.observe(getViewLifecycleOwner(), ignored -> render());
        viewModel.reading.observe(getViewLifecycleOwner(), ignored -> render());
        viewModel.getAlerts().observe(getViewLifecycleOwner(), alerts -> {
            if (binding == null) return;
            stationAlerts = alerts != null ? alerts : Collections.emptyList();
            render();
        });
    }

    private void checkStation() {
        if (viewModel.selectStation()) {
            if (editor != null) editor.dismiss();
            stationAlerts = Collections.emptyList();
        }
        render();
    }

    private void render() {
        CropProfile crop = viewModel.profile.getValue();
        SensorDataEntity reading = viewModel.reading.getValue();
        long now = System.currentTimeMillis();
        boolean selected = viewModel.current(crop);
        binding.editCrop.setEnabled(selected);
        binding.cropName.setText(selected && !crop.crop.isEmpty() ? crop.label() : "Hồ sơ cây trồng");
        allAlerts = new ArrayList<>();
        if (selected) {
            AlertMessage ai = CropAssessment.warning(crop, reading, now);
            if (ai != null) allAlerts.add(ai);
            allAlerts.addAll(stationAlerts);
        }
        binding.reviewStatus.setText(selected ? status(crop, reading, now) : "Đang tải hồ sơ trạm…");
        applyAlertFilter();
    }

    private String status(CropProfile crop, SensorDataEntity reading, long now) {
        if (crop.crop.isEmpty()) return "Thêm cây và giai đoạn để nhận cảnh báo AI";
        if (reading == null || !crop.scope.equals(reading.scope) || !reading.hasCropReading())
            return "AI đang chờ số đo của trạm";
        if (!reading.freshAt(now)) return "AI tạm dừng · Cần số đo mới trong 15 phút gần đây";
        if (crop.review != null && crop.validUntil >= now && reading.timestamp >= crop.sampleTime) {
            String time = android.text.format.DateFormat.format("HH:mm", crop.sampleTime).toString();
            return "AI · Mẫu lúc " + time + (crop.review.isEmpty() ? " · Chưa có cảnh báo" : " · Cần kiểm tra");
        }
        if (crop.lastAttempt > 0 && now - crop.lastAttempt < 60_000) return "AI đang phân tích…";
        return "Đang chờ lượt phân tích AI tiếp theo";
    }

    private void editProfile() {
        CropProfile profile = viewModel.profile.getValue();
        if (!viewModel.current(profile)) return;
        DialogCropBinding fields = DialogCropBinding.inflate(getLayoutInflater());
        fields.crop.setText(profile.crop);
        fields.stage.setText(profile.stage);
        fields.planted.setText(profile.planted);
        AlertDialog.Builder builder = new AlertDialog.Builder(requireContext())
                .setTitle("Hồ sơ cây trồng")
                .setView(fields.getRoot())
                .setPositiveButton("Lưu", null)
                .setNegativeButton("Hủy", null);
        if (!profile.crop.isEmpty()) {
            builder.setNeutralButton("Xóa", (dialog, which) -> confirmRemove(profile));
        }
        editor = builder.show();
        editor.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String name = fields.crop.getText().toString().trim();
            String stage = fields.stage.getText().toString().trim();
            String date = fields.planted.getText().toString().trim();
            if (!CropProfile.validLabel(name)) {
                fields.crop.setError("Nhập tên cây trồng");
                return;
            }
            if (!stage.isEmpty() && !CropProfile.validLabel(stage)) {
                fields.stage.setError("Nhập tên giai đoạn sinh trưởng");
                return;
            }
            if (!date.isEmpty()) {
                DateTimeFormatter format = DateTimeFormatter.ofPattern("dd/MM/uuuu")
                        .withResolverStyle(ResolverStyle.STRICT);
                try {
                    if (LocalDate.parse(date, format).isAfter(LocalDate.now())) {
                        fields.planted.setError("Ngày gieo trồng phải từ hôm nay trở về trước");
                        return;
                    }
                } catch (DateTimeParseException invalid) {
                    fields.planted.setError("Nhập ngày theo dạng dd/MM/yyyy");
                    return;
                }
            }
            if (!name.equals(profile.crop) || !stage.equals(profile.stage) || !date.equals(profile.planted)) {
                viewModel.save(new CropProfile(profile.scope, name, stage, date));
            }
            editor.dismiss();
        });
    }

    private void confirmRemove(CropProfile profile) {
        editor = new AlertDialog.Builder(requireContext())
                .setTitle("Xóa hồ sơ cây trồng?")
                .setMessage("Trạm này sẽ dừng cảnh báo AI cho đến khi bạn khai báo cây trồng mới.")
                .setPositiveButton("Xóa", (dialog, which) ->
                        viewModel.save(new CropProfile(profile.scope, "", "", "")))
                .setNegativeButton("Hủy", null).show();
    }

    @Override public void onResume() {
        super.onResume();
        handler.removeCallbacks(poll);
        poll.run();
    }

    @Override public void onPause() {
        handler.removeCallbacks(poll);
        super.onPause();
    }

    @Override public void onHiddenChanged(boolean hidden) {
        super.onHiddenChanged(hidden);
        handler.removeCallbacks(poll);
        if (!hidden) poll.run();
    }

    @NonNull
    public static List<AlertMessage> filterAlerts(
            @Nullable List<AlertMessage> alerts,
            @Nullable AlertMessage.Priority filterPriority) {
        if (alerts == null || alerts.isEmpty()) {
            return Collections.emptyList();
        }
        if (filterPriority == null) {
            return new ArrayList<>(alerts);
        }
        List<AlertMessage> filtered = new ArrayList<>();
        for (AlertMessage alert : alerts) {
            if (alert != null && alert.getPriority() == filterPriority) {
                filtered.add(alert);
            }
        }
        return filtered;
    }

    private void applyAlertFilter() {
        if (binding == null) return;
        List<AlertMessage> filtered = filterAlerts(allAlerts, selectedPriorityFilter);
        adapter.submitList(filtered);
        boolean isEmpty = filtered.isEmpty();
        binding.layoutEmpty.setVisibility(isEmpty ? View.VISIBLE : View.GONE);
        binding.rvAlerts.setVisibility(isEmpty ? View.GONE : View.VISIBLE);
    }

    private void showPriorityFilterDialog() {
        if (getContext() == null) return;
        final String[] labels = {"Tất cả", "Nguy hiểm", "Cảnh báo", "Thông tin"};
        final AlertMessage.Priority[] priorities = {
                null,
                AlertMessage.Priority.DANGER,
                AlertMessage.Priority.WARNING,
                AlertMessage.Priority.INFO
        };

        int checked = 0;
        for (int i = 0; i < priorities.length; i++) {
            if (priorities[i] == selectedPriorityFilter) {
                checked = i;
                break;
            }
        }

        new AlertDialog.Builder(requireContext())
                .setTitle("Lọc cảnh báo theo mức độ")
                .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                    selectedPriorityFilter = priorities[which];
                    updateFilterChipUi();
                    applyAlertFilter();
                    dialog.dismiss();
                })
                .setNegativeButton("Đóng", null)
                .show();
    }

    private void updateFilterChipUi() {
        if (binding == null || getContext() == null) return;
        String label;
        int textColorRes;
        int bgColorRes;
        if (selectedPriorityFilter == null) {
            label = "Tất cả";
            textColorRes = R.color.agri_error_red;
            bgColorRes = R.color.accent_red_light;
        } else {
            switch (selectedPriorityFilter) {
                case DANGER:
                    label = "Nguy hiểm";
                    textColorRes = R.color.agri_error_red;
                    bgColorRes = R.color.accent_red_light;
                    break;
                case WARNING:
                    label = "Cảnh báo";
                    textColorRes = R.color.agri_tertiary_yellow;
                    bgColorRes = R.color.accent_yellow_light;
                    break;
                case INFO:
                default:
                    label = "Thông tin";
                    textColorRes = R.color.agri_secondary_blue;
                    bgColorRes = R.color.accent_blue_light;
                    break;
            }
        }
        binding.chipFilterPriority.setText(label);
        binding.chipFilterPriority.setTextColor(ContextCompat.getColor(requireContext(), textColorRes));
        binding.chipFilterPriority.setChipBackgroundColor(
                ColorStateList.valueOf(ContextCompat.getColor(requireContext(), bgColorRes)));
    }

    private void showAlertDetailDialog(@NonNull AlertMessage alert) {
        if (getContext() == null) return;
        String priorityText;
        switch (alert.getPriority()) {
            case DANGER:
                priorityText = "Mức độ: Nguy hiểm";
                break;
            case WARNING:
                priorityText = "Mức độ: Cảnh báo";
                break;
            case INFO:
            default:
                priorityText = "Mức độ: Thông tin";
                break;
        }
        String timestamp = alert.getTimestamp() != null && !alert.getTimestamp().trim().isEmpty()
                ? alert.getTimestamp().trim()
                : "--";
        String body = priorityText
                + "\nThời gian: " + timestamp
                + "\n\n" + (alert.getContent() != null ? alert.getContent() : "");

        new AlertDialog.Builder(requireContext())
                .setTitle(alert.getTitle())
                .setMessage(body)
                .setPositiveButton("Đóng", null)
                .show();
    }

    @Override
    public void onDestroyView() {
        handler.removeCallbacks(poll);
        if (editor != null) editor.dismiss();
        editor = null;
        super.onDestroyView();
        binding = null;
    }
}
