# CateringBox Order Management – Technical Specification

## 1. System Overview & Baseline Rules
- System date `TODAY` is read from `CATERINGBOX_TODAY` in `.env` (fixed at `2026-12-16`).
- Orders with status `PENDING`, `CONFIRMED`, or `DELIVERED` hold boxes against a menu item's `dailyLimit` on `deliveryDate`. Orders with status `CANCELLED` do **not** hold boxes.
- `remainingBoxes(menuItem, deliveryDate) = menuItem.dailyLimit - sum(quantity of holding orders for menuItem on deliveryDate)`.
- `unitPrice` is snapshotted from `menu_items.unit_price` when the order is created. `baseAmount = initialQuantity * unitPrice` and remains unchanged when quantity is later increased; additional box charges accumulate in `addedAmount`.

---

## 2. Database Design
Existing tables in `database/init.sql`: `menu_items`, `meal_orders`.

New table auto-managed by JPA (`QuantityChangeLog`): **`quantity_change_logs`**
| Column | Type | Nullable | Description |
|---|---|---|---|
| `id` | `BIGINT AUTO_INCREMENT PK` | No | Log entry ID |
| `order_id` | `BIGINT` (FK `meal_orders.id`) | No | Target order ID |
| `old_quantity` | `INT` | No | Quantity before increase |
| `new_quantity` | `INT` | No | Quantity after increase |
| `added_boxes` | `INT` | No | `new_quantity - old_quantity` |
| `fee` | `INT` | No | Fee charged for this increase (VND) |
| `changed_date` | `DATE` | No | System `TODAY` when increased |

---

## 3. Feature Specifications & Edge Cases

### 3.1 Fix Order Creation, Date Filter, and Order Confirmation (Section 4.1)

1. **Create Order – `POST /api/orders`**
   - Existing validations preserved (`companyName` non-blank -> `400`, `menuItemId` exists -> `404`, `deliveryDate > TODAY` -> `400`, integer `quantity >= 5` -> `400`).
   - **Bug fix**: Check `quantity > remainingBoxes(menuItem, deliveryDate)` -> return `409 Conflict` (`{ "error": "Not enough boxes remaining for this menu item on the selected delivery date" }`).
   - **Edge case**: If `quantity == remainingBoxes`, order creation **must succeed** (`201 Created`).
   - **Edge case**: `CANCELLED` orders on the same `(menuItem, deliveryDate)` must not reduce `remainingBoxes`.

2. **List & Filter Orders – `GET /api/orders?status=...&date=...`**
   - Both `status` and `date` are optional query parameters and can be combined together.
   - If `status` is provided and non-empty: must match `OrderStatus` enum (`PENDING`, `CONFIRMED`, `DELIVERED`, `CANCELLED`), else `400`.
   - If `date` is provided and non-empty: must be strict valid `YYYY-MM-DD` calendar date, else `400` (e.g., `2026-13-01` -> `400`).
   - Returns `{ "orders": [...] }` sorted ascending by `id`.
   - **Edge case**: `GET /api/orders?date=2026-12-18&status=PENDING` must apply **both** filters (returns `#5`, `#7` on sample data).

3. **Confirm Order – `POST /api/orders/{id}/confirm`**
   - Order not found -> `404`.
   - Status != `PENDING` (`CONFIRMED`, `DELIVERED`, `CANCELLED`) -> `409`.
   - `deliveryDate < TODAY` (`deliveryDate.isBefore(today)`) -> `409`.
   - **Edge case**: `deliveryDate == TODAY` **must succeed** (`200 OK`, status becomes `CONFIRMED`).
   - Response: `{ "order": <MealOrder> }`.

---

### 3.2 Increase Quantity with Tiered Fee & Persistent History (Section 4.2)

