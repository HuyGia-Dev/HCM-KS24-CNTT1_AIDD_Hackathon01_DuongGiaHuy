# Project Conventions & Agent Rules – CateringBox Order

## 1. Tech Stack & Directory Scope
- **Backend**: Java 17, Spring Boot 3.3.5, Spring Data JPA, MySQL 8 (`cateringbox-order/backend/`). Run via `./gradlew.bat bootRun` (Windows) or `./gradlew bootRun` (macOS/Linux) from `backend/`.
- **Frontend**: React 18 + Vite (`cateringbox-order/frontend/`). Run via `npm run dev` and verify build with `npm run build`.
- **Database**: MySQL 8 (`cateringbox_db`), schema initialized by `cateringbox-order/database/init.sql`.
- **Untouchable Files**:
  - Do **not** modify `sample-agent.diff`.
  - Do **not** modify `CATERINGBOX_TODAY=2026-12-16` in `.env` or `.env.example`.
  - Do **not** modify `database/init.sql` (new tables must be created via JPA/Hibernate `ddl-auto=update` or safe auto-creation so the app works when `init.sql` is reset and restarted).
  - Do **not** commit `.env`, `backend/build/`, `backend/.gradle/`, `frontend/node_modules/`, or `frontend/dist/`.

## 2. Naming & Code Standards
- All new files, classes, methods, variables, database tables, and columns **must** use clear, meaningful English names (e.g., `QuantityChangeLog`, `quantity_change_logs`, `lateMinutes`, `serviceFee`).
- Keep controllers thin (HTTP mapping & request extraction only) and place all business rules, validation, and calculations in `MealOrderService`.
- Use `@Transactional` on multi-step or multi-table write operations (e.g., quantity increase updating `meal_orders` and inserting into `quantity_change_logs`).
- **Never mutate persisted JPA entities for intermediate calculations** (e.g., never call `menuItem.setDailyLimit(...)` when computing remaining boxes). Always compute with local variables.

## 3. Data, Date & Money Rules (Verifiable)
- **System Date**: Always obtain today's date from `mealOrderService.getToday()` (configured via `cateringbox.today`), never `LocalDate.now()`.
- **Strict Date Validation**: Any date query/body field (`date`, `deliveryDate`) must match `^\d{4}-\d{2}-\d{2}$` and parse as a valid calendar `LocalDate` (e.g., `2026-13-01` or `2026-02-30` must return HTTP `400`).
- **Integer VND Arithmetic**: All money amounts (`unitPrice`, `baseAmount`, `addedAmount`, `fee`, `serviceFee`, `vatAmount`, `totalAmount`, `revenue`) are integers (`int` or `long`).
  - Discounted box fee (from 11th added box): `90%` of `unitPrice` rounded half-up.
  - Service fee: `5%` of `(baseAmount + addedAmount)`, rounded **up** to nearest `1,000` VND, capped at `150,000` VND; `0` if `lateMinutes >= 30`.
  - VAT: `8%` of `(subtotal + serviceFee)`, rounded to nearest `1,000` VND with half-up (`>= 500` rounds up).
  - Occupancy rate (%): `deliveredBoxes * 100 / totalDailyLimit`, rounded to nearest integer with half-up (`0.5` rounds up).
- **No Hardcoding**: Never hardcode menu item IDs, daily limits (e.g., `250`), prices, dates, or sample order IDs. All totals and limits must be queried dynamically from the database.

## 4. API Error Contract
- Every validation or business rule error throws `ApiException(HttpStatus, message)` and returns JSON:
  ```json
  { "error": "<descriptive message>" }
  ```
- HTTP Status mapping:
  - `400 Bad Request`: Missing/malformed fields, invalid date format/calendar date, non-integer or out-of-range numbers (`quantity < 5`, `newQuantity <= quantity`, `addedBoxes > 30`, `lateMinutes < 0`), invalid status filter.
  - `404 Not Found`: `menuItemId` or `orderId` does not exist.
  - `409 Conflict`: Status violation (`confirm` on non-`PENDING`, `changeQuantity` on `DELIVERED`/`CANCELLED`, `deliver` on non-`CONFIRMED`), date rule violation (`deliveryDate < TODAY` on confirm, `deliveryDate <= TODAY + 1` on quantity increase, `deliveryDate != TODAY` on deliver), daily quota exceeded, or `modifyCount >= 2`.

## 5. Verification Gates
After each implementation step, verify before committing:
1. Backend compiles and passes tests: `.\gradlew.bat test` in `cateringbox-order/backend/`.
2. Real API verification against running backend + MySQL loaded with `database/init.sql` (success + error cases).
3. Frontend production build succeeds without errors: `npm run build` in `cateringbox-order/frontend/`.
4. Browser UI verification with zero red console errors and persistence verified across page reload.
