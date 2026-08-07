# Duplicate Image and Video Remover

Ứng dụng dòng lệnh Java dùng để tìm ảnh trùng lặp theo kích thước và nội dung điểm ảnh. Các ảnh trùng được chuyển sang một thư mục riêng, đồng thời giữ nguyên cấu trúc thư mục con và tránh ghi đè khi trùng tên.

## Yêu cầu

- Java 17 trở lên
- Maven 3.8 trở lên

## Cấu hình

Chỉnh sửa `etc/config.properties`:

```properties
input.dir=D:/picture
duplicate.dir=D:/picture_duplicate
fingerprint.cache.path=etc/fingerprint-cache.db
image.workers=4
video.workers=2
```

- `input.dir`: thư mục chứa ảnh cần quét.
- `duplicate.dir`: thư mục nhận các ảnh được xác định là trùng lặp.

Hai giá trị cũng có thể được truyền trực tiếp khi chạy ứng dụng và sẽ ghi đè cấu hình trong file.

## Build và kiểm thử

```bash
mvn clean test
mvn package
```

## Chạy ứng dụng

Chạy bằng Maven:

```bash
mvn exec:java -Dexec.args="<thu_muc_anh> <thu_muc_anh_trung>"
```

Hoặc sử dụng các đường dẫn đã khai báo trong `etc/config.properties`:

```bash
mvn exec:java
```

## Cách hoạt động

1. Quét các định dạng ảnh được hỗ trợ trong thư mục đầu vào.
2. Nhóm ảnh theo kích thước.
3. Tính SHA-256 từ dữ liệu RGB và xác nhận lại bằng so sánh điểm ảnh.
4. Chuyển ảnh trùng sang thư mục đích; ảnh gốc được giữ nguyên.

> Lưu ý: ứng dụng thực hiện thao tác di chuyển file. Nên sao lưu dữ liệu quan trọng và kiểm tra kỹ thư mục đầu vào/thư mục đích trước khi chạy.

## Video trùng lặp

Video được xác định là trùng khi nội dung byte giống hệt nhau. Để tối ưu hiệu năng,
ứng dụng nhóm video theo dung lượng rồi chỉ tính SHA-256 dạng streaming cho các nhóm
có từ hai file. Mỗi video ứng viên chỉ cần được đọc một lần và không được tải toàn bộ
vào RAM.

Định dạng hỗ trợ: `mp4`, `mkv`, `mov`, `avi`, `wmv`, `webm`, `m4v`, `mpeg`, `mpg`, `3gp`.

## Tối ưu hiệu năng

- Ảnh được hash RGB theo từng hàng để tránh tạo mảng pixel cho toàn bộ ảnh.
- Kích thước ảnh và SHA-256 của toàn bộ RGB được dùng làm kết quả mặc định; ảnh không
  bị decode lần hai để xác nhận lại pixel.
- Fingerprint được cache trong SQLite và tự vô hiệu khi kích thước, thời gian sửa hoặc
  kích thước ảnh thay đổi.
- Kết quả scan và grouping lớn được lưu tạm trong SQLite; JVM chỉ tải từng nhóm cùng
  độ phân giải/dung lượng vào RAM.
- Số worker được giới hạn bởi `image.workers` và `video.workers`. Với HDD nên đặt
  `video.workers=1`; SSD/NVMe thường phù hợp với giá trị mặc định.
