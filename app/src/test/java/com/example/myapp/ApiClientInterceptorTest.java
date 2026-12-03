package com.example.myapp;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.example.myapp.data.remote.ApiClient;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.OutputStream;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * Kiểm thử ApiClient Auth/ngrok/401 Interceptor bằng JDK com.sun.net.httpserver.HttpServer thật trên localhost.
 */
public class ApiClientInterceptorTest {

    private Object httpServer;
    private Method stopServerMethod;
    private int port;

    private final AtomicInteger responseCode = new AtomicInteger(200);
    private final AtomicReference<String> lastPath = new AtomicReference<>();
    private final AtomicReference<String> lastAuthHeader = new AtomicReference<>();
    private final AtomicReference<String> lastNgrokHeader = new AtomicReference<>();

    @Before
    public void setUp() throws Exception {
        // Android Gradle Plugin biên dịch unit test với bootclasspath Android nên jdk.httpserver không nằm trên compile classpath;
        // dùng reflection gọi trực tiếp com.sun.net.httpserver.HttpServer thật có sẵn trong JVM khi chạy test.
        Class<?> httpServerClass = Class.forName("com.sun.net.httpserver.HttpServer");
        Class<?> httpHandlerClass = Class.forName("com.sun.net.httpserver.HttpHandler");
        Class<?> exchangeClass = Class.forName("com.sun.net.httpserver.HttpExchange");

        Method createMethod = httpServerClass.getMethod("create", InetSocketAddress.class, int.class);
        Method getAddressMethod = httpServerClass.getMethod("getAddress");
        Method createContextMethod = httpServerClass.getMethod("createContext", String.class, httpHandlerClass);
        Method startMethod = httpServerClass.getMethod("start");
        stopServerMethod = httpServerClass.getMethod("stop", int.class);

        Method getRequestHeaders = exchangeClass.getMethod("getRequestHeaders");
        Method getRequestUri = exchangeClass.getMethod("getRequestURI");
        Method sendResponseHeaders = exchangeClass.getMethod("sendResponseHeaders", int.class, long.class);
        Method getResponseBody = exchangeClass.getMethod("getResponseBody");

        httpServer = createMethod.invoke(null, new InetSocketAddress("127.0.0.1", 0), 0);
        InetSocketAddress addr = (InetSocketAddress) getAddressMethod.invoke(httpServer);
        port = addr.getPort();

        Object handlerProxy = Proxy.newProxyInstance(
                httpHandlerClass.getClassLoader(),
                new Class<?>[]{httpHandlerClass},
                (proxy, method, args) -> {
                    if (!"handle".equals(method.getName()) || args == null || args.length == 0) {
                        return null;
                    }
                    Object exchange = args[0];
                    @SuppressWarnings("unchecked")
                    Map<String, List<String>> headers =
                            (Map<String, List<String>>) getRequestHeaders.invoke(exchange);
                    URI uri = (URI) getRequestUri.invoke(exchange);

                    lastPath.set(uri.getPath());
                    lastAuthHeader.set(findHeaderIgnoreCase(headers, "X-Authorization"));
                    lastNgrokHeader.set(findHeaderIgnoreCase(headers, "ngrok-skip-browser-warning"));

                    byte[] payload = "{}".getBytes(StandardCharsets.UTF_8);
                    sendResponseHeaders.invoke(exchange, responseCode.get(), (long) payload.length);
                    try (OutputStream os = (OutputStream) getResponseBody.invoke(exchange)) {
                        os.write(payload);
                    }
                    return null;
                }
        );

        createContextMethod.invoke(httpServer, "/", handlerProxy);
        startMethod.invoke(httpServer);
    }

    @After
    public void tearDown() throws Exception {
        if (httpServer != null && stopServerMethod != null) {
            stopServerMethod.invoke(httpServer, 0);
        }
    }

    private static String findHeaderIgnoreCase(Map<String, List<String>> headers, String target) {
        if (headers == null) {
            return null;
        }
        for (Map.Entry<String, List<String>> entry : headers.entrySet()) {
            if (entry.getKey() != null && entry.getKey().equalsIgnoreCase(target)) {
                List<String> values = entry.getValue();
                return (values != null && !values.isEmpty()) ? values.get(0) : null;
            }
        }
        return null;
    }

