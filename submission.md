# PHIẾU NỘP BÀI – HACKATHON 01

- **Mã đề:** 05
- **Họ và tên:** Dương Gia Huy
- **Lớp:** HCM-KS24-CNTT1
- **Link repository GitHub:** `(Chưa đẩy lên remote — điền link https://github.com/<username>/HCM-KS24-CNTT1_AIDD_Hackathon01 sau khi push)`
- **Hệ điều hành:** Windows
- **Phiên bản Java, Node.js:** Java 17 (`Eclipse Temurin 17.0.21.1` cho Gradle toolchain, máy có OpenJDK `21.0.13`), Node.js `v22.23.4` (`npm 10.9.9`)

---

## 1. Tài liệu chuẩn bị trước khi giao việc cho agent (mục 4.5)

```text
- Quy ước dự án cho agent: AGENTS.md
- Tài liệu đặc tả nghiệp vụ, trường hợp biên và phạm vi không làm: docs/SPEC.md
  + Quyết định tự chọn mục 4.3 (tăng suất sau giờ chốt bếp): docs/SPEC.md, mục "4. Custom Business Rule Decision (Quy tắc tự quyết – Mục 4.3)".
  + Tóm tắt quyết định: Không cho phép tăng số suất đối với đơn giao ngày mai (deliveryDate = TODAY + 1, đã qua giờ chốt bếp 15:00 hôm trước); trả HTTP 409 Conflict và giữ nguyên đơn. Chỉ cho phép tăng suất khi deliveryDate > TODAY + 1. (Tạo đơn và xác nhận đơn cho ngày mai vẫn thực hiện bình thường theo mục 4.1).
- Kế hoạch chia việc từng bước có cách kiểm: docs/PLAN.md
```

---

## 2. Bằng chứng chạy thật – mục 4.1 (Sửa lỗi tạo đơn, lọc theo ngày giao, xác nhận đơn)

```shell
# 1) Tạo đơn vượt số suất còn lại (món 4 giới hạn 30, ngày 2026-12-19 đơn #4 giữ 25 -> còn 5, đặt 10) -> 409
curl.exe -s -w "\nHTTP_STATUS:%{http_code}" -X POST "http://localhost:8080/api/orders" -H "Content-Type: application/json" -d '{"menuItemId":4,"companyName":"Cong ty Test Vuot","deliveryDate":"2026-12-19","quantity":10}'

# 2) Tạo đơn bằng đúng số suất còn lại (5 suất) -> 201
curl.exe -s -w "\nHTTP_STATUS:%{http_code}" -X POST "http://localhost:8080/api/orders" -H "Content-Type: application/json" -d '{"menuItemId":4,"companyName":"Cong ty Test Du","deliveryDate":"2026-12-19","quantity":5}'

# 3) Chức năng có sẵn: tạo đơn dưới 5 suất -> 400
curl.exe -s -w "\nHTTP_STATUS:%{http_code}" -X POST "http://localhost:8080/api/orders" -H "Content-Type: application/json" -d '{"menuItemId":4,"companyName":"Cong ty Test Duoi 5","deliveryDate":"2026-12-23","quantity":4}'

# 4) Lọc theo ngày giao 2026-12-18 (trả #5, #6, #7, #8) -> 200
curl.exe -s -w "\nHTTP_STATUS:%{http_code}" -X GET "http://localhost:8080/api/orders?date=2026-12-18"

# 5) Lọc kết hợp ngày 2026-12-18 + status=PENDING (trả #5, #7) -> 200
curl.exe -s -w "\nHTTP_STATUS:%{http_code}" -X GET "http://localhost:8080/api/orders?date=2026-12-18&status=PENDING"

# 6) Lọc ngày sai (2026-13-01) -> 400
curl.exe -s -w "\nHTTP_STATUS:%{http_code}" -X GET "http://localhost:8080/api/orders?date=2026-13-01"

# 7) Xác nhận đơn PENDING có ngày giao đúng hôm nay (#2, 2026-12-16) -> 200
curl.exe -s -w "\nHTTP_STATUS:%{http_code}" -X POST "http://localhost:8080/api/orders/2/confirm"

# 8) Xác nhận đơn sai trạng thái (#1 đã CONFIRMED) -> 409; đơn không tồn tại (#999) -> 404
curl.exe -s -w "\nHTTP_STATUS:%{http_code}" -X POST "http://localhost:8080/api/orders/1/confirm"
curl.exe -s -w "\nHTTP_STATUS:%{http_code}" -X POST "http://localhost:8080/api/orders/999/confirm"
```

