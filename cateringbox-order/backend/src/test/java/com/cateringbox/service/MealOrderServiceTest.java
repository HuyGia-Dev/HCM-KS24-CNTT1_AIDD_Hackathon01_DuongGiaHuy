package com.cateringbox.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.cateringbox.dto.CreateOrderRequest;
import com.cateringbox.exception.ApiException;
import com.cateringbox.model.MealOrder;
import com.cateringbox.model.MenuItem;
import com.cateringbox.model.OrderStatus;
import com.cateringbox.repository.MealOrderRepository;
import com.cateringbox.repository.MenuItemRepository;
import java.time.LocalDate;
import java.util.List;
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

  private MealOrderService service;

  @BeforeEach
  void setUp() {
    service = new MealOrderService(mealOrderRepository, menuItemRepository, "2026-12-16");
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
}
