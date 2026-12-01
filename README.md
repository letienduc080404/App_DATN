# 📱 MyApp - Hướng Dẫn Cấu Hình & Phát Triển (Project Setup & Collaboration Guide)

Tài liệu này tổng hợp toàn bộ cấu hình môi trường, công cụ và các bước cần thiết để thành viên mới hoặc người khác có thể clone dự án và chạy (build/run) ứng dụng Android một cách dễ dàng.

---

## 🛠️ 1. Yêu cầu Môi trường & Công cụ (Environment Requirements)

| Công cụ / Cấu hình | Phiên bản khuyến nghị | Ghi chú |
| :--- | :--- | :--- |
| **Android Studio** | Ladybug / Jellyfish / Koala hoặc mới hơn | Khuyên dùng JDK tích hợp sẵn (**JBR - JetBrains Runtime**) |
| **Java Development Kit (JDK)** | **Java 21** | Dùng JDK của Android Studio (`C:\Program Files\Android\Android Studio\jbr`) |
| **Compile SDK** | `37` (Android 15+) | Khai báo trong `app/build.gradle.kts` |
| **Target SDK** | `37` | |
| **Min SDK** | `26` (Android 8.0 Oreo) | Bắt buộc cho Guava MethodHandle & Gemini AI SDK |
| **Gradle Version** | `9.5.0` (dùng Gradle Wrapper `gradlew`) | Sử dụng wrapper có sẵn |
| **Android Gradle Plugin (AGP)**| `9.3.2` | |

---

## 🔑 2. Cấu hình Key Bí Mật (`local.properties`)

Dự án sử dụng plugin **Secrets Gradle Plugin** để inject tự động các API key từ `local.properties` vào `BuildConfig`.

Sau khi clone project về máy, bạn cần tạo file `local.properties` tại **thư mục gốc của dự án** (ngang hàng với `build.gradle.kts`) với nội dung mẫu sau:

```properties
# Đường dẫn Android SDK trên máy của bạn
sdk.dir=C\:\\Users\\<ten_user_cua_ban>\\AppData\\Local\\Android\\Sdk

# Google Gemini AI API Key
GEMINI_API_KEY=your_actual_gemini_api_key_here

# Google Maps API Key
MAPS_API_KEY=your_actual_google_maps_api_key_here

# Backend Server URL
SERVER_URL=https://emission-entertain-deprive.ngrok-free.dev/
```

> ⚠️ **Lưu ý:** File `local.properties` đã được liệt kê trong `.gitignore` để tránh commit key bí mật lên Git repository.

---

## ⚙️ 3. Cấu hình Cấu trúc & Thư viện Chính (Project Architecture)

* **Ngôn ngữ lập trình:** Java & Kotlin
* **Kiến trúc UI:** ViewBinding, Material Design 3 (MD3)
* **Cơ sở dữ liệu cục bộ:** Room Database v2.6.1, EncryptedSharedPreferences
* **Mạng & Đồng bộ (Network):** Retrofit 2.9.0 + OkHttp 4.11.0, MQTT Paho Client 1.2.5, WorkManager 2.9.0
* **Dịch vụ Google & AI:** Google Maps SDK v18.2.0, Google Generative AI SDK v0.9.0, Guava v33.3.0-android

---

## 🚀 4. Các bước Khởi chạy Dự án (Quick Start Guide)

1. **Clone Repository về máy:**
   ```bash
   git clone <URL_REPOSITORY>
   cd DATN/App
   ```

2. **Tạo file `local.properties`** như hướng dẫn ở Mục 2.

3. **Mở dự án bằng Android Studio:**
   * Chọn `File` ➔ `Open` ➔ Chọn thư mục dự án.
   * Để Android Studio tự động chạy **Gradle Sync**.

4. **Kiểm tra JDK trong Android Studio:**
   * Vào `File` ➔ `Settings` (hoặc `Preferences` trên Mac).
   * Tìm tới: `Build, Execution, Deployment` ➔ `Build Tools` ➔ `Gradle`.
   * Tại mục **Gradle JDK**, chọn: **Embedded JDK** *(hoặc `jbr-21` / `Android Studio default JDK`)*.

5. **Build & Run:**
   * Chọn thiết bị (Máy ảo Emulator hoặc Điện thoại Android thật).
   * Bấm nút **Run 'app' ▶** trên thanh công cụ, hoặc chạy lệnh Terminal:
     ```bash
     ./gradlew app:assembleDebug
     ```

---

## ❓ 5. Xử lý Lỗi Thường Gặp (Troubleshooting)

### 🔴 Lỗi `jlink executable ... does not exist`
* **Nguyên nhân:** VS Code hoặc IDE dùng JRE thu gọn của Java 25 không có `jlink`.
* **Cách khắc phục:** Vào `Settings` ➔ `Gradle` ➔ Chuyển **Gradle JDK** về **Embedded JDK (JBR)** của Android Studio.

### 🔴 Nút Run ▶ bị xám không nhấn được
* **Cách khắc phục:** Bấm nút **Sync Project with Gradle Files** (biểu tượng con voi 🐘) hoặc vào `File` ➔ `Invalidate Caches...` ➔ Restart.
