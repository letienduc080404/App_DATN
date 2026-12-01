# 📱 AgriGuard Monitor (`App_DATN`)

Ứng dụng Android giám sát nông nghiệp thông minh (**AgriGuard IoT**), kết nối trực tiếp với máy chủ **ThingsBoard** để theo dõi dữ liệu cảm biến đất/nước theo thời gian thực, quản lý nhiều trạm quan trắc trên bản đồ **Google Maps**, nhận cảnh báo từ hệ thống và trò chuyện với trợ lý nông nghiệp **Gemini AI**.

---

## ✨ 1. Tính năng chính

* **Xác thực & Quản lý máy chủ ThingsBoard (`TENANT_ADMIN`)**:
  * Đăng nhập bằng JWT (`X-Authorization: Bearer <token>`), lưu phiên bảo mật bằng `EncryptedSharedPreferences`.
  * Tự động đăng ký Tenant, tài khoản `TENANT_ADMIN` và thiết bị mặc định trực tiếp qua API ThingsBoard; hỗ trợ quên mật khẩu qua email.
  * Cho phép đổi URL máy chủ ngay trên màn hình Đăng nhập/Đăng ký (`ServerConfigDialogHelper`), mặc định kết nối qua URL public **ngrok** (`BuildConfig.SERVER_URL`) và tự động thêm header `ngrok-skip-browser-warning: true` để tránh trang cảnh báo của ngrok free.
* **Dashboard thông số trực tiếp**:
  * Hiển thị 8 chỉ số nông nghiệp: **Độ ẩm đất (`%`)**, **Độ pH (`pH`)**, **Mực nước (`cm`)**, **Nhiệt độ (`°C`)**, **Nitơ N (`mg/kg`)**, **Photpho P (`mg/kg`)**, **Kali K (`mg/kg`)**, và **Độ mặn EC (`mS/cm`)**.
  * Tự động làm mới mỗi 5 giây, hiển thị thời gian đo thật từ ThingsBoard và trạng thái `● Trực tuyến` / `● Ngoại tuyến` theo thuộc tính `active` của thiết bị trên server.
  * Hỗ trợ **chọn và chuyển đổi thiết bị** ngay từ tiêu đề Dashboard (`Thiết bị: ... ▾`) khi tài khoản ThingsBoard có nhiều thiết bị.
* **Quản lý thiết bị & Bản đồ vị trí trạm**:
  * Đồng bộ danh sách thiết bị thuộc tài khoản (`GET api/tenant/deviceInfos`, fallback `api/tenant/devices`), hiển thị `label (name)`, mức pin thực tế và trạng thái kết nối.
  * Hiển thị vị trí GPS thực tế của các thiết bị trên Google Maps (tự bỏ qua thiết bị chưa có tọa độ `0.0, 0.0`); chạm vào từng thẻ thiết bị để chuyển sang theo dõi thiết bị đó trên Dashboard.
* **Trợ lý AI AgriGuard & Điều khiển giọng nói**:
  * Gọi trực tiếp **Google Gemini REST API** qua OkHttp (`gemini-3.6-flash`, tự động fallback sang `gemini-3.5-flash`, `gemini-2.5-flash`, `gemini-flash-latest`).
  * Tự động đính kèm dữ liệu cảm biến mới nhất từ Room vào ngữ cảnh câu hỏi nông nghiệp, hỗ trợ nhập liệu giọng nói tiếng Việt (`vi-VN`) và nhận diện câu lệnh điều khiển.
* **Cảnh báo hệ thống & Đồng bộ nền**:
  * Đồng bộ danh sách Alarm từ ThingsBoard (`GET api/alarms`), kết hợp kiểm tra ngưỡng an toàn khi server chưa có alarm.
  * Đồng bộ định kỳ mỗi 15 phút ở chế độ nền khi có mạng bằng `WorkManager` (`SyncWorker`).

---

## 🏗️ 2. Kiến trúc & Cấu trúc dự án

Ứng dụng sử dụng mô hình **MVVM + Repository** theo nguyên tắc **Single Source of Truth**:

```text
ThingsBoard REST API ──► AgriRepositoryImpl ──► Room Database ──► LiveData ──► UI (Fragments / Activities)
```

Cấu trúc mã nguồn chính trong `app/src/main/java/com/example/myapp/`:

