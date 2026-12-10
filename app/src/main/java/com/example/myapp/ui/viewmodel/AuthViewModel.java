package com.example.myapp.ui.viewmodel;

import android.app.Application;

import androidx.annotation.NonNull;
import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import com.example.myapp.data.local.SessionManager;
import com.example.myapp.data.remote.AgriApiService;
import com.example.myapp.data.remote.ApiClient;
import com.example.myapp.data.remote.SingleLiveEvent;
import com.example.myapp.data.remote.ThingsBoardParser;
import com.example.myapp.data.repository.AgriRepositoryImpl;
import com.google.gson.JsonObject;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import retrofit2.Call;
import retrofit2.Callback;
import retrofit2.Response;

public class AuthViewModel extends AndroidViewModel {

    public static final String REGISTER_BACKEND_REQUIRED = "BACKEND_REQUIRED";

    private final SessionManager sessionManager;
    private final ExecutorService authExecutor = Executors.newSingleThreadExecutor();

    private final MutableLiveData<Boolean> isLoading = new MutableLiveData<>(false);
    private final SingleLiveEvent<String> loginResult = new SingleLiveEvent<>();
    private final SingleLiveEvent<String> registerResult = new SingleLiveEvent<>();
    private final SingleLiveEvent<String> forgotPasswordResult = new SingleLiveEvent<>();
    private final SingleLiveEvent<String> errorMessage = new SingleLiveEvent<>();

    public AuthViewModel(@NonNull Application application) {
        super(application);
        sessionManager = SessionManager.getInstance(application);
    }

    // ───── Getters cho UI observe ─────
    public LiveData<Boolean> isLoading() { return isLoading; }
    public LiveData<String> getLoginResult() { return loginResult; }
    public LiveData<String> getRegisterResult() { return registerResult; }
    public LiveData<String> getForgotPasswordResult() { return forgotPasswordResult; }
    public LiveData<String> getErrorMessage() { return errorMessage; }

    public String getServerUrl() {
        return sessionManager.getServerUrl();
    }

    public boolean setServerUrl(String url) {
        boolean saved = sessionManager.setServerUrl(url);
        if (saved) {
            ApiClient.resetClient();
        }
        return saved;
    }

    private AgriApiService getApiService() {
        return ApiClient.getClient(getApplication()).create(AgriApiService.class);
    }

    public static String extractLoginToken(JsonObject data) {
        String token = ThingsBoardParser.getString(data, "token");
        if (token == null) {
            return null;
        }
        String trimmed = token.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    // ───── ĐĂNG NHẬP ─────
    public void login(String email, String password) {
        if (Boolean.TRUE.equals(isLoading.getValue())) return;
        String endpoint = sessionManager.getServerUrl();
        ApiClient.resetAuthErrorEvent();
        isLoading.setValue(true);

        JsonObject body = new JsonObject();
        body.addProperty("username", email);
        body.addProperty("password", password);

        getApiService().login(body).enqueue(new Callback<JsonObject>() {
            @Override
            public void onResponse(Call<JsonObject> call, Response<JsonObject> response) {
                if (!endpoint.equals(sessionManager.getServerUrl())) {
                    isLoading.setValue(false);
                    errorMessage.setValue("Server đã thay đổi. Vui lòng đăng nhập lại.");
                    return;
                }
                if (response.isSuccessful() && response.body() != null) {
                    String token = extractLoginToken(response.body());
                    if (token != null) {
                        ApiClient.resetAuthErrorEvent();
                        sessionManager.clearActiveDevice();
                        sessionManager.saveUserEmail(email);
                        sessionManager.saveToken(token);

                        // Xóa sạch cache tài khoản cũ rồi đồng bộ danh sách thiết bị & dữ liệu thật từ ThingsBoard
                        authExecutor.execute(() -> {
                            AgriRepositoryImpl repo = AgriRepositoryImpl.getInstance(getApplication());
                            repo.clearLocalDataSync();
                            isLoading.postValue(false);
                            loginResult.postValue("OK");
                        });
                    } else {
                        isLoading.postValue(false);
                        errorMessage.postValue("Phản hồi không hợp lệ từ server");
                    }
                } else {
                    isLoading.postValue(false);
                    errorMessage.postValue("Sai tài khoản hoặc mật khẩu (Mã lỗi " + response.code() + ")");
                }
            }

            @Override
            public void onFailure(Call<JsonObject> call, Throwable t) {
                isLoading.postValue(false);
                android.util.Log.e("API_ERROR", "Lỗi mạng chi tiết (Login): ", t);
                errorMessage.postValue("Lỗi kết nối tới Server: " + t.getMessage());
            }
        });
    }

    public void register(String email, String password) {
        if (Boolean.TRUE.equals(isLoading.getValue())) return;
        JsonObject body = new JsonObject();
        body.addProperty("email", email.trim());
        body.addProperty("password", password);
        isLoading.setValue(true);
        getApiService().register(body).enqueue(new Callback<JsonObject>() {
            @Override public void onResponse(Call<JsonObject> call, Response<JsonObject> response) {
                isLoading.setValue(false);
                if (response.code() == 201 && response.body() != null) {
                    registerResult.setValue("OK");
                } else {
                    String message;
                    switch (response.code()) {
                        case 400: message = "Kiểm tra địa chỉ email và yêu cầu mật khẩu của server."; break;
                        case 409: message = "Email đã được sử dụng. Hãy đăng nhập."; break;
                        case 429: message = "Có quá nhiều yêu cầu. Vui lòng thử lại sau."; break;
                        default: message = "Dịch vụ đăng ký chưa sẵn sàng (HTTP " + response.code() + ").";
                    }
                    errorMessage.setValue(message);
                }
            }
            @Override public void onFailure(Call<JsonObject> call, Throwable t) {
                isLoading.setValue(false);
                if (!call.isCanceled()) errorMessage.setValue("Chưa nhận được xác nhận từ server. Hãy thử đăng nhập trước khi đăng ký lại.");
            }
        });
    }
    // ───── QUÊN MẬT KHẨU (THINGSBOARD REST API) ─────
    public void forgotPassword(String email) {
        isLoading.setValue(true);

        JsonObject body = new JsonObject();
        body.addProperty("email", email);

        getApiService().resetPasswordByEmail(body).enqueue(new Callback<Void>() {
            @Override
            public void onResponse(Call<Void> call, Response<Void> response) {
                isLoading.postValue(false);
                if (response.isSuccessful()) {
                    forgotPasswordResult.postValue("OK");
                } else if (response.code() == 404) {
                    errorMessage.postValue("Không tìm thấy tài khoản với email này trên hệ thống!");
                } else {
                    errorMessage.postValue("Lỗi gửi email (" + response.code() + "). Hãy kiểm tra cấu hình Mail Server trên ThingsBoard.");
                }
            }

            @Override
            public void onFailure(Call<Void> call, Throwable t) {
                isLoading.postValue(false);
                android.util.Log.e("API_ERROR", "Lỗi mạng chi tiết (Forgot Password): ", t);
                errorMessage.postValue("Lỗi kết nối tới Server: " + t.getMessage());
            }
        });
    }

    @Override
    protected void onCleared() {
        super.onCleared();
        authExecutor.shutdownNow();
    }
}
