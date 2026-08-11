# EzPay

EzPay là plugin thanh toán cho Minecraft, hỗ trợ nạp thẻ, chuyển khoản VietQR, gift và tích hợp bot Discord bằng bot token. Plugin được thiết kế cho Bukkit/Spigot, Paper, Purpur, Leaf và Folia từ 1.20 trở đi (bao gồm 1.21.6+ và các bản mới hơn); các giao diện mới sẽ tự fallback về GUI/chat khi server không hỗ trợ Dialog.

## Tính năng

- `/donate`: menu tổng hợp nạp thẻ, ngân hàng và gift.
- Nạp thẻ: Viettel, Mobifone, Vinaphone, Vietnamobile, Garena, Vcoin, Gate và provider được cấu hình.
- Chuyển khoản: SePay, PayOS hoặc Web2M; hỗ trợ polling và webhook.
- QR VietQR bằng map, hologram, cả hai hoặc text.
- Gift nạp thẻ/ngân hàng cho người chơi khác.
- Gift chuyển point trong Minecraft.
- PlayerPoints hoặc CoinsEngine (nhiều loại tiền tệ).
- Phần thưởng console, milestone, leaderboard, lịch sử và PlaceholderAPI.
- Giao diện Dialog, inventory, Anvil/chat và Floodgate Bedrock.
- Embedded Discord bot token-only với:
  - `/bank ig:<tên_người_chơi>`
  - `/napthe ig:<tên_người_chơi>`
  - `/gift ig:<tên_người_chơi>`
- H2 cho cài đặt nhanh hoặc MySQL/MariaDB cho production.
- Migration database tự động và audit/index hỗ trợ đối soát.

## Yêu cầu

- Java 21 trở lên.
- Bukkit/Spigot, Paper, Purpur hoặc **Leaf** 1.20+ (đã kiểm tra build với Paper API 1.21.11); Folia được hỗ trợ (`folia-supported: true`).
- PlayerPoints hoặc CoinsEngine nếu muốn cộng tiền qua hook tương ứng.
- PlaceholderAPI là tùy chọn.
- Floodgate là tùy chọn cho Bedrock Forms.
- Với thanh toán ngân hàng cần tài khoản/provider hợp lệ.

Paper / Purpur / Leaf được khuyến nghị cho production. Leaf kế thừa Paper API nên không cần leaf-api riêng; plugin cũng hỗ trợ tên Unicode mà Leaf cho phép. Nếu chạy Spigot thuần, hãy kiểm tra trước các giao diện phụ thuộc phiên bản và dùng fallback GUI/chat.

Để kiểm tra source với một Paper API mới hơn, truyền version artifact khi build, ví dụ
`gradlew build -PpaperApiVersion=<minecraft-version>-R0.1-SNAPSHOT`. Không tăng `api-version`
trong `plugin.yml` nếu vẫn muốn giữ tương thích với server 1.20; Paper/Purpur/Leaf/Folia trong tương lai
không bị giới hạn bởi giá trị baseline này.

## Cài đặt

1. Tải `EzPay-<version>-all.jar` vào thư mục `plugins/`.
2. Khởi động server một lần để tạo file cấu hình.
3. Chọn economy trong `plugins/EzPay/config.yml`.
4. Cấu hình provider trong `plugins/EzPay/providers/`.
5. Khởi động lại server.
6. Kiểm tra console không có lỗi provider/database.
7. Thử giao dịch nhỏ trước khi mở cho người chơi.

Không chỉnh sửa file trong JAR. Mọi tùy chỉnh đặt trong thư mục `plugins/EzPay/`.

## Cấu hình economy

```yaml
economy:
  type: COINSENGINE
  currency: coins
```

Giá trị hỗ trợ:

- `COINSENGINE`: cần CoinsEngine (hoặc ExcellentEconomy); `currency` = ID trong `currencies/`.
- `PLAYERPOINTS`: cần plugin PlayerPoints.

## Cấu hình database

### SQLite (file local) — mặc định

