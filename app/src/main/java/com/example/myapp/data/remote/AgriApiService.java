package com.example.myapp.data.remote;

import com.google.gson.JsonObject;
import retrofit2.Call;
import retrofit2.http.Body;
import retrofit2.http.POST;

public interface AgriApiService {
    
    // Auth endpoints
    @POST("api/auth/login")
    Call<JsonObject> login(@Body JsonObject loginRequest);

    @POST("agri/accounts/register")
    Call<JsonObject> register(@Body JsonObject request);

    @POST("api/noauth/resetPasswordByEmail")
    Call<Void> requestPasswordReset(@Body JsonObject request);

}
