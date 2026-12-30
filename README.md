# BookVoice Offline (App Nghe Sách Offline với Sherpa-ONNX)

Ứng dụng Android (Kotlin + Jetpack Compose) đọc và nghe sách **100% offline** không tốn phí API, hỗ trợ:
- **Định dạng sách:** `.txt`, `.epub`, `.pdf`
- **Giọng đọc TTS Offline:** Tích hợp **Sherpa-ONNX** + **Piper Phonemizer**, hỗ trợ:
  1. **Nạp model trực tiếp từ bộ nhớ điện thoại** (tab *Giọng đọc* → chọn file `.onnx` + `.onnx.json` hoặc `tokens.txt`, hoặc 1 file `.zip`).
  2. **Nhúng sẵn model trong APK:** Đặt các file model (`*.onnx`, `tokens.txt`) vào `app/src/main/assets/tts-model/` trước khi build.
- **Tính năng nghe sách:**
  - Chuẩn hóa văn bản tiếng Việt (số đếm, tiền tệ, ngày tháng, giờ, phần trăm, viết tắt).
  - Đọc gối đầu (synthesizing câu tiếp theo trong khi đang phát câu hiện tại) giúp nghe liền mạch.
  - Phát chạy nền (`Foreground Service`) khi tắt màn hình, kèm điều khiển trên thông báo.
  - Chỉnh tốc độ đọc (`0.7x – 2.0x`), hẹn giờ tắt, tự động lưu vị trí chương & câu đang nghe.

## Hướng dẫn build APK trên PC
1. Mở thư mục `BookVoiceApp` bằng **Android Studio** (hoặc chạy lệnh `gradle assembleDebug`).
2. File APK đầu ra nằm tại:
   `app/build/outputs/apk/debug/app-debug.apk`
3. Cài đặt `app-debug.apk` lên điện thoại Android, vào tab **Giọng đọc** để nạp file model `.onnx` + `.onnx.json` (hoặc `tokens.txt`), sau đó vào **Thư viện** để mở sách `.txt`, `.epub`, `.pdf`.
