# Quyết định triển khai

- Bộ bài có 108 lá. Dùng 76 lá số, 24 lá hành động và 8 lá Wild theo số lượng từng loại đã mô tả trong spec.
- Server mở quyền gọi UNO sau khi nước đánh hợp lệ để lại đúng một lá. Người chơi kế tiếp kết thúc nước đi hợp lệ thì cửa sổ bắt UNO đóng. Việc từ chối một nước đi sai không đóng cửa sổ.
- Người đang chơi rời ván bị xếp sau người hoàn tất ván và nhận 0 xu. Bài của họ được trả về chồng bốc và xáo. Người bỏ cuộc sớm hơn xếp sau người bỏ cuộc muộn hơn. Nếu ván chỉ còn một người đang chơi thì ván kết thúc. Host phòng chuyển cho người còn lại vào phòng sớm nhất.
- Có thể giữ Wild hoặc Wild +4 và chọn bốc nếu không có lá màu hợp lệ. Khi đang chịu cộng dồn, chọn bốc sẽ nhận tổng phạt và mất lượt.
- Sau khi bốc một lá đánh được, người chơi phải đánh chính lá đó. Khi chồng bốc và chồng đánh thiếu bài để trả phạt, lấy tối đa số bài còn có thể bốc.
- Tài khoản khởi đầu 1.000 xu và mỗi tài khoản đăng nhập ở một kết nối tại một thời điểm. Mật khẩu dùng PBKDF2-HMAC-SHA256 với salt ngẫu nhiên. Giao thức TCP theo spec và phù hợp cho demo localhost hoặc môi trường mạng tin cậy.
- Bản đầu cộng xu theo thứ hạng và lưu SQLite. Cơ chế tiêu xu dành cho bản sau.
- Ảnh thẻ tĩnh được cắt theo bản đồ sprite và vẽ ở scale 3×. Animation Swing dùng cùng sprite để di chuyển bài khi chia, bốc và đánh.