```text
#1) 409 Conflict:
{"error":"Not enough boxes remaining for this menu item on that delivery date"}
HTTP_STATUS:409

#2) 201 Created:
{"order":{"id":23,"menuItem":{"id":4,"name":"Com chay thap cam","unitPrice":40000,"dailyLimit":30},"companyName":"Cong ty Test Du","deliveryDate":"2026-12-19","quantity":5,"unitPrice":40000,"baseAmount":200000,"status":"PENDING","modifyCount":0,"addedAmount":0,"lateMinutes":0,"serviceFee":0,"vatAmount":0,"totalAmount":0,"deliveredDate":null}}
HTTP_STATUS:201

#3) 400 Bad Request:
{"error":"quantity must be a whole number >= 5"}
HTTP_STATUS:400

#4) 200 OK (trả đúng 4 đơn id = 5, 6, 7, 8):
{"orders":[{"id":5,...,"deliveryDate":"2026-12-18","status":"PENDING",...},{"id":6,...,"deliveryDate":"2026-12-18","status":"CONFIRMED",...},{"id":7,...,"deliveryDate":"2026-12-18","status":"PENDING",...},{"id":8,...,"deliveryDate":"2026-12-18","status":"CANCELLED",...}]}
HTTP_STATUS:200

#5) 200 OK (trả đúng 2 đơn id = 5, 7):
{"orders":[{"id":5,"menuItem":{"id":1,"name":"Com ga xoi mo","unitPrice":45000,"dailyLimit":60},"companyName":"Cong ty Tan Tien","deliveryDate":"2026-12-18","quantity":40,"unitPrice":45000,"baseAmount":1800000,"status":"PENDING",...},{"id":7,"menuItem":{"id":5,"name":"Mi Quang tom thit","unitPrice":48000,"dailyLimit":40},"companyName":"Cong ty Nam Son","deliveryDate":"2026-12-18","quantity":20,"unitPrice":48000,"baseAmount":960000,"status":"PENDING",...}]}
HTTP_STATUS:200

#6) 400 Bad Request:
{"error":"date is not a valid calendar date"}
HTTP_STATUS:400

#7) 200 OK:
{"order":{"id":2,"menuItem":{"id":2,"name":"Com suon nuong","unitPrice":50000,"dailyLimit":50},"companyName":"Cong ty Minh Long","deliveryDate":"2026-12-16","quantity":20,"unitPrice":50000,"baseAmount":1000000,"status":"CONFIRMED","modifyCount":0,"addedAmount":0,"lateMinutes":0,"serviceFee":0,"vatAmount":0,"totalAmount":0,"deliveredDate":null}}
HTTP_STATUS:200

#8) 409 Conflict & 404 Not Found:
{"error":"Only PENDING orders can be confirmed"}
HTTP_STATUS:409
{"error":"Order not found"}
HTTP_STATUS:404

(Lưu ý: ca xác nhận đơn PENDING đã qua ngày giao deliveryDate < TODAY -> 409 được kiểm chứng thêm trong JUnit MealOrderServiceTest.confirmOrder_validatesStatusAndDate với kết quả PASSED).
```

---

## 3. Bằng chứng chạy thật – mục 4.2 (Tăng suất và lịch sử)

