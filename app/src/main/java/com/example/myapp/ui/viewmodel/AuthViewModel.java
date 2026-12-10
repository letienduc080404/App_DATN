package com.example.myapp.ui.viewmodel;

import android.app.Application;
import androidx.annotation.NonNull;
import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import com.example.myapp.data.local.SessionManager;
import com.example.myapp.data.local.ServerSettings;
import com.example.myapp.data.remote.AgriApiService;
import com.example.myapp.data.remote.ApiClient;
import com.google.gson.JsonObject;
import retrofit2.Call;
import retrofit2.Callback;
import retrofit2.Response;

/** Account registration and login on the selected ThingsBoard installation. */
public class AuthViewModel extends AndroidViewModel {
    private final MutableLiveData<Boolean> loading = new MutableLiveData<>(false);
    private final MutableLiveData<String> loginResult = new MutableLiveData<>();
    private final MutableLiveData<String> registerResult = new MutableLiveData<>();
    private final MutableLiveData<String> forgotResult = new MutableLiveData<>();
    private final MutableLiveData<String> error = new MutableLiveData<>();
    private Call<JsonObject> loginCall;
    private Call<Void> resetCall;

    public AuthViewModel(@NonNull Application application) { super(application); }
    public LiveData<Boolean> isLoading() { return loading; }
    public LiveData<String> getLoginResult() { return loginResult; }
    public LiveData<String> getRegisterResult() { return registerResult; }
    public LiveData<String> getForgotPasswordResult() { return forgotResult; }
    public LiveData<String> getErrorMessage() { return error; }

    public void login(String email, String password) {
        if (Boolean.TRUE.equals(loading.getValue())) return;
        loading.setValue(true);
        String endpoint = new ServerSettings(getApplication()).getUrl();
        JsonObject body = new JsonObject();
        body.addProperty("username", email.trim());
        body.addProperty("password", password);
        loginCall = ApiClient.getClient(getApplication()).create(AgriApiService.class).login(body);
        loginCall.enqueue(new Callback<JsonObject>() {
            public void onResponse(Call<JsonObject> call, Response<JsonObject> response) {
                loading.setValue(false);
                if (!endpoint.equals(new ServerSettings(getApplication()).getUrl())) {
                    error.setValue("Server đã thay đổi. Vui lòng đăng nhập lại."); return;
                }
                if (response.isSuccessful() && response.body() != null) {
                    try {
                        String token = response.body().get("token").getAsString();
                        if (token.trim().isEmpty()) throw new IllegalArgumentException();
                        SessionManager.getInstance(getApplication()).saveToken(token);
                        ApiClient.resetAuthError();
                        loginResult.setValue("OK");
                    } catch (RuntimeException e) { error.setValue("Server trả về phiên đăng nhập không hợp lệ."); }
                } else {
                    error.setValue(response.code() == 401 ? "Sai tài khoản hoặc mật khẩu ThingsBoard."
                            : "Đăng nhập thất bại (HTTP " + response.code() + "). Kiểm tra server/ngrok.");
                }
            }
            public void onFailure(Call<JsonObject> call, Throwable t) {
                loading.setValue(false);
                if (!call.isCanceled()) error.setValue("Không kết nối được server. Kiểm tra mạng và URL ngrok.");
            }
        });
    }
    public void register(String email, String password) {
        if (Boolean.TRUE.equals(loading.getValue())) return;
        JsonObject body = new JsonObject();
        body.addProperty("email", email.trim());
        body.addProperty("password", password);
        loading.setValue(true);
        loginCall = ApiClient.getClient(getApplication()).create(AgriApiService.class).register(body);
        loginCall.enqueue(new Callback<JsonObject>() {
            @Override public void onResponse(Call<JsonObject> call, Response<JsonObject> response) {
                loading.setValue(false);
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
                    error.setValue(message);
                }
            }
            @Override public void onFailure(Call<JsonObject> call, Throwable t) {
                loading.setValue(false);
                if (!call.isCanceled()) error.setValue("Chưa nhận được xác nhận từ server. Hãy thử đăng nhập trước khi đăng ký lại.");
            }
        });
    }
    public void forgotPassword(String email) {
        if (Boolean.TRUE.equals(loading.getValue())) return;
        JsonObject body = new JsonObject();
        body.addProperty("email", email.trim());
        loading.setValue(true);
        resetCall = ApiClient.getClient(getApplication()).create(AgriApiService.class).requestPasswordReset(body);
        resetCall.enqueue(new Callback<Void>() {
            @Override public void onResponse(Call<Void> call, Response<Void> response) {
                loading.setValue(false);
                if (response.isSuccessful()) forgotResult.setValue("OK");
                else error.setValue("Server chưa tiếp nhận yêu cầu khôi phục mật khẩu.");
            }
            @Override public void onFailure(Call<Void> call, Throwable t) {
                loading.setValue(false);
                if (!call.isCanceled()) error.setValue("Không kết nối được server. Vui lòng thử lại.");
            }
        });
    }
    @Override protected void onCleared() {
        if (loginCall != null) loginCall.cancel();
        if (resetCall != null) resetCall.cancel();
    }
}
