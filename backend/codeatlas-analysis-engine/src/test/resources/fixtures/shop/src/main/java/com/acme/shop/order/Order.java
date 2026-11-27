package com.acme.shop.order;

import com.acme.shop.common.AbstractEntity;
import com.acme.shop.common.Money;
import jakarta.persistence.Entity;
import java.util.ArrayList;
import java.util.List;

/** An order placed by a customer. Lines are immutable. */
@Entity
public class Order extends AbstractEntity {

    private OrderStatus status = OrderStatus.NEW;
    private final List<OrderLine> lines = new ArrayList<>();

    public Money total() {
        Money sum = Money.zero();
        for (OrderLine line : lines) {
            sum = sum.plus(line.price());
        }
        return sum;
    }

    public void addLine(OrderLine line) {
        lines.add(line);
    }

    public OrderStatus getStatus() {
        return status;
    }

    public void markPaid() {
        this.status = OrderStatus.PAID;
    }

    public record OrderLine(String sku, Money price) {
    }
}
