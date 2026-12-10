package com.example.myapp.data.remote;

import com.google.gson.JsonObject;
import com.google.gson.JsonArray;
import retrofit2.http.Body;
import retrofit2.http.POST;

import retrofit2.Call;
import retrofit2.http.GET;
import retrofit2.http.Header;
import retrofit2.http.Path;
import retrofit2.http.Query;

public interface ThingsBoardApi {
    @GET("api/plugins/telemetry/DEVICE/{id}/values/attributes/{scope}")
    Call<JsonArray> getConfig(@Path("id") String deviceId, @Path("scope") String scope, @Query("keys") String keys);

    @POST("api/plugins/telemetry/DEVICE/{id}/SHARED_SCOPE")
    Call<Void> saveConfig(@Path("id") String deviceId, @Body JsonObject changes);

    @GET("api/auth/user")
    Call<JsonObject> getCurrentUser();

    @GET("api/tenant/devices")
    Call<JsonObject> getTenantDevices(@Query("pageSize") int size, @Query("page") int page);

    @GET("api/customer/{customerId}/devices")
    Call<JsonObject> getCustomerDevices(@Path("customerId") String customerId,
                                        @Query("pageSize") int size, @Query("page") int page);
    
    // API lấy dữ liệu Telemetry (timeseries) từ ThingsBoard
    @GET("api/plugins/telemetry/{entityType}/{entityId}/values/timeseries")
    Call<JsonObject> getLatestTelemetry(
            @Path("entityType") String entityType,
            @Path("entityId") String entityId,
            @Query("keys") String keys
    );
}