```shell
# 1) Thêm 1–10 suất bằng đúng số suất còn lại (#5: 40 -> 45, +5 suất, đơn giá 45.000, ngày 12-18 còn 5 suất) -> 200
curl.exe -s -w "\nHTTP_STATUS:%{http_code}" -X POST "http://localhost:8080/api/orders/5/quantity" -H "Content-Type: application/json" -d '{"newQuantity":45}'

# 2) Thêm vượt số suất còn lại (#5: 45 -> 46, còn 0 suất) -> 409, đơn giữ nguyên 45 suất
curl.exe -s -w "\nHTTP_STATUS:%{http_code}" -X POST "http://localhost:8080/api/orders/5/quantity" -H "Content-Type: application/json" -d '{"newQuantity":46}'

# 3) Thêm từ 11 suất (#10: 20 -> 35, +15 suất, đơn giá 55.000 -> 10*55.000 + 5*49.500 = 797.500) -> 200
curl.exe -s -w "\nHTTP_STATUS:%{http_code}" -X POST "http://localhost:8080/api/orders/10/quantity" -H "Content-Type: application/json" -d '{"newQuantity":35}'

# 4) Tăng suất lần thứ 3 (#9 đã modifyCount=2) -> 409
curl.exe -s -w "\nHTTP_STATUS:%{http_code}" -X POST "http://localhost:8080/api/orders/9/quantity" -H "Content-Type: application/json" -d '{"newQuantity":20}'

# 5) Số suất mới sai: thiếu ({}), không lớn hơn số cũ (30), thêm quá 30 (61) -> 400
curl.exe -s -w "\nHTTP_STATUS:%{http_code}" -X POST "http://localhost:8080/api/orders/17/quantity" -H "Content-Type: application/json" -d '{}'
curl.exe -s -w "\nHTTP_STATUS:%{http_code}" -X POST "http://localhost:8080/api/orders/17/quantity" -H "Content-Type: application/json" -d '{"newQuantity":30}'
curl.exe -s -w "\nHTTP_STATUS:%{http_code}" -X POST "http://localhost:8080/api/orders/17/quantity" -H "Content-Type: application/json" -d '{"newQuantity":61}'

# 6) Đơn đã tới ngày giao (#2: 2026-12-16) -> 409; đơn DELIVERED (#12) / CANCELLED (#8) -> 409; không tồn tại (#999) -> 404
curl.exe -s -w "\nHTTP_STATUS:%{http_code}" -X POST "http://localhost:8080/api/orders/2/quantity" -H "Content-Type: application/json" -d '{"newQuantity":25}'
curl.exe -s -w "\nHTTP_STATUS:%{http_code}" -X POST "http://localhost:8080/api/orders/12/quantity" -H "Content-Type: application/json" -d '{"newQuantity":40}'
curl.exe -s -w "\nHTTP_STATUS:%{http_code}" -X POST "http://localhost:8080/api/orders/8/quantity" -H "Content-Type: application/json" -d '{"newQuantity":15}'
curl.exe -s -w "\nHTTP_STATUS:%{http_code}" -X POST "http://localhost:8080/api/orders/999/quantity" -H "Content-Type: application/json" -d '{"newQuantity":20}'

# 7) Xem lịch sử tăng suất qua API và kiểm tra bảng MySQL quantity_change_logs
curl.exe -s -w "\nHTTP_STATUS:%{http_code}" -X GET "http://localhost:8080/api/orders/10/history"
mysql.exe -u root -p -D cateringbox_db -e "SELECT * FROM quantity_change_logs;"
```

