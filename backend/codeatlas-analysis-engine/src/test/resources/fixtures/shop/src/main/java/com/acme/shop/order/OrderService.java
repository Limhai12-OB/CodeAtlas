package com.acme.shop.order;

import java.util.Optional;

public interface OrderService {

    Order place(PlaceOrderCommand command);

    Order place(PlaceOrderCommand command, boolean express);

    Optional<Order> find(long id);
}
