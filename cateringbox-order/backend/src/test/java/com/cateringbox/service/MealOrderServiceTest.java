package com.cateringbox.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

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
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

@ExtendWith(MockitoExtension.class)
class MealOrderServiceTest {
  @Mock private MealOrderRepository mealOrderRepository;
  @Mock private MenuItemRepository menuItemRepository;
  @Mock private QuantityChangeLogRepository quantityChangeLogRepository;

  private MealOrderService service;

  @BeforeEach
  void setUp() {
    service = new MealOrderService(
        mealOrderRepository, menuItemRepository, quantityChangeLogRepository, "2026-12-16");
  }

  private MenuItem menuItem(long id, int price, int limit) {
    MenuItem item = new MenuItem();
    item.setId(id);
    item.setName("Item " + id);
    item.setUnitPrice(price);
    item.setDailyLimit(limit);
    return item;
  }

  private MealOrder order(long id, MenuItem item, String date, int qty, OrderStatus status) {
    MealOrder o = new MealOrder();
    o.setId(id);
    o.setMenuItem(item);
    o.setCompanyName("Company " + id);
    o.setDeliveryDate(LocalDate.parse(date));
    o.setQuantity(qty);
    o.setUnitPrice(item.getUnitPrice());
    o.setBaseAmount(qty * item.getUnitPrice());
    o.setStatus(status);
    return o;
  }

  @Test
  void createOrder_exceedingRemainingBoxes_throws409() {
    MenuItem item = menuItem(4L, 40000, 30);
    MealOrder existing = order(4L, item, "2026-12-19", 25, OrderStatus.PENDING);

    when(menuItemRepository.findById(4L)).thenReturn(Optional.of(item));
    when(mealOrderRepository.findByMenuItemIdAndDeliveryDateAndStatusIn(eq(4L), eq(LocalDate.parse("2026-12-19")), any()))
        .thenReturn(List.of(existing));

    CreateOrderRequest req = new CreateOrderRequest();
    req.setMenuItemId(4L);
    req.setCompanyName("Test Co");
    req.setDeliveryDate("2026-12-19");
    req.setQuantity(10);

    ApiException ex = assertThrows(ApiException.class, () -> service.createOrder(req));
    assertEquals(HttpStatus.CONFLICT, ex.getStatus());
    assertEquals(30, item.getDailyLimit());
  }

  @Test
  void createOrder_equalRemainingBoxes_succeeds() {
    MenuItem item = menuItem(4L, 40000, 30);
    MealOrder existing = order(4L, item, "2026-12-19", 25, OrderStatus.PENDING);

    when(menuItemRepository.findById(4L)).thenReturn(Optional.of(item));
    when(mealOrderRepository.findByMenuItemIdAndDeliveryDateAndStatusIn(eq(4L), eq(LocalDate.parse("2026-12-19")), any()))
        .thenReturn(List.of(existing));
    when(mealOrderRepository.save(any(MealOrder.class))).thenAnswer(inv -> inv.getArgument(0));

    CreateOrderRequest req = new CreateOrderRequest();
    req.setMenuItemId(4L);
    req.setCompanyName("Test Co");
    req.setDeliveryDate("2026-12-19");
    req.setQuantity(5);

    MealOrder saved = service.createOrder(req);
    assertEquals(5, saved.getQuantity());
    assertEquals(200000, saved.getBaseAmount());
    assertEquals(OrderStatus.PENDING, saved.getStatus());
  }

  @Test
  void listOrders_combinesDateAndStatus_andRejectsInvalidDate() {
    LocalDate target = LocalDate.parse("2026-12-18");
    when(mealOrderRepository.findByDeliveryDateAndStatusOrderByIdAsc(target, OrderStatus.PENDING))
        .thenReturn(List.of());

    service.listOrders("PENDING", "2026-12-18");
    verify(mealOrderRepository).findByDeliveryDateAndStatusOrderByIdAsc(target, OrderStatus.PENDING);

    ApiException ex = assertThrows(ApiException.class, () -> service.listOrders(null, "2026-13-01"));
    assertEquals(HttpStatus.BAD_REQUEST, ex.getStatus());
  }