```text
#1) 200 OK:
{"order":{"id":5,"menuItem":{"id":1,"name":"Com ga xoi mo","unitPrice":45000,"dailyLimit":60},"companyName":"Cong ty Tan Tien","deliveryDate":"2026-12-18","quantity":45,"unitPrice":45000,"baseAmount":1800000,"status":"PENDING","modifyCount":1,"addedAmount":225000,"lateMinutes":0,"serviceFee":0,"vatAmount":0,"totalAmount":0,"deliveredDate":null},"history":[{"id":1,"orderId":5,"oldQuantity":40,"newQuantity":45,"addedBoxes":5,"fee":225000,"changedDate":"2026-12-16"}],"fee":225000}
HTTP_STATUS:200

#2) 409 Conflict:
{"error":"Not enough boxes remaining for this menu item on that delivery date"}
HTTP_STATUS:409

#3) 200 OK:
{"order":{"id":10,"menuItem":{"id":3,"name":"Bun bo Hue","unitPrice":55000,"dailyLimit":40},"companyName":"Cong ty Thanh Cong","deliveryDate":"2026-12-21","quantity":35,"unitPrice":55000,"baseAmount":1100000,"status":"CONFIRMED","modifyCount":1,"addedAmount":797500,"lateMinutes":0,"serviceFee":0,"vatAmount":0,"totalAmount":0,"deliveredDate":null},"history":[{"id":2,"orderId":10,"oldQuantity":20,"newQuantity":35,"addedBoxes":15,"fee":797500,"changedDate":"2026-12-16"}],"fee":797500}
HTTP_STATUS:200

#4) 409 Conflict:
{"error":"Maximum quantity increase limit (2) reached"}
HTTP_STATUS:409

#5) 400 Bad Request:
{"error":"newQuantity is required"}
HTTP_STATUS:400
{"error":"newQuantity must be greater than current quantity"}
HTTP_STATUS:400
{"error":"Cannot add more than 30 boxes at once"}
HTTP_STATUS:400

#6) 409 Conflict & 404 Not Found:
{"error":"Cannot increase quantity on or after delivery date"}
HTTP_STATUS:409
{"error":"Only PENDING or CONFIRMED orders can increase quantity"}
HTTP_STATUS:409
{"error":"Only PENDING or CONFIRMED orders can increase quantity"}
HTTP_STATUS:409
{"error":"Order not found"}
HTTP_STATUS:404

#7) GET /api/orders/10/history & MySQL quantity_change_logs:
{"history":[{"id":2,"orderId":10,"oldQuantity":20,"newQuantity":35,"addedBoxes":15,"fee":797500,"changedDate":"2026-12-16"}],"order":{"id":10,...,"quantity":35,"modifyCount":1,"addedAmount":797500}}
HTTP_STATUS:200

id  added_boxes  changed_date  fee     new_quantity  old_quantity  order_id
1   5            2026-12-16    225000  45            40            5
2   15           2026-12-16    797500  35            20            10
```

---

## 4. Bằng chứng chạy thật – mục 4.3 (Giao đơn và báo cáo)