Không cần cài thêm, phù hợp server nhỏ/test:

```yaml
database:
  type: sqlite
  file: ezpay
```

### MySQL/MariaDB — khuyến nghị production

```yaml
database:
  type: mysql
  mysql:
    host: localhost
    port: 3306
    database: ezpay
    user: ezpay
    password: 'MAT_KHAU'
    max-pool: 15
    use-ssl: false
```

Tạo database/user riêng cho EzPay, không dùng tài khoản `root`. Ví dụ:

```sql
CREATE DATABASE ezpay CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE USER 'ezpay'@'localhost' IDENTIFIED BY 'MAT_KHAU_MẠNH';
GRANT SELECT, INSERT, UPDATE, DELETE, CREATE, ALTER, INDEX
ON ezpay.* TO 'ezpay'@'localhost';
FLUSH PRIVILEGES;
```

Đặt secret ngoài file cấu hình:

```text
EZPAY_DB_USER=ezpay
EZPAY_DB_PASSWORD=MAT_KHAU_MẠNH
```

Migration chạy tự động theo version. Không xóa bảng hoặc sửa dữ liệu production thủ công nếu chưa backup.

## Nạp thẻ

Trong `config.yml`:

```yaml
card:
  enabled: true
  provider: thesieure
  max-pending-per-player: 3
  wrong-price-mode: accept-real
  wrong-price-penalty: 0.5
```

Provider và token đặt tại:

```text
plugins/EzPay/providers/thesieure.yml
plugins/EzPay/providers/card2k.yml
plugins/EzPay/providers/gamebank.yml
```

Không ghi API key thật vào Git, ảnh chụp màn hình hoặc log.

## Chuyển khoản ngân hàng

```yaml
bank:
  enabled: true
  provider: sepay
  mode: polling
  polling-interval: 20
  min-amount: 10000
  max-amount: 10000000
  timeout-minutes: 30
  accept-late: true
  rate: 1.0
```

Provider:

```text
plugins/EzPay/providers/sepay.yml
plugins/EzPay/providers/payos.yml
plugins/EzPay/providers/web2m.yml
```

### Polling

Plugin chủ động kiểm tra giao dịch theo chu kỳ. Đây là cách dễ triển khai nhất và không cần mở port inbound.

### Webhook

Webhook cần:

- `bank.mode: webhook`;
- port được firewall/NAT chuyển tới server;
- path bí mật;
- `webhook-api-key` bắt buộc, đủ dài và ngẫu nhiên.

Nếu thiếu key hợp lệ, webhook sẽ không khởi động. Không expose webhook trực tiếp ra Internet nếu chưa có reverse proxy, firewall và rate limit.

## Discord bot

Discord chỉ dùng bot token, không dùng webhook/API server/HMAC cũ.

```yaml
enabled: true

bot:
  token: '${EZPAY_DISCORD_TOKEN}'
  guild-id: ''

notifications:
  enabled: true
  channel-id: ''

commands:
  bank: true
  card: true
  gift: true
```

Thiết lập:

1. Tạo bot trong Discord Developer Portal.
2. Bật các intent/quyền cần thiết cho slash command.
3. Mời bot vào server.
4. Đặt biến môi trường `EZPAY_DISCORD_TOKEN`.
5. Nếu bot ở nhiều server, điền đúng `guild-id`.
6. Khởi động server và kiểm tra console.

Không gửi token vào chat hoặc commit token vào repository. Nếu token từng bị lộ, revoke và tạo token mới ngay.

Discord không hỗ trợ chuyển point vì không có liên kết an toàn giữa Discord account và Minecraft account. `/gift` Discord chỉ tạo luồng nạp thẻ/chuyển khoản cho người chơi đã nhập ở `ig`.

## Lệnh và quyền

