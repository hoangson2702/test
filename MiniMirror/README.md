# MiniMirror

App Android tự dùng: điều khiển một máy Android khác qua **Wireless debugging**.
Màn hình điều khiển **chỉ có hình ảnh của máy đích**: không có nút bàn phím, không có nút ghi hình, không có lớp UI nào đè lên.

Bên dưới app dùng `scrcpy-server` 4.0 chính thức (đã đặt sẵn trong `app/src/main/assets/scrcpy-server.jar`).

## Build

1. Mở thư mục `MiniMirror` bằng Android Studio (bản 2024.2 trở lên), chờ Gradle sync xong.
2. Cắm máy *điều khiển* (máy cài app) vào máy tính rồi bấm **Run**.

## Sử dụng

Trên **máy đích** (Android 11+): *Cài đặt › Tuỳ chọn nhà phát triển › Gỡ lỗi không dây* → bật. Hai máy phải cùng mạng WiFi.

1. **Ghép đôi (một lần):** trên máy đích chọn *Ghép nối thiết bị bằng mã ghép nối*. Trên app, nhập IP, cổng ghép đôi và mã 6 số → **Ghép đôi**.
2. **Kết nối:** nhập *cổng kết nối* (cổng hiện ở màn hình Gỡ lỗi không dây, khác cổng ghép đôi) → **Kết nối và điều khiển**.

Mỗi lần bật lại Gỡ lỗi không dây, cổng kết nối sẽ đổi, nhưng không cần ghép đôi lại.

Máy đích chạy Android cũ đã bật `adb tcpip 5555` từ máy tính: bỏ qua bước ghép đôi, nhập cổng 5555.

## Thao tác khi điều khiển

| Thao tác trên máy điều khiển | Kết quả |
|---|---|
| Chạm, vuốt, nhiều ngón | Gửi y nguyên sang máy đích |
| Cử chỉ / nút Back | Back trên máy đích (bật màn hình nếu đang tắt) |
| Home hoặc chuyển app | Kết thúc phiên |
| Vuốt từ mép màn hình | Hiện tạm thanh hệ thống |

## Cấu trúc code

| File | Vai trò |
|---|---|
| `AdbManager.kt` | Kết nối ADB (TCP/TLS, ghép đôi), lưu khoá RSA để không phải ghép đôi lại |
| `AdbSync.kt` | Đẩy file server sang máy đích (giao thức `sync:` của ADB) |
| `ScrcpySession.kt` | Chạy server, nhận video, giải mã bằng MediaCodec, gửi lệnh chạm/Back |
| `MirrorActivity.kt` | Màn hình điều khiển toàn màn hình, không có nút phụ |
| `MainActivity.kt` | Màn hình nhập IP / cổng / mã |

## Lưu ý

- Nếu đổi sang bản `scrcpy-server` khác: thay file trong `assets/` và sửa ô **Phiên bản scrcpy-server** cho khớp chính xác (server từ chối nếu lệch phiên bản). Giao thức trong `ScrcpySession.kt` viết theo bản 4.0.
- Hình bị đen hoặc giật: giảm *Cạnh dài* (vd 1024) hoặc *Bitrate*, hoặc thử bỏ/chọn H.265.
- Muốn thêm nút sau này (bàn phím, Home, Recents...): các mã lệnh nằm trong `ControlMessage.java` của scrcpy; Home/Recents là lệnh `INJECT_KEYCODE` (type 0) với keycode 3 / 187.

## Giấy phép thành phần

- scrcpy-server © Genymobile / Romain Vimont, Apache License 2.0 — https://github.com/Genymobile/scrcpy
- libadb-android © Muntashir Al-Islam, GPL-3.0-or-later OR Apache-2.0
