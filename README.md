# Swift Map

Bản đồ nhỏ và bản đồ thế giới nhẹ cho Fabric (26.3, 26.4), chỉ cài ở máy chơi.

- Quét chunk, đọc ghi tệp, ghép ảnh đều nằm ở luồng phụ ưu tiên thấp; mỗi khung hình chỉ dán ảnh có sẵn.
- Dữ liệu: `swiftmap/<thế giới>/<chiều không gian>/r.<x>.<z>.map`, điểm đánh dấu ở `swiftmap/<thế giới>/waypoints.json`.
- Phím: M bản đồ lớn, N tạo điểm, U danh sách điểm, `[` `]` thu phóng bản đồ nhỏ.

Build: `gradlew.bat assemble`. Nhánh `26.3` là nhánh chính, `26.4` chỉ khác `mc.properties` và gói `client/mc`.
