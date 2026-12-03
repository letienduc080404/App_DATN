package com.example.myapp.ui.auth;

import android.os.Bundle;
import android.util.Patterns;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.lifecycle.ViewModelProvider;

import com.example.myapp.databinding.ActivityRegisterBinding;
import com.example.myapp.ui.UiInsetsHelper;
import com.example.myapp.ui.viewmodel.AuthViewModel;

public class RegisterActivity extends AppCompatActivity {

    private ActivityRegisterBinding binding;
    private AuthViewModel viewModel;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityRegisterBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        UiInsetsHelper.applyAuthScreenInsets(
                this,
                binding.layoutRegisterRoot,
                false,
                binding.btnBack,
                binding.btnServerConfig
        );

        viewModel = new ViewModelProvider(this).get(AuthViewModel.class);

        setupListeners();
        observeViewModel();
    }

    private void setupListeners() {
        // Nút quay lại
        binding.btnBack.setOnClickListener(v -> finish());

        // Nút Đăng ký
        binding.btnRegister.setOnClickListener(v -> {
            String email = binding.etEmail.getText().toString().trim();
            String password = binding.etPassword.getText().toString().trim();
            String confirmPassword = binding.etConfirmPassword.getText().toString().trim();
            String deviceName = binding.etDeviceName.getText().toString().trim();

            // Validate
            if (email.isEmpty()) {
                binding.tilEmail.setError("Vui lòng nhập email");
                return;
            }
            if (!Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
                binding.tilEmail.setError("Email không đúng định dạng");
                return;
            }
            binding.tilEmail.setError(null);

            if (password.isEmpty()) {
                binding.tilPassword.setError("Vui lòng nhập mật khẩu");
                return;
            }
            if (password.length() < 6) {
                binding.tilPassword.setError("Mật khẩu phải có ít nhất 6 ký tự");
                return;
            }
            binding.tilPassword.setError(null);

            if (!password.equals(confirmPassword)) {
                binding.tilConfirmPassword.setError("Mật khẩu không khớp");
                return;
            }
            binding.tilConfirmPassword.setError(null);

            if (deviceName.isEmpty()) {
                binding.tilDeviceName.setError("Vui lòng nhập tên trạm đo");
                return;
            }
            binding.tilDeviceName.setError(null);

            viewModel.register(email, password, deviceName);
        });

        // Cấu hình máy chủ
        binding.btnServerConfig.setOnClickListener(v -> ServerConfigDialogHelper.show(this, viewModel));

        // Chuyển về Đăng nhập
        binding.tvGoLogin.setOnClickListener(v -> finish());
    }

    private void observeViewModel() {
        // Loading state
        viewModel.isLoading().observe(this, isLoading -> {
            binding.btnRegister.setEnabled(!isLoading);
            binding.btnRegister.setText(isLoading ? "Đang xử lý..." : "TẠO TÀI KHOẢN");
        });

        // Hướng dẫn đăng ký khi chờ nối Backend riêng
        viewModel.getRegisterResult().observe(this, result -> {
            if (AuthViewModel.REGISTER_BACKEND_REQUIRED.equals(result)) {
                new AlertDialog.Builder(this)
                        .setTitle("Chưa hỗ trợ tự đăng ký")
                        .setMessage("Vì lý do bảo mật, tài khoản quản trị không lưu trên ứng dụng. Tính năng tự đăng ký đang chờ kết nối Backend riêng — vui lòng liên hệ quản trị viên ThingsBoard để được cấp tài khoản.")
                        .setPositiveButton("Quay lại Đăng nhập", (dialog, which) -> finish())
                        .setNegativeButton("Đóng", null)
                        .show();
            }
        });

        // Lỗi
        viewModel.getErrorMessage().observe(this, error -> {
            if (error != null && !error.isEmpty()) {
                Toast.makeText(this, error, Toast.LENGTH_LONG).show();
            }
        });
    }
}
