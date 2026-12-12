# Air Bridge — Android Native Kotlin (WFT/1)

Ứng dụng Android gốc bằng **Kotlin + Jetpack Compose Material 3 + MVVM**, trao đổi file hai chiều trực tiếp qua **WebRTC DataChannel (`wft-v1` / `wft/1`)** với Laptop Web Host dùng **Google Apps Script** làm kênh signaling.

## 1. Kiến trúc & Dependency đã kiểm chứng

- **Min SDK**: `29` (Android 10) · **Target/Compile SDK**: `35`
- **Ngôn ngữ & UI**: Kotlin `2.1.10`, AGP `8.8.0`, Jetpack Compose BOM `2025.02.00`, Material 3
- **WebRTC Android AAR**: `io.getstream:stream-webrtc-android:1.3.10` (mặc định đóng gói `arm64-v8a` để tối ưu dung lượng APK)
- **Signaling & JSON**: `com.squareup.okhttp3:okhttp:4.12.0` + `org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.0`
- **QR Scanner**: `com.google.android.gms:play-services-mlkit-barcode-scanning:18.3.1` + CameraX `1.4.1`
- **Lưu trữ & Lịch sử**: MediaStore.Downloads (`Download/WiFiTransfer`), SAF `ACTION_OPEN_DOCUMENT_TREE`, Room `2.7.2`, DataStore `1.1.1`

## 2. Cách tạo file APK mà KHÔNG cần cài Android Studio (GitHub Actions)

Nếu máy tính không cài Android Studio, bạn có thể xuất file `app-release.apk` đã tối ưu dung lượng (bật R8 + `shrinkResources` + chỉ `arm64-v8a`) miễn phí bằng GitHub Actions:

1. Giải nén file `airbridge-android-wft1.zip` (lưu ý toàn bộ file bên trong thư mục `android-project/` gồm cả `.github/workflows/build-apk.yml`).
2. Tạo một repository mới trên GitHub và tải toàn bộ nội dung bên trong thư mục `android-project/` lên nhánh `main` (hoặc push bằng Git CLI).
3. Mở tab **Actions** trên GitHub -> chọn **Build Air Bridge APK** -> nhấn **Run workflow** (hoặc tự động chạy khi push).
4. Sau khoảng 2–4 phút, tải Artifact **`airbridge-release-apk`** về máy, giải nén lấy `app-release.apk` và cài lên điện thoại Android.

## 3. Hướng dẫn mở trong Android Studio & Build APK trên máy tính

1. Giải nén file `airbridge-android-wft1.zip` (hoặc copy thư mục `android-project/`).
2. Mở **Android Studio** -> **Open** -> chọn thư mục `android-project`.
3. Chờ Gradle Sync tải các thư viện từ `google()` và `mavenCentral()`.
4. Chạy Unit Tests:
   ```bash
   ./gradlew testDebugUnitTest
   ```
5. Build APK tối ưu dung lượng (R8 + `shrinkResources`, đã ký test):
   ```bash
   ./gradlew assembleRelease
   ```
   File APK xuất tại: `app/build/outputs/apk/release/app-release.apk`.
6. Cài lên Samsung Galaxy A57 / thiết bị Android API 29+:
   ```bash
   adb install -r app/build/outputs/apk/release/app-release.apk
   ```
7. Chạy Instrumented Tests (khi đã cắm thiết bị Android):
   ```bash
   ./gradlew connectedDebugAndroidTest
   ```

## 3. Lệnh `adb logcat` gỡ lỗi an toàn (không lộ token / nội dung file)

```bash
adb logcat -s WftSignaling:I WftWebRtc:I WftTransfer:I TransferService:I AndroidRuntime:E
```

## 4. Checklist nghiệm thu T01–T08

- **T01**: Cùng Wi-Fi, ghép PIN 6 số & QR -> DataChannel `OPEN` hai đầu, không upload file lên Google.
- **T02**: Gửi JPG/MP4/PDF/ZIP/APK hoặc file không đuôi hai chiều -> tên, size, SHA-256 khớp, mở được.
- **T03**: File `0 byte`, `1 byte`, `>16 KiB`, nhiều file, trùng tên -> giữ thứ tự, tạo hậu tố `(1), (2)...`, không ghi đè.
- **T04**: Video 1 GiB / 5 GiB chế độ stream -> streaming chunk 16 KiB + rolling SHA-256, không đọc vào RAM.
- **T05**: Hủy (`CANCEL`/`ABORT`/`ABORT_ACK`), mất Wi-Fi, từ chối, sai hash -> không báo thành công, xóa file `IS_PENDING=1` dở dang.
- **T06**: PIN sai/hết hạn, token sai, phòng đã có guest -> từ chối đúng mã lỗi (`INVALID_PAIRING`, `EXPIRED`, `UNAUTHORIZED`, `ROOM_BUSY`).
- **T07**: Bên nhận ghi chậm, truyền hai chiều đồng thời -> giới hạn 4 MiB chưa ACK + backpressure < 256 KiB.
- **T08**: Guest Wi-Fi / AP isolation / VPN -> báo lỗi kết nối LAN rõ ràng, không fallback cloud.

## 5. Lưu ý kiểm thử trên thiết bị thật

- Do môi trường sinh mã là sandbox web, các bài test Gradle/APK chưa được biên dịch trên máy Android thật trong phiên này. Hãy chạy `./gradlew testDebugUnitTest` và cài `app-release.apk` lên Galaxy A57 để xác nhận:
  - File đã nhận hiển thị trong **Samsung My Files -> Downloads -> WiFiTransfer**.
  - Thu hồi quyền thư mục SAF vẫn báo lỗi rõ ràng và chuyển về mặc định được.
  - Khóa màn hình khi đang truyền file lớn với Foreground Service `dataSync`.
# Air-Bridge
Sending and Receiving file between Android device and Laptop easily and fast