1. **Increase Quantity – `POST /api/orders/{id}/quantity`**
   - Request body: `{ "newQuantity": <integer> }`
   - Order not found -> `404`.
   - `newQuantity` missing, null, or not an integer -> `400`.
   - Status not in `{PENDING, CONFIRMED}` (`DELIVERED` or `CANCELLED`) -> `409`.
   - `newQuantity <= order.quantity` -> `400`.
   - `addedBoxes = newQuantity - order.quantity`. If `addedBoxes > 30` -> `400`.
   - `deliveryDate <= TODAY` -> `409`.
   - `deliveryDate == TODAY + 1` (past kitchen cutoff) -> `409` (see Section 4 below).
   - `order.modifyCount >= 2` -> `409`.
   - `addedBoxes > remainingBoxes(order.menuItem, order.deliveryDate)` -> `409` (order remains unchanged).
     - **Edge case**: `addedBoxes == remainingBoxes` **must succeed** (`200 OK`).
     - **Edge case**: `CANCELLED` orders do not count toward used boxes.
   - **Fee Calculation** (per increase transaction, based on `order.unitPrice`):
     - Boxes `1..10`: `100% * unitPrice`
     - Boxes `11..addedBoxes`: `90% * unitPrice` (half-up integer rounding)
     - `fee = fullPriceBoxes * unitPrice + roundHalfUp(discountedBoxes * unitPrice * 0.9)`
   - **State Updates** (atomic `@Transactional`):
     - `order.quantity = newQuantity`
     - `order.modifyCount += 1`
     - `order.addedAmount += fee`
     - Insert `QuantityChangeLog(orderId, oldQuantity, newQuantity, addedBoxes, fee, changedDate = TODAY)`.
   - Response (`200 OK`): `{ "order": <MealOrder>, "fee": <int>, "history": <List<QuantityChangeLog>> }`.

2. **Get Order History – `GET /api/orders/{id}/history`**
   - Order not found -> `404`.
   - Returns `{ "order": <MealOrder>, "history": <List<QuantityChangeLog>> }` sorted ascending by `id`.

---

### 3.3 Deliver Order, Fees/VAT & Daily Report (Section 4.3)

1. **Deliver Order – `POST /api/orders/{id}/deliver`**
   - Request body (optional): `{ "lateMinutes": <integer >= 0> }` (if body or `lateMinutes` is omitted/null -> defaults to `0`).
   - Order not found -> `404`.
   - `lateMinutes` negative or non-integer -> `400`.
   - Status != `CONFIRMED` -> `409`.
   - `!deliveryDate.equals(TODAY)` (not today) -> `409`.
   - **Fee & Tax Formulas**:
     - `subtotal = baseAmount + addedAmount`
     - `serviceFee`:
       - If `lateMinutes >= 30`: `0`
       - Else (`lateMinutes <= 29`): `min(150_000, ceilToThousand(5% * subtotal))`
       - Integer formula: `min(150_000, ((subtotal * 5L + 99_999L) / 100_000L) * 1000L)`
     - `vatAmount`:
       - `8% * (subtotal + serviceFee)` rounded to nearest `1,000` VND (`>= 500` rounds up)
       - Integer formula: `(((subtotal + serviceFee) * 8L + 50_000L) / 100_000L) * 1000L`
     - `totalAmount = subtotal + serviceFee + vatAmount`
   - **State Updates**:
     - Set `lateMinutes`, `serviceFee`, `vatAmount`, `totalAmount`, `status = DELIVERED`, `deliveredDate = TODAY`.
   - Response (`200 OK`): `{ "order": <MealOrder> }`.
   - **Post-delivery**: Any subsequent confirm or quantity increase returns `409`.

2. **Daily Report – `GET /api/reports/daily?date=YYYY-MM-DD`**
   - `date` missing, blank, or invalid calendar format -> `400`.
   - Scope: all orders with `status == DELIVERED` and `deliveryDate == date`.
   - Metrics:
     - `date`: string `YYYY-MM-DD`
     - `deliveredOrders`: count of matching `DELIVERED` orders
     - `deliveredBoxes`: sum of `quantity` of matching `DELIVERED` orders
     - `totalDailyLimit`: sum of `dailyLimit` across **all** `menu_items` in DB
     - `occupancyRate`: integer percentage `deliveredBoxes * 100 / totalDailyLimit` rounded half-up (`0.5` -> up); `0` if `totalDailyLimit == 0`
     - `revenue`: sum of `totalAmount` of matching `DELIVERED` orders

