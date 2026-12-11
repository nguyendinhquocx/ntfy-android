# notice fork — ntfy-android cho notice.quoc.app

Fork tối thiểu của `binwiederhier/ntfy-android` để bổ sung màn "Đang chờ"
(quản lý lịch đã hẹn trên server tự host `ntfy.quoc.app`) và đặt giờ bằng
picker ngày-giờ tuyệt đối. Chỉ dùng cho điện thoại của owner.

- Upstream gốc: commit `63fc4c2` ("Translated using Weblate (Lithuanian)"),
  version app 1.25.2. Remote `origin` trỏ upstream; mọi thay đổi nằm trên
  các commit local của fork, diff so với upstream chỉ gồm:
  - `msg/ApiService.kt`: `listScheduled` (GET `sched=1`, chuẩn hoá
    `sequence_id ?: id`), `deleteScheduled` (DELETE theo sequence),
    tham số `sequence_id` cho `publish`.
  - `util/Util.kt`: helper URL `topicUrlSched`, `topicUrlSequence`.
  - `ui/DetailActivity.kt` + `res/menu/menu_detail_action_bar.xml`: mục
    chữ "Đang chờ" mở màn chờ; map lỗi publish 40005/40006 sang câu tiếng Việt.
  - `ui/PendingActivity.kt` (mới) + layout `activity_pending` /
    `fragment_pending_item`: list lịch tăng dần, sửa (mở lại publish dialog
    sau khi tải lại list), xoá inline có xác nhận tại dòng, khoá <60 giây
    hiện "Sắp bắn", các state loading/rỗng/lỗi kèm "Thử lại".
  - `ui/PublishFragment.kt` + layout dialog: nút "Chọn ngày giờ"
    (DatePicker → TimePicker, tối thiểu hiện tại + 1 phút, kết quả ghi vào
    trường delay dạng giây epoch; chip Delay text giữ nguyên cho đặt nhanh),
    chế độ sửa điền sẵn nội dung/tiêu đề/ưu tiên/tags/click/giờ, tự sinh
    `sequence_id` khi tạo mới có hẹn giờ, Back khi đổi chưa lưu hiện xác
    nhận "Bỏ thay đổi chưa lưu?" (Bỏ/Tiếp tục sửa), map lỗi 40005/40006.
  - `res/values/strings.xml` + `values-vi`: string mới (bản vi dịch đủ các
    string mới; phần còn lại giữ như upstream).
  - `app/build.gradle`: CHỈ signingConfigs release đọc keystore từ file/env
    ngoài git (mục dưới). Ngoài điểm này giữ nguyên upstream.
  - `AndroidManifest.xml`: đăng ký `PendingActivity`.

Không refactor phần khác. Rebase upstream là task riêng, không chèn vào fork này.

## Build

Flavor **fdroid** (không Firebase). Máy build cần JDK 17 đặt ở `JAVA_HOME`
(JDK 26 mặc định của máy không chạy được Gradle 9.2.1), ví dụ:

```
$env:JAVA_HOME="C:\Program Files\Eclipse Adoptium\jdk-17.0.15.6-hotspot"
.\gradlew.bat :app:assembleFdroidDebug
.\gradlew.bat :app:assembleFdroidRelease
```

APK: `app/build/outputs/apk/fdroid/debug/app-fdroid-debug.apk` và
`app/build/outputs/apk/fdroid/release/app-fdroid-release.apk`.

## Ký release (đường (a) trong spec T5)

`app/build.gradle` đọc `.signing/keystore.properties` (đã có trong
`.gitignore` của upstream, ngoài git) gồm `storeFile`, `storePassword`,
`keyAlias`, `keyPassword`; thiếu file thì release build ra bản chưa ký.
Mật khẩu có thể thay bằng env `NOTICE_KEYSTORE_PASSWORD` /
`NOTICE_KEY_PASSWORD` lúc build. Không truyền mật khẩu qua argv/log.

- Keystore: `.signing/notice-upload.jks`, alias `notice`, DN
  `CN=notice.quoc.app, OU=personal, O=quoc.app`, RSA 2048, validity 10000 ngày.
- Fingerprint cert (SHA-256): `e5ae449e2365345581f57a292bd4d934e6b7a5a1facce5088f110c39560d7447`
  (verify: `apksigner verify --print-certs app-fdroid-release.apk`).
- Keystore + mật khẩu phải lưu vault của owner (Bitwarden) và một bản mã hoá
  ngoài laptop ngay khi tạo — hiện nằm ở `.signing/` trên laptop này.
  Mất keystore là không cập nhật được app nữa (phải gỡ cài lại từ đầu).

## Cài đặt 2 bước (bắt buộc theo spec)

1. Cài bản **debug** flavor fdroid (`applicationIdSuffix .debug`) để chạy
   song song với app stock: `adb install -r app-fdroid-debug.apk`,
   subscribe `https://ntfy.quoc.app` bằng user `phone`, cho chạy nền.
2. Chỉ khi owner xác nhận checkpoint (hiểu sẽ mất dữ liệu subscribe của bản
   stock và đường quay lại là cài lại stock từ Play rồi subscribe lại) mới
   gỡ stock và cài bản release đã ký cùng `applicationId io.heckel.ntfy`.