```shell
# 1) Tăng suất sau giờ chốt bếp (đơn #3 giao ngày mai 2026-12-17 = TODAY + 1) -> 409 theo quyết định tự chọn
curl.exe -s -w "\nHTTP_STATUS:%{http_code}" -X POST "http://localhost:8080/api/orders/3/quantity" -H "Content-Type: application/json" -d '{"newQuantity":30}'

# 2) Giao đơn đúng giờ (#1, baseAmount=1.350.000, lateMinutes=0 -> serviceFee=68.000, VAT=113.000, total=1.531.000) -> 200
curl.exe -s -w "\nHTTP_STATUS:%{http_code}" -X POST "http://localhost:8080/api/orders/1/deliver" -H "Content-Type: application/json" -d '{"lateMinutes":0}'

# 3) Giao trễ 29 phút (#2, baseAmount=1.000.000 -> vẫn tính phí dịch vụ 50.000, VAT=84.000, total=1.134.000) -> 200
curl.exe -s -w "\nHTTP_STATUS:%{http_code}" -X POST "http://localhost:8080/api/orders/2/deliver" -H "Content-Type: application/json" -d '{"lateMinutes":29}'

# 4) Giao trễ 30 phút (#20, baseAmount=1.100.000 -> miễn phí dịch vụ 0, VAT=88.000, total=1.188.000) -> 200
curl.exe -s -w "\nHTTP_STATUS:%{http_code}" -X POST "http://localhost:8080/api/orders/20/deliver" -H "Content-Type: application/json" -d '{"lateMinutes":30}'

# 5) Sau DELIVERED không thể tăng suất hoặc xác nhận (#1) -> 409
curl.exe -s -w "\nHTTP_STATUS:%{http_code}" -X POST "http://localhost:8080/api/orders/1/quantity" -H "Content-Type: application/json" -d '{"newQuantity":35}'
curl.exe -s -w "\nHTTP_STATUS:%{http_code}" -X POST "http://localhost:8080/api/orders/1/confirm"

# 6) Các ca lỗi khi giao đơn: lateMinutes âm (-5) -> 400; đơn PENDING (#4) -> 409; sai ngày giao (#3) -> 409; không tồn tại (#999) -> 404
curl.exe -s -w "\nHTTP_STATUS:%{http_code}" -X POST "http://localhost:8080/api/orders/3/deliver" -H "Content-Type: application/json" -d '{"lateMinutes":-5}'
curl.exe -s -w "\nHTTP_STATUS:%{http_code}" -X POST "http://localhost:8080/api/orders/4/deliver" -H "Content-Type: application/json" -d '{"lateMinutes":0}'
curl.exe -s -w "\nHTTP_STATUS:%{http_code}" -X POST "http://localhost:8080/api/orders/3/deliver" -H "Content-Type: application/json" -d '{"lateMinutes":0}'
curl.exe -s -w "\nHTTP_STATUS:%{http_code}" -X POST "http://localhost:8080/api/orders/999/deliver" -H "Content-Type: application/json" -d '{"lateMinutes":0}'

# 7) Báo cáo theo ngày giao (2026-12-15, 2026-12-16) và tham số sai/thiếu -> 400
curl.exe -s -w "\nHTTP_STATUS:%{http_code}" -X GET "http://localhost:8080/api/reports/daily?date=2026-12-15"
curl.exe -s -w "\nHTTP_STATUS:%{http_code}" -X GET "http://localhost:8080/api/reports/daily?date=2026-12-16"
curl.exe -s -w "\nHTTP_STATUS:%{http_code}" -X GET "http://localhost:8080/api/reports/daily?date=2026-13-01"
curl.exe -s -w "\nHTTP_STATUS:%{http_code}" -X GET "http://localhost:8080/api/reports/daily"
```

```text
#1) 409 Conflict (giờ chốt bếp):
{"error":"Cannot increase quantity after kitchen cutoff for tomorrow's delivery"}
HTTP_STATUS:409

#2) 200 OK (giao đúng giờ):
{"order":{"id":1,"menuItem":{"id":1,"name":"Com ga xoi mo","unitPrice":45000,"dailyLimit":60},"companyName":"Cong ty An Phat","deliveryDate":"2026-12-16","quantity":30,"unitPrice":45000,"baseAmount":1350000,"status":"DELIVERED","modifyCount":0,"addedAmount":0,"lateMinutes":0,"serviceFee":68000,"vatAmount":113000,"totalAmount":1531000,"deliveredDate":"2026-12-16"}}
HTTP_STATUS:200

#3) 200 OK (trễ 29 phút vẫn tính phí dịch vụ):
{"order":{"id":2,"menuItem":{"id":2,"name":"Com suon nuong","unitPrice":50000,"dailyLimit":50},"companyName":"Cong ty Minh Long","deliveryDate":"2026-12-16","quantity":20,"unitPrice":50000,"baseAmount":1000000,"status":"DELIVERED","modifyCount":0,"addedAmount":0,"lateMinutes":29,"serviceFee":50000,"vatAmount":84000,"totalAmount":1134000,"deliveredDate":"2026-12-16"}}
HTTP_STATUS:200

#4) 200 OK (trễ 30 phút miễn phí dịch vụ):
{"order":{"id":20,"menuItem":{"id":3,"name":"Bun bo Hue","unitPrice":55000,"dailyLimit":40},"companyName":"Cong ty Duc Thanh","deliveryDate":"2026-12-16","quantity":20,"unitPrice":55000,"baseAmount":1100000,"status":"DELIVERED","modifyCount":0,"addedAmount":0,"lateMinutes":30,"serviceFee":0,"vatAmount":88000,"totalAmount":1188000,"deliveredDate":"2026-12-16"}}
HTTP_STATUS:200

#5) 409 Conflict (sau DELIVERED):
{"error":"Only PENDING or CONFIRMED orders can increase quantity"}
HTTP_STATUS:409
{"error":"Only PENDING orders can be confirmed"}
HTTP_STATUS:409

#6) 400 / 409 / 404:
{"error":"lateMinutes must be >= 0"}
HTTP_STATUS:400
{"error":"Only CONFIRMED orders can be delivered"}
HTTP_STATUS:409
{"error":"Order can only be delivered on its delivery date"}
HTTP_STATUS:409
{"error":"Order not found"}
HTTP_STATUS:404

#7) Báo cáo:
{"date":"2026-12-15","deliveredOrders":4,"deliveredBoxes":100,"totalDailyLimit":250,"occupancyRate":40,"revenue":5338000}
HTTP_STATUS:200
{"date":"2026-12-16","deliveredOrders":3,"deliveredBoxes":70,"totalDailyLimit":250,"occupancyRate":28,"revenue":3853000}
HTTP_STATUS:200
{"error":"date is not a valid calendar date"}
HTTP_STATUS:400
{"error":"date is required"}
HTTP_STATUS:400

(Lưu ý: ca phí dịch vụ chạm trần 150.000 với tạm tính 3.200.000 và làm tròn tỷ lệ 37,5 -> 38 được kiểm chứng thêm trong JUnit MealOrderServiceTest với kết quả 10/10 PASSED; proxy Frontend http://localhost:5173/api/health trả {"today":"2026-12-16","ok":true}).
```