```text
├── MainActivity.java                      # Điều hướng 4 tab chính, kiểm tra phiên & WorkManager sync
├── data/
│   ├── local/
│   │   ├── AppDatabase.java               # Room Database (version 4)
│   │   ├── SessionManager.java            # Lưu JWT, Server URL, thiết bị đang chọn
│   │   ├── dao/AgriDao.java               # Truy vấn sensor_data, alerts, devices
│   │   └── entities/                      # SensorDataEntity, AlertEntity, DeviceEntity
│   ├── remote/
│   │   ├── ApiClient.java                 # Retrofit + OkHttp Interceptor (Auth, ngrok header, Logging)
│   │   ├── AgriApiService.java            # Auth, tạo Tenant/User/Device trên ThingsBoard
│   │   ├── ThingsBoardApi.java            # DeviceInfos, Keys/Values Timeseries, Attributes, Alarms
│   │   ├── ThingsBoardParser.java         # Chuẩn hóa & ánh xạ key Telemetry/Attributes/Alarms
│   │   ├── SingleLiveEvent.java           # Sự kiện 401 Unauthorized dùng 1 lần
│   │   └── MqttManager.java               # Lớp kết nối MQTT Paho dự phòng (chưa kích hoạt)
│   ├── repository/AgriRepositoryImpl.java # Điều phối đồng bộ server <-> Room
│   └── worker/SyncWorker.java             # Worker đồng bộ nền định kỳ
├── domain/
│   ├── model/                             # SensorData, DeviceStatus, AlertMessage, ChatMessage
│   └── repository/AgriRepository.java
└── ui/
    ├── auth/                              # LoginActivity, RegisterActivity, ForgotPasswordActivity, ServerConfigDialogHelper
    ├── fragments/                         # DashboardFragment, DeviceMapFragment, ChatAILocalFragment, AlertFragment & Adapters
    └── viewmodel/                         # AuthViewModel, DashboardViewModel, DeviceMapViewModel, ChatViewModel, AlertViewModel
```

---

## 📡 3. Đồng bộ đa thiết bị & Ánh xạ Telemetry ThingsBoard

### Cách app xác định đúng thiết bị trong tài khoản
1. Mỗi tài khoản `TENANT_ADMIN` sau khi đăng nhập nhận một JWT riêng; app gọi `GET api/tenant/deviceInfos?pageSize=50&page=0&sortProperty=createdTime&sortOrder=DESC` để lấy đúng danh sách thiết bị thuộc tài khoản đó (mỗi thiết bị được định danh bằng UUID `id.id`).
2. Nếu người dùng chưa chọn thủ công, app tự ưu tiên thiết bị đang `Active` và có gói telemetry mới nhất trên server.
3. Khi tài khoản có nhiều thiết bị, người dùng có thể chạm vào tên thiết bị trên **Dashboard** hoặc chọn trực tiếp trong tab **Thiết bị** để đổi sang bất kỳ thiết bị nào khác; dữ liệu cảm biến cũ được xóa sạch ngay trước khi tải telemetry của thiết bị mới.

### Các key Telemetry được hỗ trợ
App gọi `keys/timeseries` để lấy toàn bộ danh sách key của thiết bị rồi truy vấn `values/timeseries`, hỗ trợ cả định dạng key từ phần cứng **STM32** lẫn key rút gọn:

| Chỉ số trên App | Key ưu tiên / STM32 | Các biến thể key khác được hỗ trợ |
| :--- | :--- | :--- |
| **Nhiệt độ (`°C`)** | `soil_temp`, `temp` | `temperature`, `soil_temperature`, `nhiet_do`, `temp_c`, `t` |
| **Độ ẩm đất (`%`)** | `soil_moisture`, `humi` | `humidity`, `soil_humi`, `soil_humidity`, `moisture`, `do_am`, `hum`, `rh` |
| **Độ pH (`pH`)** | `soil_ph`, `ph` | `ph_value`, `soil_ph_value` |
| **Nitơ N (`mg/kg`)** | `soil_n`, `n` | `nitrogen`, `soil_nitrogen`, `nito` |
| **Photpho P (`mg/kg`)** | `soil_p`, `p` | `phosphorus`, `soil_phosphorus`, `photpho` |
| **Kali K (`mg/kg`)** | `soil_k`, `k` | `potassium`, `soil_potassium`, `kali` |
| **Mực nước (`cm`)** | `water_level_cm`, `water` | `water_level`, `waterlevel`, `muc_nuoc`, `wl` |
| **Độ mặn EC (`mS/cm`)** | `soil_ec`, `ec` | `conductivity`, `do_man` |
| **Pin thiết bị (`%`)** | `battery_percent`, `battery` | `battery_level`, `batterylevel`, `bat`, `batt`, `pin` |
| **Tọa độ GPS** | `latitude`, `longitude` | `lat`, `lng`, `lon`, `long` |

