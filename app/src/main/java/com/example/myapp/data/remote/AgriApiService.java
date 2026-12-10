package com.example.myapp.data.remote;

import com.google.gson.JsonObject;
import retrofit2.Call;
import retrofit2.http.Body;
import retrofit2.http.POST;

public interface AgriApiService {
    @POST("agri/accounts/register")
    Call<JsonObject> register(@Body JsonObject body);


    // Auth endpoints
    @POST("api/auth/login")
    Call<JsonObject> login(@Body JsonObject loginRequest);

    // Quên mật khẩu - ThingsBoard Endpoint
    @POST("api/noauth/resetPasswordByEmail")
    Call<Void> resetPasswordByEmail(@Body JsonObject forgotPasswordRequest);
}
