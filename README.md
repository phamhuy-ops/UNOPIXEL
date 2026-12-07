# UnoPixel

UnoPixel là game bài pixel chơi qua mạng cho **2–4 người mỗi phòng**. Một người chạy máy chủ Java, sau đó mọi người mở client Swing để vào cùng máy chủ và tham gia phòng.

## Chuẩn bị trên Windows

Cài **JDK 17 trở lên**, **Apache Maven** và **Git**. Kiểm tra `java -version` và `mvn -version` trong PowerShell. Maven cần chạy bằng JDK 17 trở lên và lần chạy đầu cần Internet để tải phụ thuộc.

```powershell
git clone https://github.com/phamhuy-ops/UNOPIXEL.git
cd UNOPIXEL
```

Mở các terminal bên dưới tại thư mục chứa `run.ps1`. Có thể dùng PowerShell riêng hoặc terminal trong VS Code.

## 1. Máy chủ chạy server

Chỉ một người cần chạy lệnh này. Đợi terminal hiện `UnoPixel listening on TCP 5050` và giữ terminal mở trong lúc chơi.

```powershell
powershell -ExecutionPolicy Bypass -File .\run.ps1 server -Port 5050
```

- Nếu thử nhiều client trên **cùng máy**, dùng địa chỉ `127.0.0.1`.
- Nếu chơi trên **cùng Wi-Fi hoặc mạng LAN**, người host chạy `ipconfig`, lấy **IPv4 Address** của Wi-Fi hoặc Ethernet đang kết nối và gửi địa chỉ đó cho bạn bè. Ví dụ `192.168.1.23`.
- Client tự dò máy chủ trong cùng LAN (UDP 45050) và điền sẵn địa chỉ + cổng khi mở; nếu không thấy, nhập tay như bên dưới. Cần cho phép Java qua Windows Firewall (UDP 45050) trên máy host.
- Nếu chơi từ **khác mạng**, dùng một mạng VPN riêng mà cả nhóm cùng tham gia, rồi kết nối bằng địa chỉ VPN của máy host. `127.0.0.1` chỉ dùng trên chính máy đang chạy server.
- Nếu không kết nối được trong LAN, kiểm tra lại địa chỉ và cổng, rồi xác nhận Windows Firewall trên máy host cho phép kết nối đến Java qua **TCP 5050** trên mạng riêng.

Mặc định, server lưu tài khoản, số dư, vật phẩm và kết quả vào `uno.db` trên máy host. Để đổi cổng hoặc dùng cơ sở dữ liệu riêng, thêm tham số như sau.

```powershell
powershell -ExecutionPolicy Bypass -File .\run.ps1 server -Port 5051 -Database demo.db
```

## 2. Mọi người mở client

Máy host cũng mở client trong **terminal thứ hai**. Khi thử hai người trên một máy, mở thêm một terminal và chạy lại cùng lệnh. Server chỉ cần chạy một lần.

```powershell
powershell -ExecutionPolicy Bypass -File .\run.ps1 client -ServerAddress 127.0.0.1 -Port 5050
```

Bạn bè dùng lệnh tương tự với IPv4 của máy host. Thay `192.168.1.23` bằng địa chỉ thực tế.

```powershell
powershell -ExecutionPolicy Bypass -File .\run.ps1 client -ServerAddress 192.168.1.23 -Port 5050
```

Ở màn đăng nhập, điền đúng **Địa chỉ máy chủ** và **Cổng**. Mỗi người dùng một tài khoản riêng. Chọn **Đăng ký** nếu chơi lần đầu trên máy chủ đó, hoặc **Đăng nhập** nếu đã có tài khoản.

## 3. Tạo phòng và chơi chung

1. Một người bấm **Tạo phòng**, nhập tên, chọn sức chứa từ **2 đến 4**, chọn **Công khai** để bạn bè tìm thấy và điền mật khẩu nếu muốn.
2. Chủ phòng gửi mã dạng `RPU1234`. Bạn bè bấm **Vào phòng** trong danh sách hoặc nhập mã vào ô **Mã phòng** rồi bấm **Vào**.
3. Khi có ít nhất hai người, chủ phòng bấm **Bắt đầu ván**.
4. Bấm một lần vào lá hợp lệ để đánh. Bấm **xấp bài rút** để rút, kể cả khi có lá đánh được. Với **Đổi màu** hoặc **+4**, chọn một múi màu sau khi lá đáp xuống bàn.
5. Khi bị cộng dồn, bạn có **5 giây** để nối bằng **+2** hoặc **+4** nếu có. Hết thời gian hoặc không còn lá cộng, hệ thống tự rút bài phạt.
6. Bấm **UNO** khi còn một lá và nút sáng. Để bắt UNO đối thủ, bấm ảnh hồ sơ của họ khi họ có thể bị bắt.

## Biên dịch và kiểm thử

```powershell
powershell -ExecutionPolicy Bypass -File .\run.ps1 build
powershell -ExecutionPolicy Bypass -File .\run.ps1 test
```

Trong VS Code, mục **Run and Debug** có cấu hình **UnoPixel Server** và **UnoPixel Client**.
## Thư mục

- `shared` có mô hình bài và mã JSON Lines.
- `server` có bộ luật, phòng, TCP và SQLite.
- `client` có giao diện Swing, mạng và animation.
- `assets` có ảnh sprite và bản đồ thẻ.
- `tests` có unit test chạy độc lập với Swing và socket.

## Thay asset

- `assets/audio/card-select.wav` là tiếng chọn lá. `card-play.wav` là tiếng lá đáp xuống bàn. `card-draw.wav` là tiếng rút từ chồng bài. `login-lobby-loop.wav` là nhạc đăng nhập và sảnh. Các file MP3 cùng tên dùng làm bản nguồn. Khi thay âm thanh, hãy cập nhật bản WAV mà game đọc.
- `assets/sky/scenes/scene-01` đến `scene-08` là tám cảnh trời trong Cài đặt. Trong mỗi thư mục, game vẽ từ `layer-01.png` lên các lớp sau theo thứ tự số.
- `assets/arena/table-scene-01.png` đến `table-scene-08.png` là nền bàn chơi tương ứng. Nền bàn và nền trời có cùng số cảnh.
- `assets/cards/uno-card-sheet.png` là ảnh ghép các lá bài. `uno-card-map.json` ghi tọa độ các ô 22 × 34 px. Thư mục `sprites` giữ các ảnh lá rời theo số thứ tự của bộ gốc.
- `assets/fonts/space-mono-bold.ttf` là font pixel giao diện đang dùng.
