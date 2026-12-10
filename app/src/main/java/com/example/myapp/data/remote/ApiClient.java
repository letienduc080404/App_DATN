package com.example.myapp.data.remote;

import android.content.Context;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import com.example.myapp.data.local.ServerSettings;
import com.example.myapp.data.local.SessionManager;
import java.util.concurrent.TimeUnit;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import retrofit2.Retrofit;
import retrofit2.converter.gson.GsonConverterFactory;

public final class ApiClient {
    private static Retrofit cachedClient;
    private static String cachedUrl, cachedToken;
    private static final MutableLiveData<Boolean> authErrorEvent = new MutableLiveData<>(false);
    public static LiveData<Boolean> getAuthErrorEvent() { return authErrorEvent; }
    public static void resetAuthError() { authErrorEvent.setValue(false); }

    public static synchronized Retrofit getClient(Context context) {
        Context appContext = context.getApplicationContext();
        SessionManager session = SessionManager.getInstance(context);
        String token = session.getToken();
        String url = new ServerSettings(context).getUrl();
        if (cachedClient != null && url.equals(cachedUrl) && java.util.Objects.equals(token, cachedToken)) return cachedClient;
        // Capture the endpoint/token together: an old request must never acquire a new user's token.
        OkHttpClient client = new OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS)
                .callTimeout(35, TimeUnit.SECONDS)
                .addInterceptor(chain -> {
                    Request original = chain.request();
                    String path = original.url().encodedPath();
                    boolean login = path.equals("/api/auth/login") || path.equals("/agri/accounts/register")
                            || path.equals("/api/noauth/resetPasswordByEmail");
                    Request.Builder builder = original.newBuilder().header("Accept", "application/json")
                            .header("ngrok-skip-browser-warning", "true");
                    if (!login && token != null && !token.isEmpty()) builder.header("X-Authorization", "Bearer " + token);
                    Response response = chain.proceed(builder.build());
                    if (!login && response.code() == 401 && token != null && token.equals(session.getToken())
                            && url.equals(new ServerSettings(appContext).getUrl())) {
                        session.clearSession();
                        authErrorEvent.postValue(true);
                    }
                    return response;
                }).build();
        cachedUrl = url; cachedToken = token;
        cachedClient = new Retrofit.Builder().baseUrl(url).client(client)
                .addConverterFactory(GsonConverterFactory.create()).build();
        return cachedClient;
    }
}