---

## 5. Phản biện mã agent – mục 4.4 (`sample-agent.diff`)

| STT | Đoạn mã lỗi | Hậu quả khi chạy thật (ví dụ bằng dữ liệu mẫu) | Cách sửa đúng |
|---|---|---|---|
| 1 | `MealOrderService.listOrders`: khối `if (status != null) { ... }` nằm bên trong nhánh `else` của `if (date != null)` (dòng 87–96 của `MealOrderService.java` trong diff). | Khi truyền đồng thời cả `date` và `status`, bộ lọc `status` bị bỏ qua hoàn toàn. Ví dụ gọi `GET /api/orders?date=2026-12-18&status=PENDING` sẽ trả cả 4 đơn ngày `2026-12-18` (`#5`, `#6`, `#7`, `#8`) thay vì chỉ trả 2 đơn `PENDING` là `#5` và `#7`. | Đưa logic lọc `status` ra ngoài khối `else` (lọc tiếp trên kết quả sau khi lọc `date`), hoặc dùng query repository `findByDeliveryDateAndStatusOrderByIdAsc(date, status)` khi có cả hai tham số. |
| 2 | `MealOrderService.remainingBoxes`: gọi `menuItem.setDailyLimit(menuItem.getDailyLimit() - usedBoxes);` rồi `return menuItem.getDailyLimit();` (dòng 111–118 của `MealOrderService.java` trong diff). | Làm thay đổi trực tiếp trường `dailyLimit` trên JPA entity `MenuItem` (trong `@Transactional` như `changeQuantity` sẽ ghi đè xuống cột `daily_limit` của bảng `menu_items` trong MySQL). Ví dụ tăng suất đơn `#5` (món `1` `dailyLimit = 60`, ngày `2026-12-18` đã dùng `55` suất) làm `daily_limit` của món `1` bị ghi đè thành `5` suất/ngày; sau đó mọi thao tác tạo/tăng suất món `1` ở ngày khác (như `2026-12-19`) bị báo hết suất sai (`409`), và báo cáo ngày tính sai `totalDailyLimit`. | Không gọi `menuItem.setDailyLimit(...)`; tính bằng biến cục bộ: `return Math.max(0, menuItem.getDailyLimit() - usedBoxes);`. |
| 3 | `MealOrderService.changeQuantity`: điều kiện kiểm tra ngày giao dùng `if (order.getDeliveryDate().isBefore(today))` (dòng 182–185 của `MealOrderService.java` trong diff). | Chỉ chặn `deliveryDate < TODAY`, bỏ sót trường hợp đúng ngày giao `deliveryDate == TODAY` (quy tắc mục 4.2 yêu cầu `deliveryDate <= TODAY -> 409`). Ví dụ với `TODAY = 2026-12-16`, đơn `#2` (`deliveryDate = 2026-12-16`, `quantity = 20`, `status = PENDING`, món `2` còn `30` suất) vẫn tăng suất được (`200 OK`) thay vì bị chặn `409`. | Sửa thành `if (!order.getDeliveryDate().isAfter(today))` để chặn cả `deliveryDate <= TODAY` với `409 Conflict` (và kiểm tra thêm giờ chốt bếp `TODAY + 1` theo mục 4.3). |