| Lệnh | Mô tả | Quyền |
|---|---|---|
| `/donate` | Mở menu nạp | `ezpay.use` |
| `/napthe` | Mở menu hoặc nạp nhanh | `ezpay.use` |
| `/bank` | Tạo giao dịch QR hoặc kiểm tra | `ezpay.use` |
| `/napgift` | Tạo giao dịch gift | `ezpay.use` |
| `/topnap` | Xem bảng xếp hạng | không bắt buộc |
| `/lichsunap` | Xem lịch sử nạp | không bắt buộc |
| `/ezpay reload` | Reload cấu hình | `ezpay.admin` |
| `/ezpay give` | Cộng point quản trị | `ezpay.admin` |
| `/ezpay adddonate` | Thêm lịch sử donate | `ezpay.admin` |
| `/ezpay log` | Xem log giao dịch | `ezpay.admin` |
| `/ezpay check` | Đối soát thẻ | `ezpay.admin` |
| `/ezpay nap` | Mô phỏng giao dịch test | `ezpay.admin` |

## An toàn dữ liệu

- Backup database trước migration hoặc nâng cấp plugin.
- Có ít nhất một bản backup ngoài máy chủ Minecraft.
- Mã hóa backup và kiểm tra restore định kỳ.
- Không log password, token, mã thẻ, serial hoặc PIN.
- Dùng user SQL riêng, giới hạn quyền tối thiểu.
- Không chạy production bằng H2 nếu cần phục hồi point/giao dịch nghiêm túc.
- Theo dõi disk, connection pool và lỗi provider.

EzPay sử dụng trạng thái giao dịch và idempotency để tránh xử lý cùng một giao dịch nhiều lần. Khi Economy provider lỗi, giao dịch cần được đối soát lại; không tự ý cộng point thủ công nếu chưa kiểm tra log/database.

## Reload và nâng cấp

`/ezpay reload` dùng cho message, menu, provider và cấu hình runtime. Sau khi đổi dependency, database engine, Java hoặc cấu hình Discord, nên restart server.

Quy trình nâng cấp:

1. Dừng server hoặc đưa server vào maintenance.
2. Backup database và thư mục `plugins/EzPay/`.
3. Thay JAR.
4. Khởi động server.
5. Kiểm tra migration và console.
6. Test giao dịch nhỏ.

## Xử lý lỗi thường gặp

### Plugin bị disabled

Kiểm tra lỗi đầu tiên trong console, không chỉ stack trace của command. Các nguyên nhân thường gặp:

- thiếu dependency PlayerPoints/CoinsEngine;
- database không kết nối được;
- provider thiếu API key;
- Discord token không hợp lệ;
- webhook mode thiếu `webhook-api-key`;
- Java không đúng phiên bản.

### `/napgift` hoặc gift báo không tìm thấy người chơi

Kiểm tra tên chính xác. Giao diện Dialog/Bedrock chỉ cho chọn người chơi đang online để tránh Mojang lookup blocking. Dùng command/database flow phù hợp cho người chơi đã có dữ liệu.

### Bank không tự cộng

Kiểm tra:

- provider đang bật;
- token/account đúng;
- nội dung chuyển khoản có đúng prefix;
- amount nằm trong min/max;
- polling interval;
- log provider và trạng thái giao dịch trong database.

### Discord bot không chạy

Kiểm tra `EZPAY_DISCORD_TOKEN`, quyền bot, `guild-id` khi bot ở nhiều server và lỗi đầu tiên trong console. Không đặt token dạng placeholder chưa tồn tại.

## Build từ mã nguồn

Yêu cầu JDK 21+:

```powershell
.\gradlew.bat test shadowJar --no-daemon --console=plain
```

JAR đóng gói nằm trong:

```text
build/libs/
```

Trước khi deploy, bắt buộc kiểm tra test, migration và log startup trên server staging.

## Báo lỗi

Khi báo lỗi, gửi:

- phiên bản EzPay;
- phiên bản Java/Paper/Purpur/Leaf/Folia;
- provider đang dùng;
- loại database;
- log lỗi đầu tiên và các dòng nguyên nhân ngay phía trên;
- cấu hình đã ẩn secret.

Không gửi bot token, database password, API key, serial hoặc PIN thẻ.
