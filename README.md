# Swift Map

Bản đồ nhỏ và bản đồ thế giới nhẹ cho Fabric (26.3, 26.4), chỉ cài ở máy chơi.

- Quét chunk, đọc ghi tệp, ghép ảnh đều nằm ở luồng phụ ưu tiên thấp; mỗi khung hình chỉ dán ảnh có sẵn.
- Dữ liệu: `swiftmap/<thế giới>/<chiều không gian>/r.<x>.<z>.map`, điểm đánh dấu ở `swiftmap/<thế giới>/waypoints.json`.
- Mỗi thế giới có mã riêng (`swiftmap.id` trong thư mục thế giới, `core/WorldMark`): tạo thế giới mới trùng tên thì bản đồ cũ được cất vào `swiftmap/old/`.
- Xuống lòng đất thì bản đồ nhỏ tự đổi sang tầng hang (mỗi tầng 32 khối, thư mục `cave<số>`); mặt đất vẫn được vẽ tiếp.
- Bản đồ lớn xem được mọi chiều không gian, mọi tầng; chơi đơn thì dựng được từ tệp lưu của thế giới (`core/WorldFiles`).
- Nhập điểm của Xaero's Minimap, hiện nhà bạn đồng hành và mùa của Soulfellow (không bắt buộc).
- Đồ rơi quanh mình là hình thoi đỏ viền trắng, quái vật là chấm tròn đỏ. Tên quần xã chỉ hiện vài giây khi sang vùng mới.
- Đứng trên mặt đất thì không chấm quái, thú trong hang bên dưới; ở trong hang thì bỏ con cách quá 24 khối theo chiều cao.
- Bản đồ lớn: trỏ chuột vào đâu thì hiện tên quần xã ở đó; công trình trong phần đã khám phá có ký hiệu, trỏ vào thì hiện tên (chơi đơn; chỉnh ở mục "Công trình").
- Có Soulfellow Extras thì cỏ, lá trên bản đồ đổi màu theo mùa cùng công thức với trong game, kể cả chỗ ở xa. Bản đồ lưu màu gốc, loại cây nằm ở kênh alpha (`core/SeasonColors`).
- Trụ dịch chuyển (Waystones) chưa kích hoạt trong 512 khối hiện màu cam, cái gần nhất ghim ở mép bản đồ nhỏ (chơi đơn, trụ phải nằm trong vùng game đã tải).
- Tới khu mỏ bỏ hoang thì mọi Xe mỏ có rương chưa mở của khu mỏ đó hiện trên bản đồ, mũi tên nhỏ báo xe ở tầng trên hay tầng dưới, cái gần nhất ghim ở mép; mở rương rồi thì mất dấu (`client/Carts`). Trên máy chủ thì chỉ báo xe trong 48 khối.
- Bản đồ kho báu, bản đồ khám phá có trong túi: dấu X hiện trên bản đồ nhỏ, bản đồ lớn; tấm cầm gần đây nhất được ghim ở mép, có dòng hướng + khoảng cách + tọa độ và dấu ngoài cảnh vật. Trên tấm bản đồ cầm tay có đường chấm từ chỗ mình tới đích, dấu của mình to hơn khi đứng ngoài khung (`client/TreasureMaps`, `mixin/MapRendererMixin`).
- Xem 3D (nút góc trái trên bản đồ lớn, hoặc chuột phải chọn "Xem 3D ở đây"): khối ba chiều ở chỗ đã khám phá, thanh kéo bên phải cắt từng lát theo Y, dưới lát cắt giữ nguyên đá đặc nên thấy quặng và hang. Vẽ bằng CPU ở luồng nền (`core/cube`), không đụng tới shader. Trên máy chủ thì chỉ người có quyền quản trị mở được.
- Phím: M bản đồ lớn, N tạo điểm, U danh sách điểm, `[` `]` thu phóng bản đồ nhỏ.

Build: `gradlew.bat assemble`. Nhánh `26.3` là nhánh chính, `26.4` chỉ khác `mc.properties` và các gói `client/mc`, `core/mc`.