  @Test
  void confirmOrder_validatesStatusAndDate() {
    MenuItem item = menuItem(2L, 50000, 50);
    MealOrder todayPending = order(2L, item, "2026-12-16", 20, OrderStatus.PENDING);
    when(mealOrderRepository.findById(2L)).thenReturn(Optional.of(todayPending));
    when(mealOrderRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

    MealOrder confirmed = service.confirmOrder(2L);
    assertEquals(OrderStatus.CONFIRMED, confirmed.getStatus());

    MealOrder pastPending = order(99L, item, "2026-12-15", 10, OrderStatus.PENDING);
    when(mealOrderRepository.findById(99L)).thenReturn(Optional.of(pastPending));
    ApiException pastEx = assertThrows(ApiException.class, () -> service.confirmOrder(99L));
    assertEquals(HttpStatus.CONFLICT, pastEx.getStatus());

    MealOrder alreadyConfirmed = order(1L, item, "2026-12-16", 30, OrderStatus.CONFIRMED);
    when(mealOrderRepository.findById(1L)).thenReturn(Optional.of(alreadyConfirmed));
    ApiException statusEx = assertThrows(ApiException.class, () -> service.confirmOrder(1L));
    assertEquals(HttpStatus.CONFLICT, statusEx.getStatus());

    when(mealOrderRepository.findById(404L)).thenReturn(Optional.empty());
    ApiException notFoundEx = assertThrows(ApiException.class, () -> service.confirmOrder(404L));
    assertEquals(HttpStatus.NOT_FOUND, notFoundEx.getStatus());
  }

  @Test
  void calculateAddedFee_handlesUpTo10AndOver10() {
    assertEquals(450000, MealOrderService.calculateAddedFee(45000, 10));
    assertEquals(652500, MealOrderService.calculateAddedFee(45000, 15));
    assertEquals(649000, MealOrderService.calculateAddedFee(55000, 12));
  }

  @Test
  void changeQuantity_succeedsAndPersistsLog() {
    MenuItem item = menuItem(5L, 48000, 40);
    MealOrder existing = order(17L, item, "2026-12-22", 20, OrderStatus.PENDING);
    QuantityChangeLog savedLog = new QuantityChangeLog();
    savedLog.setOrderId(17L);
    savedLog.setOldQuantity(20);
    savedLog.setNewQuantity(35);
    savedLog.setAddedBoxes(15);
    savedLog.setFee(696000);
    savedLog.setChangedDate(LocalDate.parse("2026-12-16"));

    when(mealOrderRepository.findById(17L)).thenReturn(Optional.of(existing));
    when(mealOrderRepository.findByMenuItemIdAndDeliveryDateAndStatusIn(eq(5L), eq(LocalDate.parse("2026-12-22")), any()))
        .thenReturn(List.of(existing));
    when(mealOrderRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
    when(quantityChangeLogRepository.findByOrderIdOrderByIdAsc(17L)).thenReturn(List.of(savedLog));

    Map<String, Object> result = service.changeQuantity(17L, 35);
    assertEquals(696000, result.get("fee"));
    assertEquals(35, existing.getQuantity());
    assertEquals(1, existing.getModifyCount());
    assertEquals(696000, existing.getAddedAmount());
    verify(quantityChangeLogRepository).save(any(QuantityChangeLog.class));
  }

  @Test
  void changeQuantity_enforcesLimitsStatusesAndKitchenCutoff() {
    MenuItem item = menuItem(1L, 45000, 60);
    MealOrder order5 = order(5L, item, "2026-12-18", 40, OrderStatus.PENDING);
    MealOrder order6 = order(6L, item, "2026-12-18", 15, OrderStatus.CONFIRMED);
    when(mealOrderRepository.findById(5L)).thenReturn(Optional.of(order5));
    when(mealOrderRepository.findByMenuItemIdAndDeliveryDateAndStatusIn(eq(1L), eq(LocalDate.parse("2026-12-18")), any()))
        .thenReturn(List.of(order5, order6));

    ApiException capEx = assertThrows(ApiException.class, () -> service.changeQuantity(5L, 46));
    assertEquals(HttpStatus.CONFLICT, capEx.getStatus());
    assertEquals(40, order5.getQuantity());

    ApiException leEx = assertThrows(ApiException.class, () -> service.changeQuantity(5L, 40));
    assertEquals(HttpStatus.BAD_REQUEST, leEx.getStatus());

    ApiException maxAddEx = assertThrows(ApiException.class, () -> service.changeQuantity(5L, 71));
    assertEquals(HttpStatus.BAD_REQUEST, maxAddEx.getStatus());

    MealOrder order9 = order(9L, item, "2026-12-20", 18, OrderStatus.PENDING);
    order9.setModifyCount(2);
    when(mealOrderRepository.findById(9L)).thenReturn(Optional.of(order9));
    ApiException modEx = assertThrows(ApiException.class, () -> service.changeQuantity(9L, 20));
    assertEquals(HttpStatus.CONFLICT, modEx.getStatus());

    MealOrder todayOrder = order(2L, item, "2026-12-16", 20, OrderStatus.PENDING);
    when(mealOrderRepository.findById(2L)).thenReturn(Optional.of(todayOrder));
    ApiException todayEx = assertThrows(ApiException.class, () -> service.changeQuantity(2L, 25));
    assertEquals(HttpStatus.CONFLICT, todayEx.getStatus());

    // Custom rule: tomorrow's delivery (TODAY + 1 = 2026-12-17) is past kitchen cutoff -> 409
    MealOrder tomorrowOrder = order(3L, item, "2026-12-17", 25, OrderStatus.CONFIRMED);
    when(mealOrderRepository.findById(3L)).thenReturn(Optional.of(tomorrowOrder));
    ApiException cutoffEx = assertThrows(ApiException.class, () -> service.changeQuantity(3L, 30));
    assertEquals(HttpStatus.CONFLICT, cutoffEx.getStatus());
    assertEquals(25, tomorrowOrder.getQuantity());
    assertEquals(0, tomorrowOrder.getModifyCount());

    MealOrder delivered = order(12L, item, "2026-12-18", 20, OrderStatus.DELIVERED);
    when(mealOrderRepository.findById(12L)).thenReturn(Optional.of(delivered));
    ApiException delEx = assertThrows(ApiException.class, () -> service.changeQuantity(12L, 25));
    assertEquals(HttpStatus.CONFLICT, delEx.getStatus());
  }

  @Test
  void feeAndVatCalculations_matchSpecExamples() {
    assertEquals(68000, MealOrderService.calculateServiceFee(1350000, 0));
    assertEquals(62000, MealOrderService.calculateServiceFee(1224000, 29));
    assertEquals(150000, MealOrderService.calculateServiceFee(3200000, 0));
    assertEquals(0, MealOrderService.calculateServiceFee(1400000, 30));
    assertEquals(0, MealOrderService.calculateServiceFee(1400000, 40));

    assertEquals(113000, MealOrderService.calculateVat(1350000, 68000));
    assertEquals(101000, MealOrderService.calculateVat(1199000, 60000));
    assertEquals(50000, MealOrderService.calculateVat(600000, 30000));
    assertEquals(1000, MealOrderService.calculateVat(6250, 0)); // exact 500 remainder rounds up
  }

  @Test
  void deliverOrder_updatesAmountsAndEnforcesRules() {
    MenuItem item = menuItem(1L, 45000, 60);
    MealOrder order1 = order(1L, item, "2026-12-16", 30, OrderStatus.CONFIRMED);
    when(mealOrderRepository.findById(1L)).thenReturn(Optional.of(order1));
    when(mealOrderRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

    MealOrder delivered = service.deliverOrder(1L, 0);
    assertEquals(OrderStatus.DELIVERED, delivered.getStatus());
    assertEquals(68000, delivered.getServiceFee());
    assertEquals(113000, delivered.getVatAmount());
    assertEquals(1531000, delivered.getTotalAmount());
    assertEquals(LocalDate.parse("2026-12-16"), delivered.getDeliveredDate());

    // After delivery, cannot confirm or increase quantity
    assertThrows(ApiException.class, () -> service.confirmOrder(1L));
    assertThrows(ApiException.class, () -> service.changeQuantity(1L, 35));

    // Wrong date -> 409
    MealOrder futureConfirmed = order(3L, item, "2026-12-17", 25, OrderStatus.CONFIRMED);
    when(mealOrderRepository.findById(3L)).thenReturn(Optional.of(futureConfirmed));
    ApiException dateEx = assertThrows(ApiException.class, () -> service.deliverOrder(3L, 0));
    assertEquals(HttpStatus.CONFLICT, dateEx.getStatus());

    // Wrong status -> 409
    MealOrder pendingToday = order(2L, item, "2026-12-16", 20, OrderStatus.PENDING);
    when(mealOrderRepository.findById(2L)).thenReturn(Optional.of(pendingToday));
    ApiException statusEx = assertThrows(ApiException.class, () -> service.deliverOrder(2L, 0));
    assertEquals(HttpStatus.CONFLICT, statusEx.getStatus());

    // Negative lateMinutes -> 400
    ApiException lateEx = assertThrows(ApiException.class, () -> service.deliverOrder(1L, -1));
    assertEquals(HttpStatus.BAD_REQUEST, lateEx.getStatus());
  }

  @Test
  void dailyReport_calculatesMetricsAndRounding() {
    assertEquals(40, MealOrderService.calculateOccupancyRate(100, 250));
    assertEquals(38, MealOrderService.calculateOccupancyRate(90, 240)); // 37.5 -> 38

    MenuItem m1 = menuItem(1L, 45000, 60);
    MenuItem m2 = menuItem(2L, 50000, 50);
    MenuItem m3 = menuItem(3L, 55000, 40);
    MenuItem m4 = menuItem(4L, 40000, 30);
    MenuItem m5 = menuItem(5L, 48000, 40);
    MenuItem m6 = menuItem(6L, 52000, 30);
    when(menuItemRepository.findAllByOrderByIdAsc()).thenReturn(List.of(m1, m2, m3, m4, m5, m6));

    MealOrder d1 = order(12L, m1, "2026-12-15", 35, OrderStatus.DELIVERED);
    d1.setTotalAmount(1786000);
    MealOrder d2 = order(13L, m2, "2026-12-15", 28, OrderStatus.DELIVERED);
    d2.setTotalAmount(1512000);
    MealOrder d3 = order(14L, m3, "2026-12-15", 22, OrderStatus.DELIVERED);
    d3.setTotalAmount(1360000);
    MealOrder d4 = order(16L, m4, "2026-12-15", 15, OrderStatus.DELIVERED);
    d4.setTotalAmount(680000);

    when(mealOrderRepository.findByDeliveryDateAndStatusOrderByIdAsc(
        LocalDate.parse("2026-12-15"), OrderStatus.DELIVERED))
        .thenReturn(List.of(d1, d2, d3, d4));

    DailyReportResponse report = service.getDailyReport("2026-12-15");
    assertEquals(4, report.getDeliveredOrders());
    assertEquals(100, report.getDeliveredBoxes());
    assertEquals(250, report.getTotalDailyLimit());
    assertEquals(40, report.getOccupancyRate());
    assertEquals(5338000L, report.getRevenue());

    assertThrows(ApiException.class, () -> service.getDailyReport(""));
    assertThrows(ApiException.class, () -> service.getDailyReport("2026-13-01"));
  }
}
