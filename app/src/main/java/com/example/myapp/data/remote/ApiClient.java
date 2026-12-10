package com.example.myapp.data.remote;

import android.content.Context;
import androidx.lifecycle.LiveData;

import com.example.myapp.BuildConfig;
import com.example.myapp.data.local.SessionManager;

import okhttp3.logging.HttpLoggingInterceptor;
import okhttp3.Interceptor;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import retrofit2.Retrofit;
import retrofit2.converter.gson.GsonConverterFactory;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

public class ApiClient {
    public interface SessionAuthBridge {
        String getToken();
        void clearSession();
        void notifyAuthError();
    }

    private static volatile Retrofit retrofit = null;
    private static volatile String currentBaseUrl = null;
    private static volatile String clientToken;
    
    // Sự kiện Auth Error (SingleLiveEvent) để UI có thể observe và chỉ kích hoạt một lần duy nhất khi có lỗi 401 thật
    private static final SingleLiveEvent<Boolean> authErrorEvent = new SingleLiveEvent<>();

    public static LiveData<Boolean> getAuthErrorEvent() {
        return authErrorEvent;
    }

    public static void resetAuthErrorEvent() {
        authErrorEvent.reset();
    }

    public static synchronized void resetClient() {
        retrofit = null;
        currentBaseUrl = null;
        clientToken = null;
    }

    public static HttpLoggingInterceptor.Level resolveLoggingLevel(boolean isDebug) {
        return HttpLoggingInterceptor.Level.NONE;
    }

    public static Interceptor createAuthInterceptor(SessionAuthBridge authBridge) {
        return chain -> {
            Request originalRequest = chain.request();
            Request.Builder requestBuilder = originalRequest.newBuilder();

            String host = originalRequest.url().host();
            if (host != null && host.toLowerCase(Locale.ROOT).contains("ngrok")) {
                requestBuilder.header("ngrok-skip-browser-warning", "true");
            }

            String path = originalRequest.url().encodedPath();

            // Bỏ qua xác thực cho các endpoint liên quan đến auth
            if (path.contains("login") || path.contains("register")
                    || path.contains("forgot-password") || path.contains("noauth")) {
                return chain.proceed(requestBuilder.build());
            }

            // Đính kèm token từ Session nếu request chưa tự truyền header X-Authorization
            boolean hasExplicitAuthHeader = originalRequest.header("X-Authorization") != null;
            if (!hasExplicitAuthHeader && authBridge != null) {
                String token = authBridge.getToken();
                if (token != null && !token.isEmpty()) {
                    requestBuilder.header("X-Authorization", "Bearer " + token);
                }
            }

            Request newRequest = requestBuilder.build();
            Response response = chain.proceed(newRequest);

            // Bắt lỗi 401 Unauthorized (chỉ kích hoạt khi request dùng token phiên đăng nhập hiện tại)
            if (response.code() == 401 && !hasExplicitAuthHeader && authBridge != null) {
                String curToken = authBridge.getToken();
                if (curToken != null && ("Bearer " + curToken).equals(newRequest.header("X-Authorization"))) {
                    authBridge.clearSession();
                    authBridge.notifyAuthError();
                }
            }

            return response;
        };
    }

    public static Retrofit getClient(Context context) {
        SessionManager sessionManager = SessionManager.getInstance(context);
        String baseUrl = sessionManager.getServerUrl();
        if (retrofit == null || !baseUrl.equals(currentBaseUrl) || !java.util.Objects.equals(clientToken, sessionManager.getToken())) {
            synchronized (ApiClient.class) {
                baseUrl = sessionManager.getServerUrl();
                if (retrofit == null || !baseUrl.equals(currentBaseUrl) || !java.util.Objects.equals(clientToken, sessionManager.getToken())) {
                    // 1. Logic Auth & ngrok Header Interceptor
                    final String endpoint = baseUrl;
                    final String expectedToken = sessionManager.getToken();
                    Interceptor authInterceptor = createAuthInterceptor(new SessionAuthBridge() {
                        @Override public String getToken() {
                            return java.util.Objects.equals(expectedToken, sessionManager.getToken()) ? expectedToken : null;
                        }
                        @Override public void clearSession() { sessionManager.clearSession(); }
                        @Override public void notifyAuthError() { authErrorEvent.postValue(true); }
                    });

                    // Không ghi thông tin đăng nhập, telemetry hoặc nội dung phản hồi vào Logcat.
                    HttpLoggingInterceptor loggingInterceptor = new HttpLoggingInterceptor();
                    loggingInterceptor.setLevel(resolveLoggingLevel(BuildConfig.DEBUG));

                    OkHttpClient client = new OkHttpClient.Builder()
                            .followRedirects(false)
                            .addInterceptor(chain -> {
                                if (!endpoint.equals(sessionManager.getServerUrl())
                                        || !java.util.Objects.equals(expectedToken, sessionManager.getToken()))
                                    throw new java.io.IOException("Phiên kết nối đã thay đổi.");
                                return chain.proceed(chain.request());
                            })
                            .addInterceptor(loggingInterceptor)
                            .addInterceptor(authInterceptor)
                            .connectTimeout(15, TimeUnit.SECONDS)
                            .readTimeout(20, TimeUnit.SECONDS)  // Tăng lên 20s cho mạng yếu đồng ruộng
                            .writeTimeout(15, TimeUnit.SECONDS) // Chống ANR khi upload dữ liệu
                            .build();

                    retrofit = new Retrofit.Builder()
                            .baseUrl(baseUrl)
                            .client(client)
                            .addConverterFactory(GsonConverterFactory.create())
                            .build();
                    currentBaseUrl = baseUrl;
                    clientToken = expectedToken;
                }
            }
        }
        return retrofit;
    }
}