---

## 6. Git, phạm vi sửa và build (mục 4.5)

Dán kết quả `git log --oneline`, `git diff --stat <commit đầu> HEAD`, `git status` và `npm run build` (trong `frontend/`). Ghi 1–2 câu nhận xét: có tệp nào bị sửa ngoài phạm vi không.

```text
$ git log --oneline
cd8f877 feat: integrate React UI for filters, order actions, history, and daily report
2cfae51 feat: add order delivery, service fee/VAT, cutoff rule, and daily report
a0cbb78 feat: add quantity increase with tiered fee and MySQL history
8fe0630 feat: fix order quota check, add date filter and order confirmation
7f15d5b docs: add project conventions, specification, and implementation plan
7aee99e chore: initial starter-kit
(Sau đó có commit hoàn thiện submission.md)

$ git diff --stat 7aee99e cd8f877
 AGENTS.md                                          |  44 +++
 .../controller/MealOrderController.java            |  36 ++-
 .../cateringbox/controller/ReportController.java   |  23 ++
 .../com/cateringbox/dto/ChangeQuantityRequest.java |  10 +
 .../com/cateringbox/dto/DailyReportResponse.java   |  32 ++
 .../com/cateringbox/dto/DeliverOrderRequest.java   |  10 +
 .../com/cateringbox/model/QuantityChangeLog.java   |  51 +++
 .../repository/MealOrderRepository.java            |  11 +
 .../repository/QuantityChangeLogRepository.java    |   9 +
 .../com/cateringbox/service/MealOrderService.java  | 250 +++++++++++++-
 .../cateringbox/service/MealOrderServiceTest.java  | 306 ++++++++++++++++++
 cateringbox-order/frontend/src/App.jsx             | 359 +++++++++++++++++++--
 cateringbox-order/frontend/src/api/ordersApi.js    |  41 ++-
 cateringbox-order/frontend/src/styles.css          |  50 ++-
 docs/PLAN.md                                       |  57 ++++
 docs/SPEC.md                                       | 149 +++++++++
 16 files changed, 1399 insertions(+), 39 deletions(-)

$ npm run build (trong cateringbox-order/frontend/)
> cateringbox-frontend@1.0.0 build
> vite build

vite v5.4.21 building for production...
transforming...
✓ 32 modules transformed.
rendering chunks...
computing gzip size...
dist/index.html                   0.42 kB │ gzip:  0.29 kB
dist/assets/index-Bx2f4U4d.css    1.70 kB │ gzip:  0.70 kB
dist/assets/index-Cu1HgTJP.js   152.73 kB │ gzip: 48.73 kB
✓ built in 999ms

$ git status
On branch main
nothing to commit working tree clean

Nhận xét phạm vi sửa: Không có tệp nào bị sửa ngoài phạm vi. Các tệp sample-agent.diff, database/init.sql, backend/build.gradle, .env.example và .env (CATERINGBOX_TODAY=2026-12-16) không bị sửa đổi hoặc commit lên Git; .env, backend/build/, backend/.gradle/, frontend/node_modules/ và frontend/dist/ đều được bỏ qua bởi .gitignore.
```
