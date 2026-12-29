package com.cateringbox.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.cateringbox.dto.CreateOrderRequest;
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
    savedLog.setFee(10 * 48000 + 5 * 43200);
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
  void changeQuantity_enforcesLimitsAndStatuses() {
    MenuItem item = menuItem(1L, 45000, 60);
    MealOrder order5 = order(5L, item, "2026-12-18", 40, OrderStatus.PENDING);
    MealOrder order6 = order(6L, item, "2026-12-18", 15, OrderStatus.CONFIRMED);
    when(mealOrderRepository.findById(5L)).thenReturn(Optional.of(order5));
    when(mealOrderRepository.findByMenuItemIdAndDeliveryDateAndStatusIn(eq(1L), eq(LocalDate.parse("2026-12-18")), any()))
        .thenReturn(List.of(order5, order6));

    // Exceeds remaining (5 left, trying to add 6) -> 409 and unchanged
    ApiException capEx = assertThrows(ApiException.class, () -> service.changeQuantity(5L, 46));
    assertEquals(HttpStatus.CONFLICT, capEx.getStatus());
    assertEquals(40, order5.getQuantity());

    // Not greater than current -> 400
    ApiException leEx = assertThrows(ApiException.class, () -> service.changeQuantity(5L, 40));
    assertEquals(HttpStatus.BAD_REQUEST, leEx.getStatus());

    // More than 30 added -> 400
    ApiException maxAddEx = assertThrows(ApiException.class, () -> service.changeQuantity(5L, 71));
    assertEquals(HttpStatus.BAD_REQUEST, maxAddEx.getStatus());

    // Modify count >= 2 -> 409
    MealOrder order9 = order(9L, item, "2026-12-20", 18, OrderStatus.PENDING);
    order9.setModifyCount(2);
    when(mealOrderRepository.findById(9L)).thenReturn(Optional.of(order9));
    ApiException modEx = assertThrows(ApiException.class, () -> service.changeQuantity(9L, 20));
    assertEquals(HttpStatus.CONFLICT, modEx.getStatus());

    // Delivery date == TODAY -> 409
    MealOrder todayOrder = order(2L, item, "2026-12-16", 20, OrderStatus.PENDING);
    when(mealOrderRepository.findById(2L)).thenReturn(Optional.of(todayOrder));
    ApiException todayEx = assertThrows(ApiException.class, () -> service.changeQuantity(2L, 25));
    assertEquals(HttpStatus.CONFLICT, todayEx.getStatus());

    // DELIVERED -> 409
    MealOrder delivered = order(12L, item, "2026-12-18", 20, OrderStatus.DELIVERED);
    when(mealOrderRepository.findById(12L)).thenReturn(Optional.of(delivered));
    ApiException delEx = assertThrows(ApiException.class, () -> service.changeQuantity(12L, 25));
    assertEquals(HttpStatus.CONFLICT, delEx.getStatus());
  }
}