    private static OkHttpClient createClient(ApiClient.SessionAuthBridge bridge, boolean routeNgrokToLocalhost) {
        OkHttpClient.Builder builder = new OkHttpClient.Builder()
                .addInterceptor(ApiClient.createAuthInterceptor(bridge));
        if (routeNgrokToLocalhost) {
            builder.dns(hostname -> Collections.singletonList(InetAddress.getByName("127.0.0.1")));
        }
        return builder.build();
    }

    @Test
    public void interceptor_attachesSessionTokenAndSkipsAuthEndpoints() throws Exception {
        AtomicReference<String> tokenRef = new AtomicReference<>("jwt.session.token");
        AtomicBoolean cleared = new AtomicBoolean(false);
        AtomicBoolean authErrorFired = new AtomicBoolean(false);

        ApiClient.SessionAuthBridge bridge = new ApiClient.SessionAuthBridge() {
            @Override public String getToken() { return tokenRef.get(); }
            @Override public void clearSession() { cleared.set(true); }
            @Override public void notifyAuthError() { authErrorFired.set(true); }
        };

        OkHttpClient client = createClient(bridge, false);

        // Protected endpoint: phải tự động gắn X-Authorization, không gắn header ngrok cho 127.0.0.1
        try (Response res = client.newCall(
                new Request.Builder().url("http://127.0.0.1:" + port + "/api/tenant/devices").build()
        ).execute()) {
            assertEquals(200, res.code());
        }
        assertEquals("Bearer jwt.session.token", lastAuthHeader.get());
        assertNull(lastNgrokHeader.get());
        assertFalse(cleared.get());
        assertFalse(authErrorFired.get());

        // Endpoint auth (login / noauth): không được tự gắn token phiên
        try (Response res = client.newCall(
                new Request.Builder().url("http://127.0.0.1:" + port + "/api/auth/login").build()
        ).execute()) {
            assertEquals(200, res.code());
        }
        assertNull(lastAuthHeader.get());

        try (Response res = client.newCall(
                new Request.Builder().url("http://127.0.0.1:" + port + "/api/noauth/activate").build()
        ).execute()) {
            assertEquals(200, res.code());
        }
        assertNull(lastAuthHeader.get());
    }

    @Test
    public void interceptor_preservesExplicitAuthHeaderAndAddsNgrokHeaderForNgrokHost() throws Exception {
        AtomicBoolean cleared = new AtomicBoolean(false);
        AtomicBoolean authErrorFired = new AtomicBoolean(false);

        ApiClient.SessionAuthBridge bridge = new ApiClient.SessionAuthBridge() {
            @Override public String getToken() { return "user.session.jwt"; }
            @Override public void clearSession() { cleared.set(true); }
            @Override public void notifyAuthError() { authErrorFired.set(true); }
        };

        OkHttpClient client = createClient(bridge, true);
        responseCode.set(401);

        // Request có header X-Authorization tường minh tới host ngrok:
        // phải giữ nguyên header đó, gắn ngrok-skip-browser-warning, và KHÔNG xóa session khi 401
        try (Response res = client.newCall(
                new Request.Builder()
                        .url("http://agriguard.ngrok-free.dev:" + port + "/api/tenant")
                        .header("X-Authorization", "Bearer explicit.sysadmin.jwt")
                        .build()
        ).execute()) {
            assertEquals(401, res.code());
        }

        assertEquals("/api/tenant", lastPath.get());
        assertEquals("Bearer explicit.sysadmin.jwt", lastAuthHeader.get());
        assertEquals("true", lastNgrokHeader.get());
        assertFalse(cleared.get());
        assertFalse(authErrorFired.get());
    }

    @Test
    public void interceptor_clearsSessionAndFiresAuthErrorOnSession401() throws Exception {
        AtomicReference<String> tokenRef = new AtomicReference<>("expired.jwt.token");
        AtomicBoolean cleared = new AtomicBoolean(false);
        AtomicBoolean authErrorFired = new AtomicBoolean(false);

        ApiClient.SessionAuthBridge bridge = new ApiClient.SessionAuthBridge() {
            @Override public String getToken() { return tokenRef.get(); }
            @Override public void clearSession() {
                cleared.set(true);
                tokenRef.set(null);
            }
            @Override public void notifyAuthError() { authErrorFired.set(true); }
        };

        OkHttpClient client = createClient(bridge, false);
        responseCode.set(401);

        try (Response res = client.newCall(
                new Request.Builder().url("http://127.0.0.1:" + port + "/api/plugins/telemetry/DEVICE/1/values/timeseries").build()
        ).execute()) {
            assertEquals(401, res.code());
        }

        assertTrue(cleared.get());
        assertTrue(authErrorFired.get());
    }
}
