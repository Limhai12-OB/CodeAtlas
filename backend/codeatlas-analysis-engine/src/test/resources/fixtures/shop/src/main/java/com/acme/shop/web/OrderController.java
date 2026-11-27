package com.acme.shop.web;

import com.acme.shop.common.Preconditions;
import com.acme.shop.order.Order;
import com.acme.shop.order.OrderNotFoundException;
import com.acme.shop.order.OrderService;
import com.acme.shop.order.PlaceOrderCommand;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/orders")
public class OrderController {

    private final OrderService orders;

    public OrderController(OrderService orders) {
        this.orders = orders;
    }

    @PostMapping
    public ResponseEntity<Order> place(@RequestBody PlaceOrderCommand command) {
        if (command.customer().length() > Preconditions.MAX_LENGTH) {
            return ResponseEntity.badRequest().build();
        }
        Order order = orders.place(command);
        return ResponseEntity.ok(order);
    }

    @GetMapping("/{id}")
    public Order get(@PathVariable long id) {
        return orders.find(id).orElseThrow(() -> new OrderNotFoundException(id));
    }
}
