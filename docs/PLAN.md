# CateringBox Implementation Plan

Each step is small, self-contained, verified with tests/live execution, and committed separately.

## Step 1: Section 4.1 – Fix Order Creation Quota Bug, Date Filter & Order Confirmation
- **Backend changes**:
  - `MealOrderRepository`: add query methods for `menuItemId + deliveryDate + status IN (...)` and filtered order lookup.
  - `MealOrderService`:
    - Add `remainingBoxes(MenuItem, LocalDate)` without mutating `MenuItem`.
    - Enforce `quantity <= remainingBoxes` in `createOrder` (`409` if exceeded, `201` if equal).
    - Update `listOrders(status, date)` to validate strict `date` (`400` if invalid) and apply both `date` and `status` filters simultaneously.
    - Add `confirmOrder(Long id)` (`404` missing, `409` if status != `PENDING` or `deliveryDate < TODAY`).
  - `MealOrderController`: add `date` param to `GET /api/orders` and add `POST /api/orders/{id}/confirm`.
- **Verification**:
  - Unit tests for quota check (`> remaining` -> 409, `== remaining` -> 201, `CANCELLED` ignored), combined `date` + `status` filter, invalid date -> 400, confirm rules (`TODAY` allowed, `< TODAY` -> 409, non-`PENDING` -> 409, missing -> 404).
  - Live `curl.exe` verification against running backend + MySQL (`init.sql`).

## Step 2: Section 4.2 – Increase Quantity with Tiered Fee & MySQL History
- **Backend changes**:
  - New entity `QuantityChangeLog` (`quantity_change_logs` table) and `QuantityChangeLogRepository`.
  - New DTO `ChangeQuantityRequest` (supporting strict integer validation).
  - `MealOrderService`:
    - Add `calculateAddedFee(int unitPrice, int addedBoxes)` (100% for boxes 1–10, 90% half-up from box 11).
    - Add `@Transactional changeQuantity(Long id, JsonNode/Integer newQuantity)` enforcing all rules (404, 400, 409) and persisting `QuantityChangeLog`.
    - Add `getOrderHistory(Long id)`.
  - `MealOrderController`: add `POST /api/orders/{id}/quantity` and `GET /api/orders/{id}/history`.
- **Verification**:
  - Unit tests for 1–10 boxes fee, >= 11 boxes fee, max 30 added boxes (`400`), `<= current` (`400`), missing/non-integer (`400`), `modifyCount >= 2` (`409`), quota exceeded (`409`), `== remaining` (`200`), `deliveryDate <= TODAY` (`409`), `CANCELLED`/`DELIVERED` (`409`).
  - Live `curl.exe` verification + MySQL row check across backend restart.

## Step 3: Section 4.3 – Deliver Order, Service Fee, VAT, Kitchen Cutoff Rule & Daily Report
- **Backend changes**:
  - New DTOs `DeliverOrderRequest` and `DailyReportResponse`.
  - `MealOrderService`:
    - Enforce kitchen cutoff custom rule in `changeQuantity`: `deliveryDate == TODAY + 1` -> `409 Conflict`.
    - Add `deliverOrder(Long id, ...)` enforcing `CONFIRMED` (`409`), `deliveryDate == TODAY` (`409`), `lateMinutes >= 0` (`400`), exact `serviceFee` (5% ceil to 1,000, cap 150,000, 0 if `lateMinutes >= 30`), `vatAmount` (8% round half-up to 1,000), `totalAmount`, `deliveredDate = TODAY`.
    - Add `getDailyReport(String date)` validating `date` (`400`), aggregating `DELIVERED` orders for `date`, computing dynamic `totalDailyLimit` and half-up `occupancyRate` (%).
  - `MealOrderController`: add `POST /api/orders/{id}/deliver` and `GET /api/reports/daily`.
- **Verification**:
  - Unit tests matching all PDF examples (round up to 1,000, 150,000 cap, late 29 vs 30, VAT half-up, kitchen cutoff on order `#3`, daily report `2026-12-15` -> 4 orders, 100 boxes, 40%, 5,338,000 VND, plus `37.5 -> 38` rounding).
  - Live `curl.exe` verification against `init.sql`.

## Step 4: Frontend React UI Integration, Build & End-to-End Verification
- **Frontend changes**:
  - Update `frontend/src/api/ordersApi.js`: add `date` filter param, `confirmOrder`, `changeQuantity`, `fetchOrderHistory`, `deliverOrder`, `fetchDailyReport`.
  - Update `frontend/src/App.jsx` & `frontend/src/styles.css`:
    - Add delivery date filter input + reset button.
    - Add `Xác nhận`, `Tăng suất` (inline/modal input), `Lịch sử` (expandable/panel showing persisted logs), and `Giao đơn` (with `lateMinutes` input) actions.
    - Show fee/total columns (`serviceFee`, `vatAmount`, `totalAmount`, `modifyCount`).
    - Add Daily Report card with date input and metrics display.
- **Verification**:
  - `npm run build` passes cleanly.
  - Full browser E2E test: create order, filter by date & status, confirm order, increase quantity, reload page and verify history persists, deliver order, view daily report, confirm zero red console errors.

## Step 5: Code Review (`sample-agent.diff`) & Final Submission
- Complete Section 5 critique of the 3 bugs in `sample-agent.diff` in `submission.md`.
- Reset DB with `init.sql` (or run deterministic sequence), record real observed commands/outputs in `submission.md`, capture `git log --oneline`, `git diff --stat`, `git status`, `npm run build`, and verify `.env` is untracked.
