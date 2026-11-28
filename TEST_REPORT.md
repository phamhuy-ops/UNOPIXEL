# Kết quả kiểm thử

## Unit test

`powershell -ExecutionPolicy Bypass -File .\run.ps1 test` chạy thành công trên JDK 21 với đích biên dịch Java 17. JUnit báo 7 test qua, 0 lỗi.

- Kiểm tra bộ 108 lá, ID duy nhất, chia bài cho 10 người và số lá còn trong chồng bốc.
- Lật lại khi lá mở màn là lá hành động.
- Cộng dồn +2 và +4, sau đó bốc đủ tổng phạt.
- Từ chối Wild +4 khi người chơi còn lá cùng màu.
- Mở cửa sổ UNO đúng lúc, kiểm tra gọi, bắt và hết hạn.
- Tái sử dụng chồng đánh khi hết bài bốc và giữ lá trên cùng.
- Xếp hạng, xử bỏ cuộc và kiểm tra các mức thưởng.

## TCP và SQLite

- Ba client kết nối. Một người rời giữa ván. Hai người còn lại đánh đến khi ván kết thúc.
- Kiểm tra bài được gửi riêng, server xử lý JSON lỗi và vẫn nhận thao tác tiếp theo, người bỏ cuộc nhận 0 xu.
- Sau ván, SQLite có ba kết quả và ba số dư 1.000, 1.100, 1.200 xu.
- Trong phòng 10 kết nối đồng thời, mỗi client nhận 7 lá riêng. Có 70 ID khác nhau và 37 lá còn trong chồng bốc sau khi lật lá mở màn.

## Swing

Đã mở được cửa sổ UnoPixel với sprite đi kèm. Luồng ván từ đầu đến cuối được kiểm tra qua TCP. Chưa kiểm tra trực quan một ván đầy đủ bằng hai cửa sổ Swing hoặc đánh giá chuyển động trong từng hiệu ứng.
