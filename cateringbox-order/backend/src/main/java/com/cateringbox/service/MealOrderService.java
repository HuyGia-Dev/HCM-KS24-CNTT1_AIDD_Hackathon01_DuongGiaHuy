package com.cateringbox.service;

import com.cateringbox.dto.CreateOrderRequest;
import com.cateringbox.dto.DailyReportResponse;
import com.cateringbox.exception.ApiException;
import com.cateringbox.model.MealOrder;
import com.cateringbox.model.MenuItem;
import com.cateringbox.model.OrderStatus;
import com.cateringbox.model.QuantityChangeLog;
import com.cateringbox.repository.MealOrderRepository;
import com.cateringbox.repository.MenuItemRepository;
import com.cateringbox.repository.QuantityChangeLogRepository;
import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class MealOrderService {
  public static final int MIN_ORDER_QUANTITY = 5;
  public static final int MAX_MODIFY_COUNT = 2;
  public static final int MAX_ADDED_BOXES = 30;
  public static final int FULL_PRICE_ADDED_BOXES = 10;
  public static final int LATE_FEE_WAIVER_MINUTES = 30;
  public static final int MAX_SERVICE_FEE = 150_000;
  private static final List<OrderStatus> HOLDING_STATUSES =
      List.of(OrderStatus.PENDING, OrderStatus.CONFIRMED, OrderStatus.DELIVERED);

  private final MealOrderRepository mealOrderRepository;
  private final MenuItemRepository menuItemRepository;
  private final QuantityChangeLogRepository quantityChangeLogRepository;
  private final String configuredToday;

  public MealOrderService(
      MealOrderRepository mealOrderRepository,
      MenuItemRepository menuItemRepository,
      QuantityChangeLogRepository quantityChangeLogRepository,
      @Value("${cateringbox.today:2026-12-16}") String configuredToday) {
    this.mealOrderRepository = mealOrderRepository;
    this.menuItemRepository = menuItemRepository;
    this.quantityChangeLogRepository = quantityChangeLogRepository;
    this.configuredToday = configuredToday;
  }

  public LocalDate getToday() {
    return LocalDate.parse(configuredToday);
  }

  public LocalDate parseStrictDate(String rawDate, String fieldName) {
    if (rawDate == null || !rawDate.matches("^\\d{4}-\\d{2}-\\d{2}$")) {
      throw new ApiException(HttpStatus.BAD_REQUEST, fieldName + " must be a valid YYYY-MM-DD date");
    }
    try {
      return LocalDate.parse(rawDate);
    } catch (DateTimeParseException ex) {
      throw new ApiException(HttpStatus.BAD_REQUEST, fieldName + " is not a valid calendar date");
    }
  }

  public int parseRequiredInteger(JsonNode node, String fieldName) {
    if (node == null || node.isNull()) {
      throw new ApiException(HttpStatus.BAD_REQUEST, fieldName + " is required");
    }
    if (!node.isIntegralNumber() || !node.canConvertToInt()) {
      throw new ApiException(HttpStatus.BAD_REQUEST, fieldName + " must be a valid integer");
    }
    return node.asInt();
  }

  public int parseOptionalNonNegativeInteger(JsonNode node, String fieldName) {
    if (node == null || node.isNull()) {
      return 0;
    }
    if (!node.isIntegralNumber() || !node.canConvertToInt()) {
      throw new ApiException(HttpStatus.BAD_REQUEST, fieldName + " must be a non-negative integer");
    }
    int value = node.asInt();
    if (value < 0) {
      throw new ApiException(HttpStatus.BAD_REQUEST, fieldName + " must be >= 0");
    }
    return value;
  }

  /** Added boxes 1-10 are charged at 100% unitPrice; from box 11 onward at 90% unitPrice. */
  public static int calculateAddedFee(int unitPrice, int addedBoxes) {
    int fullPriceBoxes = Math.min(addedBoxes, FULL_PRICE_ADDED_BOXES);
    int discountedBoxes = Math.max(addedBoxes - FULL_PRICE_ADDED_BOXES, 0);
    int discountedAmount = BigDecimal.valueOf(unitPrice)
        .multiply(BigDecimal.valueOf(discountedBoxes))
        .multiply(new BigDecimal("0.9"))
        .setScale(0, RoundingMode.HALF_UP)
        .intValueExact();
    return unitPrice * fullPriceBoxes + discountedAmount;
  }

  /** 5% of subtotal rounded up to nearest 1,000 VND, capped at 150,000, waived when late >= 30 mins. */
  public static int calculateServiceFee(int subtotal, int lateMinutes) {
    if (lateMinutes >= LATE_FEE_WAIVER_MINUTES || subtotal <= 0) {
      return 0;
    }
    long rawCeilThousands = (subtotal * 5L + 99_999L) / 100_000L;
    long fee = rawCeilThousands * 1000L;
    return (int) Math.min(MAX_SERVICE_FEE, fee);
  }

  /** 8% of (subtotal + serviceFee) rounded to nearest 1,000 VND with half-up (>= 500 rounds up). */
  public static int calculateVat(int subtotal, int serviceFee) {
    long taxable = (long) subtotal + serviceFee;
    if (taxable <= 0) {
      return 0;
    }
    long roundedThousands = (taxable * 8L + 50_000L) / 100_000L;
    return (int) (roundedThousands * 1000L);
  }

  /** Percentage rounded half-up (0.5 rounds up). */
  public static int calculateOccupancyRate(int deliveredBoxes, int totalDailyLimit) {
    if (totalDailyLimit <= 0 || deliveredBoxes <= 0) {
      return 0;
    }
    return BigDecimal.valueOf(deliveredBoxes * 100L)
        .divide(BigDecimal.valueOf(totalDailyLimit), 0, RoundingMode.HALF_UP)
        .intValueExact();
  }

  public List<MenuItem> listMenuItems() {
    return menuItemRepository.findAllByOrderByIdAsc();
  }

  public List<MealOrder> listOrders(String statusFilter, String dateFilter) {
    OrderStatus status = null;
    if (statusFilter != null && !statusFilter.isBlank()) {
      try {
        status = OrderStatus.valueOf(statusFilter.trim());
      } catch (IllegalArgumentException ex) {
        throw new ApiException(HttpStatus.BAD_REQUEST, "Invalid status filter");
      }
    }

    LocalDate deliveryDate = null;
    if (dateFilter != null && !dateFilter.isBlank()) {
      deliveryDate = parseStrictDate(dateFilter.trim(), "date");
    }

    if (deliveryDate != null && status != null) {
      return mealOrderRepository.findByDeliveryDateAndStatusOrderByIdAsc(deliveryDate, status);
    }
    if (deliveryDate != null) {
      return mealOrderRepository.findByDeliveryDateOrderByIdAsc(deliveryDate);
    }
    if (status != null) {
      return mealOrderRepository.findByStatusOrderByIdAsc(status);
    }
    return mealOrderRepository.findAllByOrderByIdAsc();
  }

  private MealOrder findOrder(Long orderId) {
    return mealOrderRepository.findById(orderId)
        .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Order not found"));
  }

  public Map<String, Object> getOrderHistory(Long orderId) {
    MealOrder order = findOrder(orderId);
    List<QuantityChangeLog> history = quantityChangeLogRepository.findByOrderIdOrderByIdAsc(orderId);
    return Map.of("order", order, "history", history);
  }

  private int remainingBoxes(MenuItem menuItem, LocalDate deliveryDate) {
    int usedBoxes = mealOrderRepository
        .findByMenuItemIdAndDeliveryDateAndStatusIn(menuItem.getId(), deliveryDate, HOLDING_STATUSES)
        .stream()
        .mapToInt(MealOrder::getQuantity)
        .sum();
    return Math.max(0, menuItem.getDailyLimit() - usedBoxes);
  }

  @Transactional
  public MealOrder createOrder(CreateOrderRequest request) {
    if (request == null || request.getCompanyName() == null || request.getCompanyName().isBlank()) {
      throw new ApiException(HttpStatus.BAD_REQUEST, "companyName is required");
    }
    if (request.getMenuItemId() == null) {
      throw new ApiException(HttpStatus.BAD_REQUEST, "menuItemId is required");
    }
    MenuItem menuItem = menuItemRepository.findById(request.getMenuItemId())
        .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Menu item not found"));
    LocalDate deliveryDate = parseStrictDate(request.getDeliveryDate(), "deliveryDate");
    if (!deliveryDate.isAfter(getToday())) {
      throw new ApiException(HttpStatus.BAD_REQUEST, "deliveryDate must be after today");
    }
    Integer quantity = request.getQuantity();
    if (quantity == null || quantity < MIN_ORDER_QUANTITY) {
      throw new ApiException(HttpStatus.BAD_REQUEST, "quantity must be a whole number >= 5");
    }
    int available = remainingBoxes(menuItem, deliveryDate);
    if (quantity > available) {
      throw new ApiException(
          HttpStatus.CONFLICT,
          "Not enough boxes remaining for this menu item on that delivery date");
    }

    MealOrder order = new MealOrder();
    order.setMenuItem(menuItem);
    order.setCompanyName(request.getCompanyName().trim());
    order.setDeliveryDate(deliveryDate);
    order.setQuantity(quantity);
    order.setUnitPrice(menuItem.getUnitPrice());
    order.setBaseAmount(quantity * menuItem.getUnitPrice());
    order.setStatus(OrderStatus.PENDING);
    return mealOrderRepository.save(order);
  }

  @Transactional
  public MealOrder confirmOrder(Long orderId) {
    MealOrder order = findOrder(orderId);
    if (order.getStatus() != OrderStatus.PENDING) {
      throw new ApiException(HttpStatus.CONFLICT, "Only PENDING orders can be confirmed");
    }
    if (order.getDeliveryDate().isBefore(getToday())) {
      throw new ApiException(HttpStatus.CONFLICT, "Cannot confirm an order whose delivery date has passed");
    }
    order.setStatus(OrderStatus.CONFIRMED);
    return mealOrderRepository.save(order);
  }

  @Transactional
  public Map<String, Object> changeQuantity(Long orderId, Integer newQuantity) {
    if (newQuantity == null) {
      throw new ApiException(HttpStatus.BAD_REQUEST, "newQuantity is required");
    }
    MealOrder order = findOrder(orderId);
    if (order.getStatus() != OrderStatus.PENDING && order.getStatus() != OrderStatus.CONFIRMED) {
      throw new ApiException(HttpStatus.CONFLICT, "Only PENDING or CONFIRMED orders can increase quantity");
    }
    int oldQuantity = order.getQuantity();
    if (newQuantity <= oldQuantity) {
      throw new ApiException(HttpStatus.BAD_REQUEST, "newQuantity must be greater than current quantity");
    }
    int addedBoxes = newQuantity - oldQuantity;
    if (addedBoxes > MAX_ADDED_BOXES) {
      throw new ApiException(HttpStatus.BAD_REQUEST, "Cannot add more than 30 boxes at once");
    }
    LocalDate today = getToday();
    if (!order.getDeliveryDate().isAfter(today)) {
      throw new ApiException(HttpStatus.CONFLICT, "Cannot increase quantity on or after delivery date");
    }
    // Custom decision (Spec Section 4): disallow quantity increase past kitchen cutoff (TODAY + 1).
    if (!order.getDeliveryDate().isAfter(today.plusDays(1))) {
      throw new ApiException(
          HttpStatus.CONFLICT,
          "Cannot increase quantity after kitchen cutoff for tomorrow's delivery");
    }
    if (order.getModifyCount() >= MAX_MODIFY_COUNT) {
      throw new ApiException(HttpStatus.CONFLICT, "Maximum quantity increase limit (2) reached");
    }
    int available = remainingBoxes(order.getMenuItem(), order.getDeliveryDate());
    if (addedBoxes > available) {
      throw new ApiException(
          HttpStatus.CONFLICT,
          "Not enough boxes remaining for this menu item on that delivery date");
    }

    int fee = calculateAddedFee(order.getUnitPrice(), addedBoxes);
    order.setQuantity(newQuantity);
    order.setModifyCount(order.getModifyCount() + 1);
    order.setAddedAmount(order.getAddedAmount() + fee);
    MealOrder saved = mealOrderRepository.save(order);

    QuantityChangeLog log = new QuantityChangeLog();
    log.setOrderId(orderId);
    log.setOldQuantity(oldQuantity);
    log.setNewQuantity(newQuantity);
    log.setAddedBoxes(addedBoxes);
    log.setFee(fee);
    log.setChangedDate(today);
    quantityChangeLogRepository.save(log);

    List<QuantityChangeLog> history = quantityChangeLogRepository.findByOrderIdOrderByIdAsc(orderId);
    return Map.of("order", saved, "fee", fee, "history", history);
  }

  @Transactional
  public MealOrder deliverOrder(Long orderId, int lateMinutes) {
    if (lateMinutes < 0) {
      throw new ApiException(HttpStatus.BAD_REQUEST, "lateMinutes must be >= 0");
    }
    MealOrder order = findOrder(orderId);
    if (order.getStatus() != OrderStatus.CONFIRMED) {
      throw new ApiException(HttpStatus.CONFLICT, "Only CONFIRMED orders can be delivered");
    }
    LocalDate today = getToday();
    if (!order.getDeliveryDate().equals(today)) {
      throw new ApiException(HttpStatus.CONFLICT, "Order can only be delivered on its delivery date");
    }

    int subtotal = order.getBaseAmount() + order.getAddedAmount();
    int serviceFee = calculateServiceFee(subtotal, lateMinutes);
    int vatAmount = calculateVat(subtotal, serviceFee);
    int totalAmount = subtotal + serviceFee + vatAmount;

    order.setLateMinutes(lateMinutes);
    order.setServiceFee(serviceFee);
    order.setVatAmount(vatAmount);
    order.setTotalAmount(totalAmount);
    order.setStatus(OrderStatus.DELIVERED);
    order.setDeliveredDate(today);
    return mealOrderRepository.save(order);
  }

  public DailyReportResponse getDailyReport(String rawDate) {
    if (rawDate == null || rawDate.isBlank()) {
      throw new ApiException(HttpStatus.BAD_REQUEST, "date is required");
    }
    LocalDate date = parseStrictDate(rawDate.trim(), "date");
    List<MealOrder> deliveredOrders =
        mealOrderRepository.findByDeliveryDateAndStatusOrderByIdAsc(date, OrderStatus.DELIVERED);

    int orderCount = deliveredOrders.size();
    int deliveredBoxes = deliveredOrders.stream().mapToInt(MealOrder::getQuantity).sum();
    long revenue = deliveredOrders.stream().mapToLong(MealOrder::getTotalAmount).sum();
    int totalDailyLimit =
        menuItemRepository.findAllByOrderByIdAsc().stream().mapToInt(MenuItem::getDailyLimit).sum();
    int occupancyRate = calculateOccupancyRate(deliveredBoxes, totalDailyLimit);

    return new DailyReportResponse(
        date.toString(), orderCount, deliveredBoxes, totalDailyLimit, occupancyRate, revenue);
  }
}