---

## 4. Custom Business Rule Decision (Quy tắc tự quyết – Mục 4.3)

- **Câu hỏi (Question)**: Khi đơn hàng có ngày giao là ngày mai (`deliveryDate = TODAY + 1`, tức đã qua giờ chốt bếp 15:00 ngày hôm trước), hệ thống có cho phép tăng số suất hay không? Nếu có thì có điều kiện hoặc phụ phí gì?
- **Quyết định (Decision)**: **Không cho phép tăng số suất** đối với các đơn có ngày giao là ngày mai (`deliveryDate = TODAY + 1`) hoặc sớm hơn (`deliveryDate <= TODAY + 1`). Khi gọi API tăng số suất cho đơn có `deliveryDate = TODAY + 1`, hệ thống từ chối và trả về HTTP `409 Conflict` (`{ "error": "Cannot increase quantity after kitchen cutoff for tomorrow's delivery" }`). Quy tắc này chỉ áp dụng cho thao tác tăng suất (mục 4.2/4.3); việc tạo đơn mới và xác nhận đơn cho ngày mai vẫn được phép theo mục 4.1.
- **Lý do (Reason)**: Theo quy ước nền ở mục 3, mọi đơn giao ngày mai (`TODAY + 1`) được coi là đã qua giờ chốt bếp (15:00 hôm nay). Ở bếp ăn công nghiệp, sau giờ chốt bếp thì bộ phận mua hàng và sơ chế đã khóa định mức nguyên liệu và kế hoạch chia ca nấu cho ngày hôm sau; việc tăng thêm suất đột xuất làm rủi ro thiếu nguyên liệu hoặc trễ giờ giao hàng loạt công ty.
- **Ca kiểm (Test Case)**:
  - Với `TODAY = 2026-12-16`, đơn `#3` trong dữ liệu mẫu có `deliveryDate = 2026-12-17` (`TODAY + 1`), `status = CONFIRMED`, `quantity = 25`, `modifyCount = 0` (món `3` có `dailyLimit = 40`, còn `15` suất).
  - Gọi `POST /api/orders/3/quantity` với body `{"newQuantity": 30}`.
  - Kết quả mong đợi: HTTP `409 Conflict` với `{ "error": "Cannot increase quantity after kitchen cutoff for tomorrow's delivery" }`, và đơn `#3` giữ nguyên `quantity = 25`, `modifyCount = 0`, `addedAmount = 0`.

---

## 5. Out of Scope (Phạm vi không làm)
- Không thêm chức năng đăng nhập, phân quyền người dùng, hay quản lý tài khoản.
- Không thêm chức năng hủy đơn (`CANCELLED`), sửa tên công ty, đổi món ăn, hoặc giảm số suất của đơn hàng.
- Không thêm CRUD (tạo/sửa/xóa) danh sách món ăn (`menu_items`).
- Không thay đổi cấu trúc bảng `menu_items` và `meal_orders` trong `database/init.sql`, không sửa `CATERINGBOX_TODAY` trong `.env`.
- Không thay đổi hành vi sẵn có của `GET /api/health`, `GET /api/menu-items`, và quy tắc `quantity >= 5` khi tạo đơn.

---

## 6. Frontend UI Requirements
- Preserve existing create-order form and order table functionality.
- **Filter row**: Add `<input type="date">` for filtering by `deliveryDate` alongside the existing `status` select (plus clear filter button).
- **Order table**: Display relevant order fields (`modifyCount`, `serviceFee`, `vatAmount`, `totalAmount` when delivered) and row actions:
  - Button `Xác nhận` for `PENDING` orders.
  - Button `Tăng suất` and button/toggle `Lịch sử` for `PENDING`/`CONFIRMED` orders (and `Lịch sử` viewable on orders with history or any order, persisting across page reload).
  - Button `Giao đơn` (with optional `lateMinutes` input) for `CONFIRMED` orders.
- **Daily Report section**: Input date + button `Xem báo cáo`, displaying `deliveredOrders`, `deliveredBoxes`, `occupancyRate` (%), `revenue` (VND), and surfacing API error messages cleanly.
