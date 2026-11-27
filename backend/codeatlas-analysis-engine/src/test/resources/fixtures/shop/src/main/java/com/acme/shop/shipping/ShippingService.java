package com.acme.shop.shipping;

import com.acme.shop.order.Order;
import com.acme.shop.order.OrderRepository;
import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor
public class ShippingService {

    private final OrderRepository repository;

    public String ship(Order order, Parcel parcel) {
        if (order.isNew()) {
            throw new IllegalStateException("unsaved");
        }
        repository.findByStatus(order.getStatus());
        return parcel.getTrackingCode();
    }
}