---

## 🛠️ 4. Yêu cầu môi trường & Công nghệ

| Thành phần | Phiên bản / Cấu hình | Ghi chú |
| :--- | :--- | :--- |
| **Ngôn ngữ mã nguồn** | Java (`JavaVersion.VERSION_21`) | Gradle scripts dùng Kotlin DSL (`.kts`) |
| **Android Studio** | Phiên bản mới hỗ trợ AGP 9.3+ | Dùng **Embedded JDK (JBR)** tích hợp sẵn |
| **Compile / Target SDK** | `37` | Khai báo trong `app/build.gradle.kts` |
| **Min SDK** | `26` (Android 8.0) | Bắt buộc theo cấu hình dependency |
| **Gradle Wrapper** | `9.5.0` | Khai báo tại `gradle/wrapper/gradle-wrapper.properties` |
| **Android Gradle Plugin** | `9.3.3` | Khai báo tại `gradle/libs.versions.toml` |
| **Gradle JVM Toolchain** | `25` (`jbr-25`) | `gradle.properties` trỏ tới Android Studio JBR |
| **Thư viện chính** | Room `2.6.1`, Retrofit `2.9.0`, OkHttp `4.11.0`, WorkManager `2.9.0`, Security Crypto `1.1.0-alpha06`, Google Maps `18.2.0`, Material Components `1.10.0`, Secrets Gradle Plugin `2.0.1` | Khai báo tại `app/build.gradle.kts` & `gradle/libs.versions.toml` |

---

## 🚀 5. Cài đặt & Khởi chạy dự án

1. **Clone repository:**
   ```bash
   git clone https://github.com/letienduc080404/App_DATN.git
   cd App_DATN
   ```

2. **Tạo file `local.properties` ở thư mục gốc** (tham khảo `local.defaults.properties`):
   ```properties
   # Đường dẫn Android SDK cục bộ
   sdk.dir=C\:\\Users\\<ten_user>\\AppData\\Local\\Android\\Sdk

   # Khóa Google Gemini AI (Google AI Studio)
   GEMINI_API_KEY=your_actual_gemini_api_key_here

   # Khóa Google Maps API
   MAPS_API_KEY=your_actual_google_maps_api_key_here

   # URL máy chủ ThingsBoard mặc định (public qua ngrok hoặc IP/localhost)
   SERVER_URL=https://emission-entertain-deprive.ngrok-free.dev/
   ```
   > ⚠️ File `local.properties` đã được loại trừ trong `.gitignore` — không commit API key thật lên Git.

3. **Mở dự án bằng Android Studio**, chờ **Gradle Sync** hoàn tất, kiểm tra **Gradle JDK** đang chọn **Embedded JDK (JBR)**.

4. **Build APK & chạy trên thiết bị/Emulator:**
   ```bash
   # Trên Windows
   .\gradlew.bat :app:assembleDebug

   # Trên macOS / Linux
   ./gradlew :app:assembleDebug
   ```

---

## 🧪 6. Kiểm thử

Chạy toàn bộ unit test (bao gồm kiểm tra chuẩn hóa Server URL và bộ parser telemetry/attributes/alarms ThingsBoard):

```bash
.\gradlew.bat :app:testDebugUnitTest
```

---

## ❓ 7. Lưu ý & Xử lý lỗi thường gặp

* **Không thấy thiết bị IoT thực tế trên Dashboard**: Kiểm tra bạn đã đăng nhập đúng tài khoản ThingsBoard sở hữu thiết bị chưa (ví dụ tài khoản chủ trang trại thay vì tài khoản demo `tenant@thingsboard.org`), và kiểm tra nút cấu hình Server ở góc trên bên phải màn hình Đăng nhập.
* **Đổi URL ngrok mới**: Cập nhật `SERVER_URL` trong `local.properties` rồi build lại, hoặc chỉnh trực tiếp ngay trong hộp thoại cấu hình Server trên màn hình Đăng nhập/Đăng ký.
* **Lỗi `jlink executable ... does not exist`**: Vào `File` ➔ `Settings` ➔ `Build, Execution, Deployment` ➔ `Build Tools` ➔ `Gradle` và chọn **Embedded JDK (JBR)** của Android Studio.
* **Nút Run ▶ bị xám**: Chọn `Sync Project with Gradle Files` hoặc `File` ➔ `Invalidate Caches...` rồi khởi động lại Android Studio.
