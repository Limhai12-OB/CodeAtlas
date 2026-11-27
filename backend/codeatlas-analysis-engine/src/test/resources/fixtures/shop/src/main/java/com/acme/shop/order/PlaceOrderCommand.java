package com.acme.shop.order;

import java.util.List;

public record PlaceOrderCommand(String customer, List<Order.OrderLine> lines) {
}
