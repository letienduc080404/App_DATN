package com.example.myapp.ui.fragments;

import android.content.res.ColorStateList;
import android.os.Bundle;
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
import com.example.myapp.databinding.FragmentAlertBinding;
import com.example.myapp.domain.model.AlertMessage;
import com.example.myapp.ui.viewmodel.AlertViewModel;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class AlertFragment extends Fragment {

    private FragmentAlertBinding binding;
    private AlertViewModel viewModel;
    private AlertAdapter adapter;
    private List<AlertMessage> allAlerts = Collections.emptyList();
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

        observeViewModel();
    }

    private void observeViewModel() {
        viewModel.getAlerts().observe(getViewLifecycleOwner(), alerts -> {
            if (binding == null) return;
            allAlerts = alerts != null ? alerts : Collections.emptyList();
            applyAlertFilter();
        });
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
        super.onDestroyView();
        binding = null;
    }
}
